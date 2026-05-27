package com.stockplugin.ui

import kotlin.test.Test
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
}
