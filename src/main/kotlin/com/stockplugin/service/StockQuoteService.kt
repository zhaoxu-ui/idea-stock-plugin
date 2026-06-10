package com.stockplugin.service

import com.intellij.openapi.application.ApplicationManager
import com.stockplugin.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.Duration

class StockQuoteService internal constructor(
    private val mockProvider: StockDataProvider = MockStockDataProvider(),
    private val realProvider: StockDataProvider = HttpStockDataProvider(),
    private val useMockData: () -> Boolean = { StockSettingsService.getInstance().useMockData },
    private val klineCache: ExpiringMemoryCache<String, List<KLinePoint>> =
        ExpiringMemoryCache(Duration.ofMinutes(5)),
    private val auctionCache: ExpiringMemoryCache<String, List<TradeDetail>> =
        ExpiringMemoryCache(Duration.ofMinutes(2)),
    private val newsCache: ExpiringMemoryCache<String, List<NewsItem>> =
        ExpiringMemoryCache(Duration.ofMinutes(1))
) {
    private val klineRequests = InFlightResultRequests<CacheRequestKey, List<KLinePoint>>()
    private val auctionRequests = InFlightResultRequests<CacheRequestKey, List<TradeDetail>>()
    private val newsRequests = InFlightResultRequests<CacheRequestKey, List<NewsItem>>()
    private val cacheGenerationLock = Any()
    private val cacheGenerations = mutableMapOf<String, Long>()
    private var cacheGenerationSeed = 0L

    private fun provider(): StockDataProvider {
        return if (useMockData()) mockProvider else realProvider
    }

    private fun providerSelection(): ProviderSelection {
        val useMock = useMockData()
        return ProviderSelection(
            key = if (useMock) "mock" else "real",
            provider = if (useMock) mockProvider else realProvider
        )
    }

    suspend fun search(keyword: String): List<StockSearchResult> {
        return try { provider().search(keyword) } catch (e: Exception) {
            rethrowIfCancellation(e)
            emptyList()
        }
    }

    suspend fun getQuote(symbol: String): Result<StockQuote> {
        return try { Result.success(provider().getQuote(symbol)) }
        catch (e: Exception) {
            rethrowIfCancellation(e)
            Result.failure(e)
        }
    }

    suspend fun getKLine(symbol: String, period: KLinePeriod): Result<List<KLinePoint>> {
        val normalized = StockSymbolResolver.normalize(symbol)
        val selection = providerSelection()
        val key = "${selection.key}:$normalized:$period"
        return cachedResult(key, klineCache, klineRequests) {
            selection.provider.getKLine(normalized, period)
        }
    }

    suspend fun getIntraday(symbol: String): Result<List<IntradayPoint>> {
        return try { Result.success(provider().getIntraday(symbol)) }
        catch (e: Exception) {
            rethrowIfCancellation(e)
            Result.failure(e)
        }
    }

    suspend fun getTradeDetails(symbol: String, limit: Int = 20): Result<List<TradeDetail>> {
        return try { Result.success(provider().getTradeDetails(symbol, limit)) }
        catch (e: Exception) {
            rethrowIfCancellation(e)
            Result.failure(e)
        }
    }

    suspend fun getAuctionDetails(symbol: String): Result<List<TradeDetail>> {
        val normalized = StockSymbolResolver.normalize(symbol)
        val selection = providerSelection()
        val key = "${selection.key}:$normalized"
        return cachedResult(key, auctionCache, auctionRequests) {
            selection.provider.getAuctionDetails(normalized)
        }
    }

    suspend fun getStockNews(
        symbol: String,
        name: String,
        limit: Int = 20,
        forceRefresh: Boolean = false
    ): Result<List<NewsItem>> {
        val normalized = StockSymbolResolver.normalize(symbol)
        val selection = providerSelection()
        val safeLimit = limit.coerceIn(1, 50)
        val key = "${selection.key}:stock:$normalized:${name.trim()}:$safeLimit"
        return cachedResult(key, newsCache, newsRequests, forceRefresh) {
            selection.provider.getStockNews(normalized, name, safeLimit)
        }
    }

    suspend fun getHotNews(limit: Int = 20, forceRefresh: Boolean = false): Result<List<NewsItem>> {
        val selection = providerSelection()
        val key = "${selection.key}:hot:$limit"
        return cachedResult(key, newsCache, newsRequests, forceRefresh) {
            selection.provider.getHotNews(limit)
        }
    }

    suspend fun getAllNews(limit: Int = 20, forceRefresh: Boolean = false): Result<List<NewsItem>> {
        val selection = providerSelection()
        val key = "${selection.key}:all:$limit"
        return cachedResult(key, newsCache, newsRequests, forceRefresh) {
            selection.provider.getAllNews(limit)
        }
    }

    suspend fun refreshAllQuotes(symbols: List<String>): Map<String, Result<StockQuote>> {
        return coroutineScope {
            val semaphore = Semaphore(8)
            val requests = symbols.distinct().associateWith { symbol ->
                async { semaphore.withPermit { getQuote(symbol) } }
            }
            requests.mapValues { (_, quote) -> quote.await() }
        }
    }

    fun invalidateMarketDataCaches() {
        klineCache.clear()
        auctionCache.clear()
        newsCache.clear()
        synchronized(cacheGenerationLock) {
            cacheGenerationSeed += 1L
            cacheGenerations.clear()
        }
    }

    companion object {
        fun getInstance(): StockQuoteService =
            ApplicationManager.getApplication().getService(StockQuoteService::class.java)
    }

    private fun rethrowIfCancellation(e: Exception) {
        if (e is CancellationException) throw e
    }

    private suspend fun <V> cachedResult(
        key: String,
        cache: ExpiringMemoryCache<String, V>,
        requests: InFlightResultRequests<CacheRequestKey, V>,
        forceRefresh: Boolean = false,
        loader: suspend () -> V
    ): Result<V> {
        if (!forceRefresh) {
            cache.get(key)?.let { return Result.success(it) }
        } else {
            return loadAndCache(key, cache, cacheGenerationFor(key, advance = true), loader)
        }
        val cacheGeneration = cacheGenerationFor(key, advance = false)
        return requests.getOrStart(CacheRequestKey(key, cacheGeneration)) {
            cache.get(key)?.let { return@getOrStart Result.success(it) }
            loadAndCache(key, cache, cacheGeneration, loader)
        }
    }

    private suspend fun <V> loadAndCache(
        key: String,
        cache: ExpiringMemoryCache<String, V>,
        cacheGeneration: Long,
        loader: suspend () -> V
    ): Result<V> {
        return try {
            val loaded = loader()
            if (isCurrentCacheGeneration(key, cacheGeneration)) {
                cache.put(key, loaded)
            }
            Result.success(loaded)
        } catch (e: Exception) {
            rethrowIfCancellation(e)
            Result.failure(e)
        }
    }

    private fun cacheGenerationFor(key: String, advance: Boolean): Long {
        return synchronized(cacheGenerationLock) {
            val current = cacheGenerations[key] ?: cacheGenerationSeed
            if (advance) {
                (current + 1L).also { cacheGenerations[key] = it }
            } else {
                current.also { cacheGenerations.putIfAbsent(key, it) }
            }
        }
    }

    private fun isCurrentCacheGeneration(key: String, generation: Long): Boolean {
        return synchronized(cacheGenerationLock) {
            (cacheGenerations[key] ?: cacheGenerationSeed) == generation
        }
    }

    private data class CacheRequestKey(
        val dataKey: String,
        val generation: Long
    )

    private data class ProviderSelection(
        val key: String,
        val provider: StockDataProvider
    )

    private class InFlightResultRequests<K, V> {
        private val lock = Any()
        private val requests = mutableMapOf<K, CompletableDeferred<Result<V>>>()

        suspend fun getOrStart(key: K, loader: suspend () -> Result<V>): Result<V> {
            while (true) {
                val (deferred, owner) = synchronized(lock) {
                    val existing = requests[key]
                    if (existing != null) {
                        existing to false
                    } else {
                        val next = CompletableDeferred<Result<V>>()
                        requests[key] = next
                        next to true
                    }
                }

                if (!owner) {
                    try {
                        return deferred.await()
                    } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        synchronized(lock) {
                            if (requests[key] === deferred && deferred.isCompleted) {
                                requests.remove(key)
                            }
                        }
                        continue
                    }
                }

                return try {
                    val result = loader()
                    deferred.complete(result)
                    result
                } catch (e: Throwable) {
                    deferred.completeExceptionally(e)
                    throw e
                } finally {
                    synchronized(lock) {
                        if (requests[key] === deferred) {
                            requests.remove(key)
                        }
                    }
                }
            }
        }
    }
}
