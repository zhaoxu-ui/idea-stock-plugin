package com.stockplugin.ui

import com.stockplugin.data.IntradayPoint
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StockChartPanelLoadPolicyTest {

    @Test
    fun `reloads same symbol when force refresh is requested`() {
        assertTrue(
            StockChartPanelLoadPolicy.shouldLoad(
                currentSymbol = "600004",
                nextSymbol = "600004",
                hadError = false,
                forceRefresh = true
            )
        )
    }

    @Test
    fun `skips same symbol when already loaded and no force refresh is requested`() {
        assertFalse(
            StockChartPanelLoadPolicy.shouldLoad(
                currentSymbol = "600004",
                nextSymbol = "600004",
                hadError = false,
                forceRefresh = false
            )
        )
    }

    @Test
    fun `collects chart data load warnings for failed sources`() {
        val snapshot = StockChartDataSnapshot.fromResults(
            intraday = Result.failure(IllegalStateException("分时接口超时")),
            dayK = Result.success(emptyList()),
            weekK = Result.success(emptyList()),
            monthK = Result.success(emptyList()),
            auctionDetails = Result.success(emptyList()),
            tradeDetails = Result.failure(IllegalStateException("成交明细接口超时"))
        )

        assertTrue(snapshot.intraday.isEmpty())
        assertContains(snapshot.warnings, "分时加载失败：分时接口超时")
        assertContains(snapshot.warnings, "成交明细加载失败：成交明细接口超时")
    }

    @Test
    fun `does not warn for successfully loaded chart data`() {
        val snapshot = StockChartDataSnapshot.fromResults(
            intraday = Result.success(listOf(IntradayPoint("09:30", 8.1, 100))),
            dayK = Result.success(emptyList()),
            weekK = Result.success(emptyList()),
            monthK = Result.success(emptyList()),
            auctionDetails = Result.success(emptyList()),
            tradeDetails = Result.success(emptyList())
        )

        assertTrue(snapshot.warnings.isEmpty())
    }
}
