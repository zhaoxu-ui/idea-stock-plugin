package com.stockplugin.chart

import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.KLinePoint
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
    fun `chart html uses provided local echarts script url instead of cdn`() {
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
            redUpGreenDown = true,
            echartsScriptUrl = "data:text/javascript;base64,ZXhhbXBsZQ=="
        )

        assertContains(html, "data:text/javascript;base64,ZXhhbXBsZQ==")
        assertFalse(html.contains("cdn.jsdelivr.net"))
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

    @Test
    fun `chart html renders load warnings`() {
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
            redUpGreenDown = true,
            echartsScriptUrl = "data:text/javascript;base64,ZXhhbXBsZQ==",
            warnings = listOf("分时加载失败：接口超时")
        )

        assertContains(html, "warningBar")
        assertContains(html, "分时加载失败：接口超时")
    }

    @Test
    fun `chart html escapes script and table data from market sources`() {
        val injectedScript = "</script><script>window.pwned=1</script>"
        val injectedHtml = "<img src=x onerror=alert(1)>"
        val html = EChartsHtmlBuilder.buildChartHtml(
            symbol = "600004",
            name = injectedScript,
            intraday = listOf(IntradayPoint("09:30", 8.21, 120L)),
            klineDay = emptyList(),
            klineWeek = emptyList(),
            klineMonth = emptyList(),
            auctionDetails = listOf(TradeDetail(injectedScript, 8.21, 3L, 2463.0, injectedHtml)),
            tradeDetails = listOf(TradeDetail(injectedScript, 8.21, 3L, 2463.0, injectedHtml)),
            previousClose = 8.40,
            redUpGreenDown = true,
            warnings = listOf(injectedScript)
        )

        assertFalse(html.contains(injectedScript))
        assertFalse(html.contains(injectedHtml))
        assertContains(html, "escapeHtml(row.time)")
        assertContains(html, "escapeHtml(row.side)")
    }

    @Test
    fun `kline chart renders moving average overlays`() {
        val html = EChartsHtmlBuilder.buildChartHtml(
            symbol = "600004",
            name = "白云机场",
            intraday = emptyList(),
            klineDay = listOf(
                KLinePoint("2026-06-01", 1.0, 1.0, 0.9, 1.1, 100),
                KLinePoint("2026-06-02", 2.0, 2.0, 1.9, 2.1, 100),
                KLinePoint("2026-06-03", 3.0, 3.0, 2.9, 3.1, 100),
                KLinePoint("2026-06-04", 4.0, 4.0, 3.9, 4.1, 100),
                KLinePoint("2026-06-05", 5.0, 5.0, 4.9, 5.1, 100)
            ),
            klineWeek = emptyList(),
            klineMonth = emptyList(),
            auctionDetails = emptyList(),
            tradeDetails = emptyList(),
            previousClose = 8.40,
            redUpGreenDown = true
        )

        assertContains(html, "var maDay5")
        assertContains(html, "MA5")
        assertContains(html, "{ name: 'MA5'")
        assertContains(html, "[null,null,null,null,3.0]")
    }
}
