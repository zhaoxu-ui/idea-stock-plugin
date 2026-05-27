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
            tradeDetails = listOf(TradeDetail("13:12:03", 8.21, 3L, 2463.0, "买盘"))
        )

        assertContains(script, "window.updateRealtimeData")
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
            redUpGreenDown = true
        )

        assertContains(html, "window.updateRealtimeData")
    }
}
