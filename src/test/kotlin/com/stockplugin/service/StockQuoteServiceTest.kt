package com.stockplugin.service

import com.stockplugin.data.KLinePeriod
import com.stockplugin.data.KLinePoint
import com.stockplugin.data.NewsItem
import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.StockDataProvider
import com.stockplugin.data.StockQuote
import com.stockplugin.data.StockSearchResult
import com.stockplugin.data.TradeDetail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StockQuoteServiceTest {

    @Test
    fun `invalidates cached kline and auction data when requested`() = runBlocking {
        val provider = CountingProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false },
            klineCache = ExpiringMemoryCache(Duration.ofMinutes(5)),
            auctionCache = ExpiringMemoryCache(Duration.ofMinutes(2))
        )

        val firstKLine = service.getKLine("600004", KLinePeriod.DAY)
        val secondKLine = service.getKLine("600004", KLinePeriod.DAY)
        val firstAuction = service.getAuctionDetails("600004")
        val secondAuction = service.getAuctionDetails("600004")

        assertEquals(1, provider.kLineCalls)
        assertEquals(1, provider.auctionCalls)
        assertTrue(firstKLine.isSuccess)
        assertTrue(secondKLine.isSuccess)
        assertTrue(firstAuction.isSuccess)
        assertTrue(secondAuction.isSuccess)

        service.invalidateMarketDataCaches()

        val thirdKLine = service.getKLine("600004", KLinePeriod.DAY)
        val thirdAuction = service.getAuctionDetails("600004")

        assertEquals(2, provider.kLineCalls)
        assertEquals(2, provider.auctionCalls)
        assertTrue(thirdKLine.isSuccess)
        assertTrue(thirdAuction.isSuccess)
    }

    @Test
    fun `caches global news feeds until caches are invalidated`() = runBlocking {
        val provider = CountingProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false }
        )

        val firstHotNews = service.getHotNews(20)
        val secondHotNews = service.getHotNews(20)
        val firstAllNews = service.getAllNews(20)
        val secondAllNews = service.getAllNews(20)

        assertTrue(firstHotNews.isSuccess)
        assertTrue(secondHotNews.isSuccess)
        assertTrue(firstAllNews.isSuccess)
        assertTrue(secondAllNews.isSuccess)
        assertEquals(1, provider.hotNewsCalls)
        assertEquals(1, provider.allNewsCalls)

        service.invalidateMarketDataCaches()

        service.getHotNews(20)
        service.getAllNews(20)

        assertEquals(2, provider.hotNewsCalls)
        assertEquals(2, provider.allNewsCalls)
    }

    @Test
    fun `caches stock news until caches are invalidated`() = runBlocking {
        val provider = CountingProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false }
        )

        val firstStockNews = service.getStockNews("600004", "白云机场", 20)
        val secondStockNews = service.getStockNews("600004", "白云机场", 20)

        assertTrue(firstStockNews.isSuccess)
        assertTrue(secondStockNews.isSuccess)
        assertEquals(1, provider.stockNewsCalls)

        service.invalidateMarketDataCaches()
        service.getStockNews("600004", "白云机场", 20)

        assertEquals(2, provider.stockNewsCalls)
    }

    @Test
    fun `force refresh bypasses cached global news feeds`() = runBlocking {
        val provider = CountingProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false }
        )

        service.getHotNews(20)
        service.getHotNews(20, forceRefresh = true)
        service.getAllNews(20)
        service.getAllNews(20, forceRefresh = true)

        assertEquals(2, provider.hotNewsCalls)
        assertEquals(2, provider.allNewsCalls)
    }

    @Test
    fun `force refresh bypasses cached stock news`() = runBlocking {
        val provider = CountingProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false }
        )

        service.getStockNews("600004", "白云机场", 20)
        service.getStockNews("600004", "白云机场", 20, forceRefresh = true)

        assertEquals(2, provider.stockNewsCalls)
    }

    @Test
    fun `force refresh does not join older in flight global news request`() = runBlocking {
        val provider = DelayedHotNewsProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false }
        )

        val ordinary = async { service.getHotNews(20) }
        provider.firstStarted.await()
        val forced = async { service.getHotNews(20, forceRefresh = true) }

        withTimeout(1_000) {
            provider.secondStarted.await()
            provider.releaseSecond.complete(Unit)
            assertEquals("热点新闻 2", forced.await().getOrThrow().single().title)
            provider.releaseFirst.complete(Unit)
            assertEquals("热点新闻 1", ordinary.await().getOrThrow().single().title)
        }
        assertEquals(2, provider.hotNewsCalls)
    }

    @Test
    fun `older ordinary news completion does not overwrite newer forced cache`() = runBlocking {
        val provider = DelayedHotNewsProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false }
        )

        val ordinary = async { service.getHotNews(20) }
        provider.firstStarted.await()
        val forced = async { service.getHotNews(20, forceRefresh = true) }
        provider.secondStarted.await()

        provider.releaseSecond.complete(Unit)
        assertEquals("热点新闻 2", forced.await().getOrThrow().single().title)

        provider.releaseFirst.complete(Unit)
        assertEquals("热点新闻 1", ordinary.await().getOrThrow().single().title)

        val cached = service.getHotNews(20)

        assertEquals("热点新闻 2", cached.getOrThrow().single().title)
        assertEquals(2, provider.hotNewsCalls)
    }

    @Test
    fun `cache invalidation does not join or store older in flight news request`() = runBlocking {
        val provider = DelayedHotNewsProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false }
        )

        val oldRequest = async { service.getHotNews(20) }
        provider.firstStarted.await()

        service.invalidateMarketDataCaches()

        val freshRequest = async { service.getHotNews(20) }
        withTimeout(1_000) {
            provider.secondStarted.await()
            provider.releaseSecond.complete(Unit)
            assertEquals("热点新闻 2", freshRequest.await().getOrThrow().single().title)
            provider.releaseFirst.complete(Unit)
            assertEquals("热点新闻 1", oldRequest.await().getOrThrow().single().title)
        }

        val cached = service.getHotNews(20)

        assertEquals("热点新闻 2", cached.getOrThrow().single().title)
        assertEquals(2, provider.hotNewsCalls)
    }

    @Test
    fun `cache key and provider selection use the same settings snapshot`() = runBlocking {
        val mockProvider = NamedProvider("mock")
        val realProvider = NamedProvider("real")
        val settingsReads = mutableListOf(true, false, true)
        val service = StockQuoteService(
            mockProvider = mockProvider,
            realProvider = realProvider,
            useMockData = { settingsReads.removeFirst() }
        )

        val first = service.getKLine("600004", KLinePeriod.DAY).getOrThrow()
        val second = service.getKLine("600004", KLinePeriod.DAY).getOrThrow()
        val third = service.getKLine("600004", KLinePeriod.DAY).getOrThrow()

        assertEquals("mock", first.single().time)
        assertEquals("real", second.single().time)
        assertEquals("mock", third.single().time)
        assertEquals(1, mockProvider.kLineCalls)
        assertEquals(1, realProvider.kLineCalls)
    }

    @Test
    fun `coalesces concurrent kline cache misses for the same key`() = runBlocking {
        val provider = DelayedKLineProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false },
            klineCache = ExpiringMemoryCache(Duration.ofMinutes(5))
        )

        val first = async { service.getKLine("600004", KLinePeriod.DAY) }
        provider.kLineStarted.await()
        val second = async { service.getKLine("600004", KLinePeriod.DAY) }

        provider.releaseKLine.complete(Unit)

        assertTrue(first.await().isSuccess)
        assertTrue(second.await().isSuccess)
        assertEquals(1, provider.delayedKLineCalls)
    }

    @Test
    fun `coalesced kline waiter retries when request owner is cancelled`() = runBlocking {
        val provider = CancelledOwnerKLineProvider()
        val service = StockQuoteService(
            mockProvider = provider,
            realProvider = provider,
            useMockData = { false },
            klineCache = ExpiringMemoryCache(Duration.ofMinutes(5))
        )

        val owner = async { service.getKLine("600004", KLinePeriod.DAY) }
        provider.firstStarted.await()
        val waiter = async { service.getKLine("600004", KLinePeriod.DAY) }
        delay(50)

        owner.cancelAndJoin()
        withTimeout(1_000) {
            provider.secondStarted.await()
            provider.releaseSecond.complete(Unit)
            assertTrue(waiter.await().isSuccess)
        }
        assertEquals(2, provider.kLineCalls)
    }

    @Test
    fun `propagates cancellation instead of wrapping it as a failed quote result`() {
        runBlocking {
            val provider = CancellingProvider()
            val service = StockQuoteService(
                mockProvider = provider,
                realProvider = provider,
                useMockData = { false }
            )

            assertFailsWith<CancellationException> {
                service.getQuote("600004")
            }
        }
    }

    private open class CountingProvider : StockDataProvider {
        var kLineCalls = 0
        var auctionCalls = 0
        var stockNewsCalls = 0
        var hotNewsCalls = 0
        var allNewsCalls = 0

        override suspend fun search(keyword: String): List<StockSearchResult> = emptyList()

        open override suspend fun getQuote(symbol: String): StockQuote = quote(symbol)

        override suspend fun getKLine(symbol: String, period: KLinePeriod): List<KLinePoint> {
            kLineCalls++
            return listOf(
                KLinePoint(
                    time = "2026-06-08",
                    open = 8.0,
                    close = 8.2,
                    low = 7.9,
                    high = 8.3,
                    volume = 100L
                )
            )
        }

        override suspend fun getIntraday(symbol: String): List<IntradayPoint> = emptyList()

        override suspend fun getTradeDetails(symbol: String, limit: Int): List<TradeDetail> = emptyList()

        override suspend fun getAuctionDetails(symbol: String): List<TradeDetail> {
            auctionCalls++
            return listOf(
                TradeDetail(
                    time = "09:15:00",
                    price = 8.1,
                    volume = 10L,
                    amount = 810.0,
                    side = "买盘"
                )
            )
        }

        override suspend fun getStockNews(symbol: String, name: String, limit: Int): List<NewsItem> {
            stockNewsCalls++
            return listOf(news("个股新闻"))
        }

        override suspend fun getHotNews(limit: Int): List<NewsItem> {
            hotNewsCalls++
            return listOf(news("热点新闻"))
        }

        override suspend fun getAllNews(limit: Int): List<NewsItem> {
            allNewsCalls++
            return listOf(news("财经快讯"))
        }

        private fun quote(symbol: String): StockQuote {
            return StockQuote(
                symbol = symbol,
                name = "Test",
                price = 8.2,
                change = 0.1,
                changePercent = 1.23,
                open = 8.1,
                high = 8.3,
                low = 8.0,
                previousClose = 8.1,
                volume = 1000L,
                amount = 8200.0,
                updatedAt = Instant.now().toString()
            )
        }

        private fun news(title: String): NewsItem {
            return NewsItem(
                title = title,
                summary = "",
                url = "https://example.com/news",
                source = "Test",
                time = "2026-06-08 10:30:00"
            )
        }
    }

    private class CancellingProvider : CountingProvider() {
        override suspend fun getQuote(symbol: String): StockQuote {
            throw CancellationException("cancelled")
        }
    }

    private class NamedProvider(private val label: String) : CountingProvider() {
        override suspend fun getKLine(symbol: String, period: KLinePeriod): List<KLinePoint> {
            kLineCalls++
            return listOf(
                KLinePoint(
                    time = label,
                    open = 1.0,
                    close = 1.0,
                    low = 1.0,
                    high = 1.0,
                    volume = 1L
                )
            )
        }
    }

    private class DelayedKLineProvider : CountingProvider() {
        val kLineStarted = CompletableDeferred<Unit>()
        val releaseKLine = CompletableDeferred<Unit>()
        var delayedKLineCalls = 0

        override suspend fun getKLine(symbol: String, period: KLinePeriod): List<KLinePoint> {
            delayedKLineCalls++
            kLineStarted.complete(Unit)
            releaseKLine.await()
            return listOf(
                KLinePoint(
                    time = "2026-06-08",
                    open = 8.0,
                    close = 8.2,
                    low = 7.9,
                    high = 8.3,
                    volume = 100L
                )
            )
        }
    }

    private class DelayedHotNewsProvider : CountingProvider() {
        val firstStarted = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()

        override suspend fun getHotNews(limit: Int): List<NewsItem> {
            hotNewsCalls++
            val call = hotNewsCalls
            if (call == 1) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            } else {
                secondStarted.complete(Unit)
                releaseSecond.await()
            }
            return listOf(
                NewsItem(
                    title = "热点新闻 $call",
                    summary = "",
                    url = "https://example.com/news/$call",
                    source = "Test",
                    time = "2026-06-09 10:30:00"
                )
            )
        }
    }

    private class CancelledOwnerKLineProvider : CountingProvider() {
        val firstStarted = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()

        override suspend fun getKLine(symbol: String, period: KLinePeriod): List<KLinePoint> {
            kLineCalls++
            if (kLineCalls == 1) {
                firstStarted.complete(Unit)
                CompletableDeferred<Unit>().await()
            }
            secondStarted.complete(Unit)
            releaseSecond.await()
            return listOf(
                KLinePoint(
                    time = "2026-06-08",
                    open = 8.0,
                    close = 8.2,
                    low = 7.9,
                    high = 8.3,
                    volume = 100L
                )
            )
        }
    }
}
