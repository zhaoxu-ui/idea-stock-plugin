package com.stockplugin.ui

import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.TradeDetail
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StockChartPanelLoadPolicyTest {

    @Test
    fun `chart browser is configured for immediate creation to avoid blank delayed browser`() {
        val options = StockChartBrowserFactory.creationOptions

        assertTrue(options.createImmediately)
        assertEquals("about:blank", options.initialUrl)
    }

    @Test
    fun `reloads same symbol when force refresh is requested`() {
        assertTrue(
            StockChartPanelLoadPolicy.shouldLoad(
                currentSymbol = "600004",
                nextSymbol = "600004",
                hadError = false,
                hadPartialLoad = false,
                forceRefresh = true
            )
        )
    }

    @Test
    fun `reloads same symbol after partial chart load warnings`() {
        assertTrue(
            StockChartPanelLoadPolicy.shouldLoad(
                currentSymbol = "600004",
                nextSymbol = "600004",
                hadError = false,
                hadPartialLoad = true,
                forceRefresh = false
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
                hadPartialLoad = false,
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

    @Test
    fun `accepts latest chart update for current symbol before disposal`() {
        assertTrue(
            StockAsyncRequestPolicy.shouldApply(
                requestId = 2L,
                latestRequestId = 2L,
                currentSymbol = "600004",
                requestedSymbol = "600004",
                disposed = false
            )
        )
    }

    @Test
    fun `rejects stale chart updates when a newer request is active`() {
        assertFalse(
            StockAsyncRequestPolicy.shouldApply(
                requestId = 1L,
                latestRequestId = 2L,
                currentSymbol = "600004",
                requestedSymbol = "600004"
            )
        )
    }

    @Test
    fun `rejects chart updates after disposal`() {
        assertFalse(
            StockAsyncRequestPolicy.shouldApply(
                requestId = 2L,
                latestRequestId = 2L,
                currentSymbol = "600004",
                requestedSymbol = "600004",
                disposed = true
            )
        )
    }

    @Test
    fun `rejects chart updates for a different current symbol`() {
        assertFalse(
            StockAsyncRequestPolicy.shouldApply(
                requestId = 2L,
                latestRequestId = 2L,
                currentSymbol = "000001",
                requestedSymbol = "600004",
                disposed = false
            )
        )
    }

    @Test
    fun `realtime refresh does not repeatedly full load after partial chart load`() {
        assertFalse(
            StockChartRealtimeRefreshPolicy.shouldLoadFullChart(
                currentSymbol = "600004",
                requestedSymbol = "600004",
                hadError = false
            )
        )
        assertTrue(
            StockChartRealtimeRefreshPolicy.shouldSkipRealtime(browserAvailable = false)
        )
        assertFalse(
            StockChartRealtimeRefreshPolicy.shouldLoadFullChart(
                currentSymbol = "600004",
                requestedSymbol = "600004",
                hadError = false
            )
        )
    }

    @Test
    fun `skips realtime script when either realtime data source fails`() {
        assertTrue(
            StockRealtimeUpdateResultPolicy.shouldBuildScript(
                intraday = Result.success(listOf(IntradayPoint("09:30", 8.1, 100))),
                tradeDetails = Result.success(listOf(trade("09:30:01", 8.1, 10)))
            )
        )
        assertFalse(
            StockRealtimeUpdateResultPolicy.shouldBuildScript(
                intraday = Result.failure(IllegalStateException("分时失败")),
                tradeDetails = Result.success(listOf(trade("09:30:01", 8.1, 10)))
            )
        )
        assertFalse(
            StockRealtimeUpdateResultPolicy.shouldBuildScript(
                intraday = Result.success(listOf(IntradayPoint("09:30", 8.1, 100))),
                tradeDetails = Result.failure(IllegalStateException("成交明细失败"))
            )
        )
    }

    @Test
    fun `skips realtime chart update when fingerprint is unchanged`() {
        val fingerprint = StockRealtimeUpdateFingerprint.from(
            intraday = listOf(IntradayPoint("09:30", 8.1, 100)),
            tradeDetails = listOf(trade("09:30:01", 8.1, 10)),
            previousClose = 8.0
        )

        assertFalse(StockRealtimeUpdatePolicy.shouldUpdate(fingerprint, fingerprint))
    }

    @Test
    fun `applies realtime chart update when latest trade or previous close changes`() {
        val previous = StockRealtimeUpdateFingerprint.from(
            intraday = listOf(IntradayPoint("09:30", 8.1, 100)),
            tradeDetails = listOf(trade("09:30:01", 8.1, 10)),
            previousClose = 8.0
        )
        val changedTrade = StockRealtimeUpdateFingerprint.from(
            intraday = listOf(IntradayPoint("09:30", 8.1, 100)),
            tradeDetails = listOf(trade("09:30:02", 8.2, 20)),
            previousClose = 8.0
        )
        val changedPreviousClose = StockRealtimeUpdateFingerprint.from(
            intraday = listOf(IntradayPoint("09:30", 8.1, 100)),
            tradeDetails = listOf(trade("09:30:01", 8.1, 10)),
            previousClose = 8.05
        )

        assertTrue(StockRealtimeUpdatePolicy.shouldUpdate(previous, changedTrade))
        assertTrue(StockRealtimeUpdatePolicy.shouldUpdate(previous, changedPreviousClose))
    }

    @Test
    fun `applies realtime chart update when earlier intraday point changes`() {
        val previous = StockRealtimeUpdateFingerprint.from(
            intraday = listOf(
                IntradayPoint("09:30", 8.1, 100),
                IntradayPoint("09:31", 8.2, 200)
            ),
            tradeDetails = listOf(trade("09:31:01", 8.2, 20)),
            previousClose = 8.0
        )
        val revisedEarlierPoint = StockRealtimeUpdateFingerprint.from(
            intraday = listOf(
                IntradayPoint("09:30", 8.15, 110),
                IntradayPoint("09:31", 8.2, 200)
            ),
            tradeDetails = listOf(trade("09:31:01", 8.2, 20)),
            previousClose = 8.0
        )

        assertTrue(StockRealtimeUpdatePolicy.shouldUpdate(previous, revisedEarlierPoint))
    }

    private fun trade(time: String, price: Double, volume: Long): TradeDetail {
        return TradeDetail(
            time = time,
            price = price,
            volume = volume,
            amount = price * volume,
            side = "买盘"
        )
    }

}
