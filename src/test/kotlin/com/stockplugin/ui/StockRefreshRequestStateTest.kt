package com.stockplugin.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StockRefreshRequestStateTest {

    @Test
    fun `starts immediately when no refresh is active`() {
        val state = StockRefreshRequestState()

        assertTrue(state.tryStart(refreshNews = false))
        assertNull(state.finishAndConsumePendingRefreshNews())
    }

    @Test
    fun `queues refresh when another refresh is active`() {
        val state = StockRefreshRequestState()

        assertTrue(state.tryStart(refreshNews = false))
        assertFalse(state.tryStart(refreshNews = false))

        assertEquals(false, state.finishAndConsumePendingRefreshNews())
        assertTrue(state.tryStart(refreshNews = false))
    }

    @Test
    fun `keeps pending news refresh when any queued request needs news`() {
        val state = StockRefreshRequestState()

        assertTrue(state.tryStart(refreshNews = false))
        assertFalse(state.tryStart(refreshNews = true))
        assertFalse(state.tryStart(refreshNews = false))

        assertEquals(true, state.finishAndConsumePendingRefreshNews())
    }

    @Test
    fun `drops busy automatic refresh instead of queueing it`() {
        val state = StockRefreshRequestState()

        assertTrue(state.tryStart(refreshNews = false))
        assertFalse(state.tryStart(refreshNews = false, queueIfBusy = false))

        assertNull(state.finishAndConsumePendingRefreshNews())
    }

    @Test
    fun `reset clears active and pending refresh state`() {
        val state = StockRefreshRequestState()

        assertTrue(state.tryStart(refreshNews = false))
        assertFalse(state.tryStart(refreshNews = true))

        state.reset()

        assertNull(state.finishAndConsumePendingRefreshNews())
        assertTrue(state.tryStart(refreshNews = false))
    }

    @Test
    fun `smart refresh policy updates only when visible or forced`() {
        assertTrue(StockSmartRefreshPolicy.shouldRefreshSmartTab(smartTabSelected = true, forceRefresh = false))
        assertTrue(StockSmartRefreshPolicy.shouldRefreshSmartTab(smartTabSelected = false, forceRefresh = true))
        assertFalse(StockSmartRefreshPolicy.shouldRefreshSmartTab(smartTabSelected = false, forceRefresh = false))
    }

    @Test
    fun `tool window refresh flags are consumed after quote refresh`() {
        val flags = StockToolWindowRefreshFlags()

        flags.requestSettingsRefresh()

        val first = flags.consumeAfterQuoteRefresh(refreshNews = false, chartTabSelected = true)
        val second = flags.consumeAfterQuoteRefresh(refreshNews = false, chartTabSelected = true)
        val newsOnly = flags.consumeAfterQuoteRefresh(refreshNews = true, chartTabSelected = true)

        assertTrue(first.forceFullChartRefresh)
        assertTrue(first.forceTableRepaint)
        assertTrue(first.forceSmartRefresh)
        assertFalse(second.forceFullChartRefresh)
        assertFalse(second.forceTableRepaint)
        assertFalse(second.forceSmartRefresh)
        assertFalse(newsOnly.forceFullChartRefresh)
        assertFalse(newsOnly.forceTableRepaint)
        assertFalse(newsOnly.forceSmartRefresh)
    }

    @Test
    fun `tool window news refresh does not force hidden smart analysis`() {
        val flags = StockToolWindowRefreshFlags()

        val forces = flags.consumeAfterQuoteRefresh(refreshNews = true, chartTabSelected = false)

        assertFalse(forces.forceSmartRefresh)
    }

    @Test
    fun `tool window keeps pending chart force refresh while chart tab is hidden`() {
        val flags = StockToolWindowRefreshFlags()

        flags.requestSettingsRefresh()

        val hidden = flags.consumeAfterQuoteRefresh(refreshNews = false, chartTabSelected = false)
        val visibleChartForce = flags.consumeChartRefreshWhenVisible()
        val secondVisibleChartForce = flags.consumeChartRefreshWhenVisible()

        assertFalse(hidden.forceFullChartRefresh)
        assertTrue(hidden.forceTableRepaint)
        assertTrue(hidden.forceSmartRefresh)
        assertTrue(visibleChartForce)
        assertFalse(secondVisibleChartForce)
    }

    @Test
    fun `tool window does not repeat hidden smart force refresh while chart refresh is pending`() {
        val flags = StockToolWindowRefreshFlags()

        flags.requestSettingsRefresh()

        val firstHidden = flags.consumeAfterQuoteRefresh(refreshNews = false, chartTabSelected = false)
        val secondHidden = flags.consumeAfterQuoteRefresh(refreshNews = false, chartTabSelected = false)

        assertTrue(firstHidden.forceSmartRefresh)
        assertFalse(secondHidden.forceSmartRefresh)
        assertTrue(flags.consumeChartRefreshWhenVisible())
    }

    @Test
    fun `news refresh policy loads only when news tab is visible`() {
        assertTrue(StockNewsRefreshPolicy.shouldLoadNewsTab(newsTabSelected = true))
        assertFalse(StockNewsRefreshPolicy.shouldLoadNewsTab(newsTabSelected = false))
    }

    @Test
    fun `news refresh policy clears hidden stale news on force refresh`() {
        assertTrue(StockNewsRefreshPolicy.shouldClearHiddenNews(newsTabSelected = false, forceRefresh = true))
        assertFalse(StockNewsRefreshPolicy.shouldClearHiddenNews(newsTabSelected = true, forceRefresh = true))
        assertFalse(StockNewsRefreshPolicy.shouldClearHiddenNews(newsTabSelected = false, forceRefresh = false))
    }

    @Test
    fun `tool window remembers hidden news force refresh until news tab opens`() {
        val flags = StockToolWindowRefreshFlags()

        flags.requestNewsRefreshWhenVisible()

        assertTrue(flags.consumeNewsRefreshWhenVisible())
        assertFalse(flags.consumeNewsRefreshWhenVisible())
    }

    @Test
    fun `news load policy reloads when display name changes for same symbol`() {
        assertTrue(
            StockNewsLoadPolicy.shouldLoad(
                currentSymbol = "600004",
                currentName = "600004",
                symbol = "600004",
                name = "白云机场",
                forceRefresh = false
            )
        )
        assertFalse(
            StockNewsLoadPolicy.shouldLoad(
                currentSymbol = "600004",
                currentName = "白云机场",
                symbol = "600004",
                name = "白云机场",
                forceRefresh = false
            )
        )
        assertTrue(
            StockNewsLoadPolicy.shouldLoad(
                currentSymbol = "600004",
                currentName = "白云机场",
                symbol = "600004",
                name = "白云机场",
                forceRefresh = true
            )
        )
    }

    @Test
    fun `search popup cleanup policy clears only when popup has visible state`() {
        assertTrue(StockSearchPopupCleanupPolicy.shouldCleanup(popupVisible = true, itemCount = 0))
        assertTrue(StockSearchPopupCleanupPolicy.shouldCleanup(popupVisible = false, itemCount = 2))
        assertFalse(StockSearchPopupCleanupPolicy.shouldCleanup(popupVisible = false, itemCount = 0))
    }

    @Test
    fun `programmatic popup selection suppresses exactly one document search`() {
        val suppression = StockSearchSuppressionState()

        suppression.suppressNext()

        assertFalse(suppression.consumeShouldSearch())
        assertTrue(suppression.consumeShouldSearch())
    }

    @Test
    fun `search popup policy does not show results when anchor is hidden`() {
        assertFalse(
            StockSearchPopupPolicy.shouldShowResults(
                currentKeyword = "600004",
                requestedKeyword = "600004",
                resultCount = 1,
                anchorShowing = false
            )
        )
        assertTrue(
            StockSearchPopupPolicy.shouldShowResults(
                currentKeyword = "600004",
                requestedKeyword = "600004",
                resultCount = 1,
                anchorShowing = true
            )
        )
    }

    @Test
    fun `add stock result policy keeps search text when add is rejected`() {
        assertTrue(StockAddResultPolicy.shouldClearSearchAfterAdd(addSucceeded = true))
        assertFalse(StockAddResultPolicy.shouldClearSearchAfterAdd(addSucceeded = false))
        assertTrue(StockAddResultPolicy.shouldRefreshAfterAdd(addSucceeded = true))
        assertFalse(StockAddResultPolicy.shouldRefreshAfterAdd(addSucceeded = false))
    }

    @Test
    fun `chart refresh policy updates only when chart tab is visible`() {
        assertTrue(StockChartRefreshPolicy.shouldRefreshChart(chartTabSelected = true))
        assertFalse(StockChartRefreshPolicy.shouldRefreshChart(chartTabSelected = false))
    }
}
