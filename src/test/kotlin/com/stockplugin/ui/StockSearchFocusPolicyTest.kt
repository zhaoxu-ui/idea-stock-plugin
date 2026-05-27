package com.stockplugin.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StockSearchFocusPolicyTest {

    @Test
    fun `treats focused search field as active search`() {
        assertTrue(StockSearchFocusPolicy.isSearchActive(searchHasFocus = true, searchPopupVisible = false))
    }

    @Test
    fun `treats visible search popup as active search`() {
        assertTrue(StockSearchFocusPolicy.isSearchActive(searchHasFocus = false, searchPopupVisible = true))
    }

    @Test
    fun `skips chart realtime refresh while search is active`() {
        assertFalse(StockSearchFocusPolicy.shouldRefreshChartRealtime(searchActive = true))
    }

    @Test
    fun `allows chart realtime refresh when search is idle`() {
        assertTrue(StockSearchFocusPolicy.shouldRefreshChartRealtime(searchActive = false))
    }
}
