package com.stockplugin.smart

import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.KLinePoint
import com.stockplugin.data.NewsItem
import com.stockplugin.data.StockQuote
import com.stockplugin.data.TechnicalSignalReport
import com.stockplugin.data.TradeDetail
import java.time.Instant
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartSignalAnalyzerTest {

    private val now = Instant.parse("2026-06-09T10:00:00Z")

    @Test
    fun `creates high severity price radar events from quote percent change`() {
        val result = SmartSignalAnalyzer.analyze(
            listOf(
                snapshot("600004", quote = quote("600004", changePercent = 3.2)),
                snapshot("000001", quote = quote("000001", changePercent = -3.5))
            ),
            now = now
        )

        val surge = result.events.single { it.type == SmartRadarEventType.PRICE_SURGE }
        val drop = result.events.single { it.type == SmartRadarEventType.PRICE_DROP }

        assertEquals("600004", surge.symbol)
        assertEquals(SmartSignalSeverity.HIGH, surge.severity)
        assertEquals(now, surge.createdAt)
        assertTrue(surge.evidence.any { it.contains("+3.20%") })
        assertEquals("000001", drop.symbol)
        assertEquals(SmartSignalSeverity.HIGH, drop.severity)
        assertTrue(drop.evidence.any { it.contains("-3.50%") })
    }

    @Test
    fun `detects volume spike and raises volume score`() {
        val result = SmartSignalAnalyzer.analyze(
            listOf(
                snapshot(
                    "600004",
                    quote = quote("600004", volume = 2_000_000L),
                    intraday = listOf(
                        intraday("09:30", 8.0, 100),
                        intraday("09:31", 8.1, 120),
                        intraday("09:32", 8.2, 90),
                        intraday("09:33", 8.3, 110),
                        intraday("09:34", 8.4, 100),
                        intraday("09:35", 8.5, 1_000)
                    )
                )
            ),
            now = now
        )

        val event = result.events.single { it.type == SmartRadarEventType.VOLUME_SPIKE }
        val scorecard = result.scorecards.single()

        assertEquals(SmartSignalSeverity.HIGH, event.severity)
        assertTrue(event.evidence.any { it.contains("9.62") })
        assertTrue(scorecard.volumeScore >= 80)
        assertTrue(scorecard.explanations.any { it.contains("分时放量") })
    }

    @Test
    fun `detects news keywords and reflects negative keywords in risk notes`() {
        val result = SmartSignalAnalyzer.analyze(
            listOf(
                snapshot(
                    "600004",
                    quote = quote("600004", changePercent = 0.5),
                    news = listOf(
                        news("公司公告：拟并购资产，市场解读利好"),
                        news("重要股东计划减持股份")
                    )
                )
            ),
            now = now
        )

        val event = result.events.single { it.type == SmartRadarEventType.NEWS_SIGNAL }
        val scorecard = result.scorecards.single()

        assertEquals(SmartSignalSeverity.HIGH, event.severity)
        assertTrue(event.evidence.any { it.contains("公告") })
        assertTrue(scorecard.newsScore >= 70)
        assertTrue(scorecard.riskNotes.any { it.contains("减持") })
    }

    @Test
    fun `ignores stale news keywords for realtime smart signals`() {
        val result = SmartSignalAnalyzer.analyze(
            listOf(
                snapshot(
                    "600004",
                    quote = quote("600004", changePercent = 0.5),
                    news = listOf(
                        news("白云机场航线恢复", time = "2026-06-09 09:30:00"),
                        news("旧闻：重要股东计划减持股份", time = "2026-05-20 09:30:00")
                    )
                )
            ),
            now = now
        )

        val scorecard = result.scorecards.single()

        assertTrue(result.events.none { it.type == SmartRadarEventType.NEWS_SIGNAL })
        assertFalse(scorecard.riskNotes.any { it.contains("减持") })
        assertFalse(scorecard.explanations.any { it.contains("减持") })
    }

    @Test
    fun `creates breakout and technical signal events when references are crossed`() {
        val result = SmartSignalAnalyzer.analyze(
            listOf(
                snapshot(
                    "600004",
                    quote = quote("600004", price = 12.0, open = 10.0, previousClose = 10.0, changePercent = 2.0),
                    dayK = listOf(
                        kline("2026-06-05", high = 10.8, close = 10.2),
                        kline("2026-06-06", high = 11.2, close = 10.8),
                        kline("2026-06-08", high = 11.5, close = 11.0)
                    ),
                    technicalReport = TechnicalSignalReport(
                        label = "偏多",
                        score = 4,
                        maxScore = 5,
                        reasons = listOf("MA5/MA10/MA20多头排列")
                    )
                )
            ),
            now = now
        )

        val breakout = result.events.single { it.type == SmartRadarEventType.BREAKOUT }
        val technical = result.events.single { it.type == SmartRadarEventType.TECHNICAL_SIGNAL }

        assertEquals(SmartSignalSeverity.MEDIUM, breakout.severity)
        assertTrue(breakout.evidence.any { it.contains("近K高点") })
        assertEquals(SmartSignalSeverity.HIGH, technical.severity)
        assertTrue(technical.description.contains("偏多"))
    }

    @Test
    fun `does not create breakout event for tiny uptick over open and previous close`() {
        val result = SmartSignalAnalyzer.analyze(
            listOf(
                snapshot(
                    "600004",
                    quote = quote("600004", price = 10.01, open = 10.0, previousClose = 10.0, changePercent = 0.1)
                )
            ),
            now = now
        )

        assertTrue(result.events.none { it.type == SmartRadarEventType.BREAKOUT })
    }

    @Test
    fun `keeps scorecard available when optional data is missing`() {
        val result = SmartSignalAnalyzer.analyze(
            listOf(
                SmartSignalSnapshot(
                    symbol = "600004",
                    name = "白云机场",
                    quote = null,
                    missingData = listOf("行情", "资讯")
                )
            ),
            now = now
        )

        val scorecard = result.scorecards.single()

        assertTrue(result.events.isEmpty())
        assertEquals("600004", scorecard.symbol)
        assertEquals(listOf("行情", "资讯"), scorecard.missingData)
        assertEquals(0, scorecard.eventCount)
    }

    @Test
    fun `detects auction buy and sell imbalance as radar events`() {
        val result = SmartSignalAnalyzer.analyze(
            listOf(
                snapshot(
                    "600004",
                    quote = quote("600004"),
                    auctionDetails = listOf(
                        trade("09:24:50", side = "买盘", volume = 900),
                        trade("09:24:55", side = "卖盘", volume = 100)
                    )
                )
            ),
            now = now
        )

        val event = result.events.single { it.type == SmartRadarEventType.AUCTION_SIGNAL }

        assertEquals(SmartSignalSeverity.MEDIUM, event.severity)
        assertTrue(event.description.contains("买盘"))
    }

    @Test
    fun `formats event evidence with locale independent decimal points`() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            val result = SmartSignalAnalyzer.analyze(
                listOf(
                    snapshot(
                        "600004",
                        quote = quote("600004", price = 9.12, changePercent = 3.64)
                    )
                ),
                now = now
            )

            val text = (result.events.flatMap { listOf(it.description) + it.evidence } +
                result.scorecards.flatMap { it.explanations }).joinToString("\n")

            assertTrue(text.contains("+3.64%"))
            assertTrue(text.contains("9.12"))
            assertFalse(text.contains("+3,64%"))
            assertFalse(text.contains("9,12"))
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    private fun snapshot(
        symbol: String,
        quote: StockQuote? = quote(symbol),
        intraday: List<IntradayPoint> = emptyList(),
        dayK: List<KLinePoint> = emptyList(),
        auctionDetails: List<TradeDetail> = emptyList(),
        news: List<NewsItem> = emptyList(),
        technicalReport: TechnicalSignalReport? = null,
        missingData: List<String> = emptyList()
    ): SmartSignalSnapshot {
        return SmartSignalSnapshot(
            symbol = symbol,
            name = quote?.name ?: symbol,
            quote = quote,
            intraday = intraday,
            dayK = dayK,
            auctionDetails = auctionDetails,
            news = news,
            technicalReport = technicalReport,
            missingData = missingData
        )
    }

    private fun quote(
        symbol: String,
        price: Double = 8.31,
        changePercent: Double = 0.0,
        open: Double = 8.0,
        previousClose: Double = 8.0,
        volume: Long = 100_000L
    ): StockQuote {
        val change = previousClose * changePercent / 100.0
        return StockQuote(
            symbol = symbol,
            name = if (symbol == "600004") "白云机场" else symbol,
            price = price,
            change = change,
            changePercent = changePercent,
            open = open,
            high = maxOf(price, open),
            low = minOf(price, open),
            previousClose = previousClose,
            volume = volume,
            amount = price * volume,
            updatedAt = "2026-06-09 10:00:00"
        )
    }

    private fun intraday(time: String, price: Double, volume: Long): IntradayPoint {
        return IntradayPoint(time = time, price = price, volume = volume)
    }

    private fun kline(time: String, high: Double, close: Double): KLinePoint {
        return KLinePoint(time = time, open = close - 0.1, close = close, low = close - 0.2, high = high, volume = 100)
    }

    private fun news(title: String, time: String = "2026-06-09"): NewsItem {
        return NewsItem(title = title, summary = "", url = "https://example.com", source = "Test", time = time)
    }

    private fun trade(time: String, side: String, volume: Long): TradeDetail {
        return TradeDetail(time = time, price = 8.3, volume = volume, amount = 8.3 * volume, side = side)
    }
}
