package com.stockplugin.chart

import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.TradeDetail
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

class EChartsHtmlBuilderTest {

    @Test
    fun `realtime update script updates existing chart without replacing html`() {
        val script = EChartsHtmlBuilder.buildRealtimeUpdateScript(
            intraday = listOf(IntradayPoint("13:12", 8.21, 120L)),
            tradeDetails = listOf(TradeDetail("13:12:03", 8.21, 3L, 2463.0, "买盘")),
            previousClose = 8.40
        )

        assertContains(script, "window.updateRealtimeData")
        assertContains(script, "\"previousClose\": 8.4")
        assertContains(script, "\"time\":\"13:12\"")
        assertContains(script, "\"time\":\"13:12:03\"")
        assertFalse(script.contains("loadHTML"))
    }

    @Test
    fun `chart html exposes realtime update hook`() {
        val html = EChartsHtmlBuilder.buildChartHtml(
            symbol = "600004",
            name = "白云机场",
            intraday = emptyList(),
            klineDay = emptyList(),
            klineWeek = emptyList(),
            klineMonth = emptyList(),
            auctionDetails = emptyList(),
            tradeDetails = emptyList(),
            previousClose = 8.40,
            redUpGreenDown = true
        )

        assertContains(html, "window.updateRealtimeData")
    }

    @Test
    fun `intraday chart shows percent axis and tooltip fields`() {
        val html = EChartsHtmlBuilder.buildChartHtml(
            symbol = "600004",
            name = "白云机场",
            intraday = listOf(
                IntradayPoint("09:15", 40.00, 5000L),
                IntradayPoint("09:56", 37.20, 120L)
            ),
            klineDay = emptyList(),
            klineWeek = emptyList(),
            klineMonth = emptyList(),
            auctionDetails = emptyList(),
            tradeDetails = emptyList(),
            previousClose = 8.40,
            redUpGreenDown = true
        )

        assertContains(html, "昨收")
        assertContains(html, "涨跌幅")
        assertContains(html, "成交量")
        assertContains(html, "formatPercentByPrice")
        assertContains(html, "position: 'right'")
        assertContains(html, "animation: false")
        assertContains(html, "markLine: previousClose > 0 ? { animation: false")
        assertContains(html, "isContinuousIntradayTime")
        assertContains(html, "displayIntradayData")
        assertFalse(html.contains("\"time\":\"09:15\""))
    }

    @Test
    fun `intraday percent tooltip falls back to placeholder when previous close is missing`() {
        val html = EChartsHtmlBuilder.buildChartHtml(
            symbol = "600004",
            name = "白云机场",
            intraday = listOf(IntradayPoint("09:56", 8.21, 120L)),
            klineDay = emptyList(),
            klineWeek = emptyList(),
            klineMonth = emptyList(),
            auctionDetails = emptyList(),
            tradeDetails = emptyList(),
            previousClose = 0.0,
            redUpGreenDown = true
        )

        assertContains(html, "return '--';")
    }
}
