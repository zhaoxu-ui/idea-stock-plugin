package com.stockplugin.service

import com.intellij.openapi.application.ApplicationManager
import com.stockplugin.data.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.Duration

class StockQuoteService {

    private val mockProvider = MockStockDataProvider()
    private val realProvider = HttpStockDataProvider()
    private val klineCache = ExpiringMemoryCache<String, List<KLinePoint>>(Duration.ofMinutes(5))
    private val auctionCache = ExpiringMemoryCache<String, List<TradeDetail>>(Duration.ofMinutes(2))

    private fun provider(): StockDataProvider {
        return if (StockSettingsService.getInstance().useMockData) mockProvider else realProvider
    }

    suspend fun search(keyword: String): List<StockSearchResult> {
        return try { provider().search(keyword) } catch (_: Exception) { emptyList() }
    }

    suspend fun getQuote(symbol: String): Result<StockQuote> {
        return try { Result.success(provider().getQuote(symbol)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getKLine(symbol: String, period: KLinePeriod): Result<List<KLinePoint>> {
        val key = "${providerKey()}:$symbol:$period"
        klineCache.get(key)?.let { return Result.success(it) }
        return try {
            provider().getKLine(symbol, period).also { klineCache.put(key, it) }.let { Result.success(it) }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getIntraday(symbol: String): Result<List<IntradayPoint>> {
        return try { Result.success(provider().getIntraday(symbol)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getTradeDetails(symbol: String, limit: Int = 20): Result<List<TradeDetail>> {
        return try { Result.success(provider().getTradeDetails(symbol, limit)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getAuctionDetails(symbol: String): Result<List<TradeDetail>> {
        val key = "${providerKey()}:$symbol"
        auctionCache.get(key)?.let { return Result.success(it) }
        return try {
            provider().getAuctionDetails(symbol).also { auctionCache.put(key, it) }.let { Result.success(it) }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getStockNews(symbol: String, name: String, limit: Int = 20): Result<List<NewsItem>> {
        return try { Result.success(provider().getStockNews(symbol, name, limit)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getHotNews(limit: Int = 20): Result<List<NewsItem>> {
        return try { Result.success(provider().getHotNews(limit)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getAllNews(limit: Int = 20): Result<List<NewsItem>> {
        return try { Result.success(provider().getAllNews(limit)) }
        catch (e: Exception) { Result.failure(e) }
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

    companion object {
        fun getInstance(): StockQuoteService =
            ApplicationManager.getApplication().getService(StockQuoteService::class.java)
    }

    private fun providerKey(): String {
        return if (StockSettingsService.getInstance().useMockData) "mock" else "real"
    }
}
