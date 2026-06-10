package com.stockplugin.ui

import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.KLinePeriod
import com.stockplugin.data.KLinePoint
import com.stockplugin.data.NewsItem
import com.stockplugin.data.StockDataProvider
import com.stockplugin.data.StockQuote
import com.stockplugin.data.StockSearchResult
import com.stockplugin.data.TradeDetail
import com.stockplugin.ai.StockAiClient
import com.stockplugin.ai.StockAiCompletion
import com.stockplugin.ai.StockAiConnectionSettings
import com.stockplugin.ai.StockAiPrompt
import com.stockplugin.smart.SmartAlertNotifier
import com.stockplugin.smart.SmartSignalSnapshot
import com.stockplugin.smart.SmartAnalysisResult
import com.stockplugin.smart.SmartRadarEvent
import com.stockplugin.smart.SmartRadarEventType
import com.stockplugin.smart.SmartScorecard
import com.stockplugin.smart.SmartSignalSeverity
import com.stockplugin.smart.SmartNotificationSink
import com.stockplugin.service.StockAiAnalysisService
import com.stockplugin.service.StockQuoteService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.awt.event.MouseEvent
import java.time.Duration
import java.time.Instant
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextArea
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StockSmartPanelTest {

    @Test
    fun `render tracker skips unchanged analysis`() {
        val tracker = StockSmartRenderTracker()
        val model = StockSmartViewModel.empty()

        assertTrue(tracker.shouldRender(model))
        assertFalse(tracker.shouldRender(model))

        assertTrue(tracker.shouldRender(StockSmartViewModel.loading()))
    }

    @Test
    fun `refresh policy drops ordinary refresh while smart analysis is running`() {
        assertTrue(StockSmartRefreshRequestPolicy.shouldStartRefresh(active = false, forceRefresh = false))
        assertFalse(StockSmartRefreshRequestPolicy.shouldStartRefresh(active = true, forceRefresh = false))
        assertTrue(StockSmartRefreshRequestPolicy.shouldStartRefresh(active = true, forceRefresh = true))
    }

    @Test
    fun `refresh policy starts ordinary refresh when input changed while smart analysis is running`() {
        assertTrue(
            StockSmartRefreshRequestPolicy.shouldStartRefresh(
                active = true,
                forceRefresh = false,
                inputChanged = true
            )
        )
    }

    @Test
    fun `refresh policy throttles ordinary refresh after recent completion`() {
        val now = Instant.parse("2026-06-09T10:00:30Z")
        val minInterval = Duration.ofSeconds(20)

        assertFalse(
            StockSmartRefreshRequestPolicy.shouldStartRefresh(
                active = false,
                forceRefresh = false,
                lastCompletedAt = Instant.parse("2026-06-09T10:00:15Z"),
                now = now,
                minInterval = minInterval
            )
        )
        assertTrue(
            StockSmartRefreshRequestPolicy.shouldStartRefresh(
                active = false,
                forceRefresh = false,
                lastCompletedAt = Instant.parse("2026-06-09T10:00:09Z"),
                now = now,
                minInterval = minInterval
            )
        )
        assertTrue(
            StockSmartRefreshRequestPolicy.shouldStartRefresh(
                active = false,
                forceRefresh = true,
                lastCompletedAt = Instant.parse("2026-06-09T10:00:29Z"),
                now = now,
                minInterval = minInterval
            )
        )
    }

    @Test
    fun `refresh policy starts ordinary refresh when input symbols changed inside throttle window`() {
        assertTrue(
            StockSmartRefreshRequestPolicy.shouldStartRefresh(
                active = false,
                forceRefresh = false,
                lastCompletedAt = Instant.parse("2026-06-09T10:00:15Z"),
                now = Instant.parse("2026-06-09T10:00:30Z"),
                minInterval = Duration.ofSeconds(20),
                inputChanged = true
            )
        )
    }

    @Test
    fun `smart input signature changes when quote fields used by analysis change`() {
        val previous = StockSmartInputSignature.from(
            symbols = listOf("600004"),
            quotes = mapOf("600004" to quote("600004", price = 8.0, changePercent = 2.9))
        )
        val next = StockSmartInputSignature.from(
            symbols = listOf("600004"),
            quotes = mapOf("600004" to quote("600004", price = 8.1, changePercent = 3.2))
        )

        assertTrue(previous != next)
    }

    @Test
    fun `smart input signature ignores timestamp only and hidden quote noise`() {
        val previous = StockSmartInputSignature.from(
            symbols = listOf("600004"),
            quotes = mapOf(
                "600004" to quote(
                    "600004",
                    price = 9.121,
                    changePercent = 3.641,
                    updatedAt = "2026-06-09 10:00:00"
                )
            )
        )
        val next = StockSmartInputSignature.from(
            symbols = listOf("600004"),
            quotes = mapOf(
                "600004" to quote(
                    "600004",
                    price = 9.124,
                    changePercent = 3.644,
                    updatedAt = "2026-06-09 10:00:05"
                )
            )
        )

        assertEquals(previous, next)
    }

    @Test
    fun `smart input signature changes when quote freshness minute changes`() {
        val previous = StockSmartInputSignature.from(
            symbols = listOf("600004"),
            quotes = mapOf(
                "600004" to quote(
                    "600004",
                    price = 9.12,
                    changePercent = 3.64,
                    updatedAt = "2026-06-09 10:00:59"
                )
            )
        )
        val next = StockSmartInputSignature.from(
            symbols = listOf("600004"),
            quotes = mapOf(
                "600004" to quote(
                    "600004",
                    price = 9.12,
                    changePercent = 3.64,
                    updatedAt = "2026-06-09 10:01:00"
                )
            )
        )

        assertTrue(previous != next)
    }

    @Test
    fun `completion side effects apply only for latest smart request`() {
        assertTrue(
            StockSmartRefreshRequestPolicy.shouldApplyCompletionSideEffects(
                requestId = 2L,
                latestRequestId = 2L,
                disposed = false
            )
        )
        assertFalse(
            StockSmartRefreshRequestPolicy.shouldApplyCompletionSideEffects(
                requestId = 1L,
                latestRequestId = 2L,
                disposed = false
            )
        )
        assertFalse(
            StockSmartRefreshRequestPolicy.shouldApplyCompletionSideEffects(
                requestId = 2L,
                latestRequestId = 2L,
                disposed = true
            )
        )
    }

    @Test
    fun `snapshot cache reuses supplemental data with latest quote`() {
        val cache = StockSmartSnapshotCache(
            ttl = Duration.ofMinutes(1),
            now = { Instant.parse("2026-06-09T10:00:00Z") }
        )
        val cached = SmartSignalSnapshot(
            symbol = "600004",
            name = "旧名称",
            quote = quote("600004", name = "旧名称", price = 8.0),
            intraday = listOf(IntradayPoint("10:00", 8.0, 100)),
            missingData = emptyList()
        )

        cache.put(cached)

        val reused = cache.get(
            symbol = "600004",
            quote = quote("600004", name = "白云机场", price = 9.0),
            forceRefresh = false
        )

        assertEquals(9.0, reused?.quote?.price)
        assertEquals("白云机场", reused?.name)
        assertEquals(cached.intraday, reused?.intraday)
        assertFalse(reused?.missingData?.contains("行情") ?: true)
    }

    @Test
    fun `snapshot cache refreshes supplemental data when quote freshness minute changes`() {
        val cache = StockSmartSnapshotCache(
            ttl = Duration.ofMinutes(1),
            now = { Instant.parse("2026-06-09T10:00:00Z") }
        )
        cache.put(
            SmartSignalSnapshot(
                symbol = "600004",
                name = "白云机场",
                quote = quote("600004", price = 8.0, updatedAt = "2026-06-09 10:00:59"),
                intraday = listOf(IntradayPoint("10:00", 8.0, 100)),
                missingData = emptyList()
            )
        )

        val reused = cache.get(
            symbol = "600004",
            quote = quote("600004", price = 8.1, updatedAt = "2026-06-09 10:01:00"),
            forceRefresh = false
        )

        assertNull(reused)
    }

    @Test
    fun `snapshot cache does not reuse partial supplemental failures`() {
        val cache = StockSmartSnapshotCache(
            ttl = Duration.ofMinutes(1),
            now = { Instant.parse("2026-06-09T10:00:00Z") }
        )

        cache.put(
            SmartSignalSnapshot(
                symbol = "600004",
                name = "白云机场",
                quote = quote("600004", price = 8.0),
                intraday = listOf(IntradayPoint("10:00", 8.0, 100)),
                missingData = listOf("资讯")
            )
        )

        assertNull(cache.get("600004", quote("600004", price = 8.1), forceRefresh = false))
    }

    @Test
    fun `snapshot cache expires and force refresh bypasses cached data`() {
        var now = Instant.parse("2026-06-09T10:00:00Z")
        val cache = StockSmartSnapshotCache(
            ttl = Duration.ofSeconds(30),
            now = { now }
        )
        cache.put(
            SmartSignalSnapshot(
                symbol = "600004",
                name = "白云机场",
                quote = quote("600004", price = 8.0)
            )
        )

        assertTrue(cache.get("600004", quote("600004", price = 8.1), forceRefresh = true) == null)
        assertTrue(cache.get("600004", quote("600004", price = 8.1), forceRefresh = false) != null)

        now = Instant.parse("2026-06-09T10:00:31Z")

        assertTrue(cache.get("600004", quote("600004", price = 8.2), forceRefresh = false) == null)
    }

    @Test
    fun `snapshot cache prunes expired entries and evicts oldest values`() {
        var now = Instant.parse("2026-06-09T10:00:00Z")
        val cache = StockSmartSnapshotCache(
            ttl = Duration.ofSeconds(30),
            maxEntries = 2,
            now = { now }
        )

        cache.put(SmartSignalSnapshot(symbol = "old", name = "old", quote = quote("old", price = 1.0)))
        now = Instant.parse("2026-06-09T10:00:31Z")
        cache.put(SmartSignalSnapshot(symbol = "first", name = "first", quote = quote("first", price = 2.0)))

        assertTrue(cache.get("old", quote("old", price = 1.1), forceRefresh = false) == null)

        now = Instant.parse("2026-06-09T10:00:32Z")
        cache.put(SmartSignalSnapshot(symbol = "second", name = "second", quote = quote("second", price = 3.0)))
        now = Instant.parse("2026-06-09T10:00:33Z")
        cache.put(SmartSignalSnapshot(symbol = "third", name = "third", quote = quote("third", price = 4.0)))

        assertTrue(cache.get("first", quote("first", price = 2.1), forceRefresh = false) == null)
        assertTrue(cache.get("second", quote("second", price = 3.1), forceRefresh = false) != null)
        assertTrue(cache.get("third", quote("third", price = 4.1), forceRefresh = false) != null)
    }

    @Test
    fun `snapshot builder keeps missing data notes when optional requests fail`() {
        val snapshot = StockSmartSnapshotBuilder.buildSnapshot(
            symbol = "600004",
            quote = null,
            intraday = Result.failure(IllegalStateException("intraday failed")),
            dayK = Result.success(emptyList()),
            auctionDetails = Result.success(emptyList()),
            tradeDetails = Result.success(emptyList()),
            news = Result.failure(IllegalStateException("news failed"))
        )

        assertEquals("600004", snapshot.symbol)
        assertEquals(listOf("行情", "分时", "资讯"), snapshot.missingData)
        assertTrue(snapshot.intraday.isEmpty())
        assertTrue(snapshot.news.isEmpty())
    }

    @Test
    fun `view model exposes radar cards and review lines`() {
        val model = StockSmartViewModel.from(
            analysis = SmartAnalysisResult(
                events = listOf(event("600004")),
                scorecards = listOf(scorecard("600004", attentionScore = 86))
            ),
            reviewLines = listOf("重点关注：600004")
        )

        assertEquals(null, model.message)
        assertEquals("600004", model.radarRows.single().symbol)
        assertEquals("600004", model.scoreRows.single().symbol)
        assertEquals(listOf("重点关注：600004"), model.reviewLines)
    }

    @Test
    fun `clicking smart row child components selects the row symbol`() {
        var selectedSymbol: String? = null
        val panel = StockSmartPanel(
            quoteService = StockQuoteService(useMockData = { true }),
            onSymbolSelected = { selectedSymbol = it },
            runOnUiThread = { it() }
        )
        val row = StockSmartScoreRow.from(scorecard("600004", attentionScore = 86))
        val rowPanel = panel.invokeScoreRowPanel(row)
        val title = rowPanel.components.filterIsInstance<JLabel>().first()
        val body = rowPanel.components.filterIsInstance<JTextArea>().first()

        title.dispatchClick()

        assertEquals("600004", selectedSymbol)
        selectedSymbol = null

        body.dispatchClick()

        assertEquals("600004", selectedSymbol)
        panel.dispose()
    }

    @Test
    fun `stale smart refresh result does not notify after a newer request id`() = runBlocking {
        val provider = BlockingSmartProvider()
        val sentEvents = mutableListOf<SmartRadarEvent>()
        val panel = StockSmartPanel(
            quoteService = StockQuoteService(
                mockProvider = provider,
                realProvider = provider,
                useMockData = { false }
            ),
            alertNotifier = SmartAlertNotifier(
                sink = SmartNotificationSink { sentEvents.add(it) },
                dedupeWindow = Duration.ZERO
            ),
            runOnUiThread = { it() }
        )

        panel.refreshSmartData(
            symbols = listOf("600004"),
            quotes = mapOf("600004" to quote("600004", name = "白云机场", price = 9.0, changePercent = 3.45))
        )
        provider.awaitIntradayStarted()

        panel.advanceRequestSequenceForTest()
        provider.releaseIntraday()
        withTimeout(1_000) {
            while (provider.stockNewsCalls == 0) {
                delay(10)
            }
        }
        delay(100)

        assertTrue(sentEvents.isEmpty())
        panel.dispose()
    }

    @Test
    fun `smart panel renders local analysis before cloud ai completion`() = runBlocking {
        val aiClient = BlockingAiClient()
        val panel = StockSmartPanel(
            quoteService = StockQuoteService(useMockData = { true }),
            aiAnalysisService = StockAiAnalysisService(
                settingsProvider = { aiSettings() },
                client = aiClient
            ),
            runOnUiThread = { it() }
        )

        panel.refreshSmartData(
            symbols = listOf("600004"),
            quotes = mapOf("600004" to quote("600004", name = "白云机场", price = 9.0, changePercent = 3.45))
        )

        withTimeout(3_000) { aiClient.awaitStarted() }
        withTimeout(1_000) {
            while (panel.visibleTexts().none { it.contains("AI 解读加载中") }) {
                delay(10)
            }
        }

        val loadingTexts = panel.visibleTexts()
        assertTrue(loadingTexts.any { it.contains("雷达") })
        assertTrue(loadingTexts.any { it.contains("机会卡片") })
        assertTrue(loadingTexts.any { it.contains("AI 解读加载中") })

        aiClient.complete("AI 建议关注量能是否延续")

        withTimeout(1_000) {
            while (panel.visibleTexts().none { it.contains("AI 建议关注量能是否延续") }) {
                delay(10)
            }
        }

        panel.dispose()
    }

    @Test
    fun `smart panel ignores cloud ai completion when selected symbol changes`() = runBlocking {
        val aiClient = OrderedBlockingAiClient()
        val panel = StockSmartPanel(
            quoteService = StockQuoteService(useMockData = { true }),
            aiAnalysisService = StockAiAnalysisService(
                settingsProvider = { aiSettings() },
                client = aiClient
            ),
            runOnUiThread = { it() }
        )

        panel.setSelectedSymbol("600004")
        panel.refreshSmartData(
            symbols = listOf("600004"),
            quotes = mapOf("600004" to quote("600004", name = "白云机场", price = 9.0, changePercent = 3.45))
        )

        withTimeout(3_000) { aiClient.awaitFirstStarted() }
        panel.setSelectedSymbol("000001")
        withTimeout(1_000) { aiClient.awaitSecondStarted() }
        aiClient.completeFirst("旧选中股票的 AI 解读")
        delay(100)

        assertFalse(panel.visibleTexts().any { it.contains("旧选中股票的 AI 解读") })
        aiClient.completeSecond("新选中股票的 AI 解读")
        withTimeout(1_000) {
            while (panel.visibleTexts().none { it.contains("新选中股票的 AI 解读") }) {
                delay(10)
            }
        }
        panel.dispose()
    }

    @Test
    fun `selected symbol change restarts cloud ai without leaving stale loading state`() = runBlocking {
        val aiClient = OrderedBlockingAiClient()
        val panel = StockSmartPanel(
            quoteService = StockQuoteService(useMockData = { true }),
            aiAnalysisService = StockAiAnalysisService(
                settingsProvider = { aiSettings() },
                client = aiClient
            ),
            runOnUiThread = { it() }
        )

        panel.setSelectedSymbol("600004")
        panel.refreshSmartData(
            symbols = listOf("600004", "000001"),
            quotes = mapOf(
                "600004" to quote("600004", name = "白云机场", price = 9.0, changePercent = 3.45),
                "000001" to quote("000001", name = "平安银行", price = 12.0, changePercent = 3.25)
            )
        )

        withTimeout(3_000) { aiClient.awaitFirstStarted() }
        panel.setSelectedSymbol("000001")
        withTimeout(1_000) { aiClient.awaitSecondStarted() }

        aiClient.completeFirst("旧选中股票的 AI 解读")
        aiClient.completeSecond("新选中股票的 AI 解读")

        withTimeout(1_000) {
            while (panel.visibleTexts().none { it.contains("新选中股票的 AI 解读") }) {
                delay(10)
            }
        }

        assertTrue(aiClient.secondPrompt().user.contains("当前选中：000001"))
        assertFalse(panel.visibleTexts().any { it.contains("旧选中股票的 AI 解读") })
        assertFalse(panel.visibleTexts().any { it == "AI 解读加载中..." })
        panel.dispose()
    }

    @Test
    fun `smart panel ignores cloud ai completion after signal cache is cleared`() = runBlocking {
        val aiClient = BlockingAiClient()
        val panel = StockSmartPanel(
            quoteService = StockQuoteService(useMockData = { true }),
            aiAnalysisService = StockAiAnalysisService(
                settingsProvider = { aiSettings() },
                client = aiClient
            ),
            runOnUiThread = { it() }
        )

        panel.refreshSmartData(
            symbols = listOf("600004"),
            quotes = mapOf("600004" to quote("600004", name = "白云机场", price = 9.0, changePercent = 3.45))
        )

        withTimeout(3_000) { aiClient.awaitStarted() }
        panel.clearSignalCache()
        withTimeout(1_000) { aiClient.awaitCancelled() }
        aiClient.complete("旧设置的 AI 解读")
        delay(100)

        assertFalse(panel.visibleTexts().any { it.contains("旧设置的 AI 解读") })
        panel.dispose()
    }

    @Test
    fun `selected symbol change refreshes cloud ai context inside throttle window`() = runBlocking {
        val aiClient = RecordingAiClient()
        val panel = StockSmartPanel(
            quoteService = StockQuoteService(useMockData = { true }),
            aiAnalysisService = StockAiAnalysisService(
                settingsProvider = { aiSettings() },
                client = aiClient
            ),
            runOnUiThread = { it() }
        )
        val symbols = listOf("600004")
        val quotes = mapOf("600004" to quote("600004", name = "白云机场", price = 9.0, changePercent = 3.45))

        panel.refreshSmartData(symbols = symbols, quotes = quotes)
        withTimeout(3_000) {
            while (aiClient.calls.get() < 1L) {
                delay(10)
            }
        }

        panel.setSelectedSymbol("600004")
        panel.refreshSmartData(symbols = symbols, quotes = quotes)

        withTimeout(1_000) {
            while (aiClient.calls.get() < 2L) {
                delay(10)
            }
        }

        assertTrue(aiClient.lastPrompt().user.contains("当前选中：600004"))
        panel.dispose()
    }

    private fun event(symbol: String): SmartRadarEvent {
        return SmartRadarEvent(
            symbol = symbol,
            name = "白云机场",
            type = SmartRadarEventType.PRICE_SURGE,
            severity = SmartSignalSeverity.HIGH,
            title = "涨幅异动",
            description = "白云机场 当前涨幅达到 +3.20%",
            evidence = listOf("涨跌幅 +3.20%"),
            createdAt = Instant.parse("2026-06-09T10:00:00Z")
        )
    }

    private fun scorecard(symbol: String, attentionScore: Int): SmartScorecard {
        return SmartScorecard(
            symbol = symbol,
            name = "白云机场",
            trendScore = 70,
            volumeScore = 65,
            newsScore = 20,
            riskScore = 10,
            attentionScore = attentionScore,
            explanations = listOf("涨跌幅 +3.20%"),
            riskNotes = emptyList(),
            missingData = emptyList(),
            eventCount = 1
        )
    }

    private fun quote(
        symbol: String,
        name: String = symbol,
        price: Double,
        changePercent: Double = 0.0,
        updatedAt: String = "2026-06-09 10:00:00"
    ): StockQuote {
        return StockQuote(
            symbol = symbol,
            name = name,
            price = price,
            change = 0.0,
            changePercent = changePercent,
            open = price,
            high = price,
            low = price,
            previousClose = price,
            volume = 100L,
            amount = price * 100,
            updatedAt = updatedAt
        )
    }

    private fun StockSmartPanel.invokeScoreRowPanel(row: StockSmartScoreRow): JPanel {
        val method = StockSmartPanel::class.java.getDeclaredMethod("scoreRowPanel", StockSmartScoreRow::class.java)
        method.isAccessible = true
        return method.invoke(this, row) as JPanel
    }

    private fun StockSmartPanel.advanceRequestSequenceForTest() {
        val field = StockSmartPanel::class.java.getDeclaredField("requestSequence")
        field.isAccessible = true
        (field.get(this) as AtomicLong).incrementAndGet()
    }

    private fun StockSmartPanel.visibleTexts(): List<String> {
        val texts = mutableListOf<String>()
        fun visit(component: java.awt.Component) {
            when (component) {
                is JLabel -> texts.add(component.text.orEmpty())
                is JTextArea -> texts.add(component.text.orEmpty())
            }
            if (component is java.awt.Container) {
                component.components.forEach(::visit)
            }
        }
        visit(this)
        return texts
    }

    private fun aiSettings(): StockAiConnectionSettings {
        return StockAiConnectionSettings(
            enabled = true,
            baseUrl = "https://api.example.com",
            apiKey = "sk-test",
            model = "deepseek-chat",
            timeout = Duration.ofSeconds(4)
        )
    }

    private fun java.awt.Component.dispatchClick() {
        dispatchEvent(
            MouseEvent(
                this,
                MouseEvent.MOUSE_CLICKED,
                System.currentTimeMillis(),
                0,
                4,
                4,
                1,
                false
            )
        )
    }

    private class BlockingSmartProvider : StockDataProvider {
        private val intradayStarted = CompletableDeferred<Unit>()
        private val intradayRelease = CompletableDeferred<Unit>()
        var stockNewsCalls = 0
            private set

        suspend fun awaitIntradayStarted() {
            intradayStarted.await()
        }

        fun releaseIntraday() {
            intradayRelease.complete(Unit)
        }

        override suspend fun search(keyword: String): List<StockSearchResult> = emptyList()

        override suspend fun getQuote(symbol: String): StockQuote = providerQuote(symbol)

        override suspend fun getKLine(symbol: String, period: KLinePeriod): List<KLinePoint> {
            return listOf(
                KLinePoint(
                    time = "2026-06-08",
                    open = 8.0,
                    close = 9.0,
                    low = 8.0,
                    high = 9.2,
                    volume = 1_000L
                )
            )
        }

        override suspend fun getIntraday(symbol: String): List<IntradayPoint> {
            intradayStarted.complete(Unit)
            intradayRelease.await()
            return listOf(IntradayPoint("10:00", 9.0, 10_000L))
        }

        override suspend fun getTradeDetails(symbol: String, limit: Int): List<TradeDetail> {
            return listOf(TradeDetail("10:00:01", 9.0, 10_000L, 90_000.0, "买盘"))
        }

        override suspend fun getAuctionDetails(symbol: String): List<TradeDetail> = emptyList()

        override suspend fun getStockNews(symbol: String, name: String, limit: Int): List<NewsItem> {
            stockNewsCalls++
            return emptyList()
        }

        override suspend fun getHotNews(limit: Int): List<NewsItem> = emptyList()

        override suspend fun getAllNews(limit: Int): List<NewsItem> = emptyList()

        private fun providerQuote(symbol: String): StockQuote {
            return StockQuote(
                symbol = symbol,
                name = "白云机场",
                price = 9.0,
                change = 0.3,
                changePercent = 3.45,
                open = 8.7,
                high = 9.2,
                low = 8.6,
                previousClose = 8.7,
                volume = 10_000L,
                amount = 90_000.0,
                updatedAt = "2026-06-09 10:00:00"
            )
        }
    }

    private class BlockingAiClient : StockAiClient {
        private val started = CompletableDeferred<Unit>()
        private val text = CompletableDeferred<String>()
        private val returned = CompletableDeferred<Unit>()
        private val cancelled = CompletableDeferred<Unit>()

        suspend fun awaitStarted() {
            started.await()
        }

        suspend fun awaitReturned() {
            returned.await()
        }

        suspend fun awaitCancelled() {
            cancelled.await()
        }

        fun complete(value: String) {
            text.complete(value)
        }

        override suspend fun complete(
            settings: StockAiConnectionSettings,
            prompt: StockAiPrompt
        ): Result<StockAiCompletion> {
            started.complete(Unit)
            return try {
                val completion = StockAiCompletion(text.await())
                returned.complete(Unit)
                Result.success(completion)
            } catch (e: CancellationException) {
                cancelled.complete(Unit)
                throw e
            }
        }
    }

    private class RecordingAiClient : StockAiClient {
        private val prompts = Collections.synchronizedList(mutableListOf<StockAiPrompt>())
        val calls = AtomicLong(0)

        override suspend fun complete(
            settings: StockAiConnectionSettings,
            prompt: StockAiPrompt
        ): Result<StockAiCompletion> {
            val call = calls.incrementAndGet()
            prompts.add(prompt)
            return Result.success(StockAiCompletion("AI 解读 $call"))
        }

        fun lastPrompt(): StockAiPrompt = prompts.last()
    }

    private class OrderedBlockingAiClient : StockAiClient {
        private val firstStarted = CompletableDeferred<Unit>()
        private val secondStarted = CompletableDeferred<Unit>()
        private val firstText = CompletableDeferred<String>()
        private val secondText = CompletableDeferred<String>()
        private val prompts = Collections.synchronizedList(mutableListOf<StockAiPrompt>())
        private val calls = AtomicLong(0)

        suspend fun awaitFirstStarted() {
            firstStarted.await()
        }

        suspend fun awaitSecondStarted() {
            secondStarted.await()
        }

        fun completeFirst(value: String) {
            firstText.complete(value)
        }

        fun completeSecond(value: String) {
            secondText.complete(value)
        }

        fun secondPrompt(): StockAiPrompt = prompts[1]

        override suspend fun complete(
            settings: StockAiConnectionSettings,
            prompt: StockAiPrompt
        ): Result<StockAiCompletion> {
            val call = calls.incrementAndGet()
            prompts.add(prompt)
            return when (call) {
                1L -> {
                    firstStarted.complete(Unit)
                    Result.success(StockAiCompletion(firstText.await()))
                }
                2L -> {
                    secondStarted.complete(Unit)
                    Result.success(StockAiCompletion(secondText.await()))
                }
                else -> error("Unexpected AI call $call")
            }
        }
    }
}
