package com.stockplugin.service

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StockRefreshSchedulerTest {

    @Test
    fun `normalizes refresh interval to at least one second`() {
        assertEquals(1, StockRefreshScheduler.normalizeIntervalSeconds(0))
        assertEquals(1, StockRefreshScheduler.normalizeIntervalSeconds(-5))
        assertEquals(5, StockRefreshScheduler.normalizeIntervalSeconds(5))
    }

    @Test
    fun `waits one interval before first automatic refresh`() {
        val scheduler = StockRefreshScheduler(isAutoRefreshTime = { true })
        val refreshed = CountDownLatch(1)
        scheduler.setRefreshCallback { refreshed.countDown() }

        try {
            scheduler.start(1)

            assertFalse(refreshed.await(250, TimeUnit.MILLISECONDS))
        } finally {
            scheduler.destroy()
        }
    }
}
