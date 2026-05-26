package com.stockplugin.service

import java.time.DayOfWeek
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TradingSessionTest {

    @Test
    fun `allows auto refresh during morning and afternoon sessions`() {
        assertTrue(TradingSession.isAutoRefreshTime(at(DayOfWeek.TUESDAY, 9, 14)))
        assertTrue(TradingSession.isAutoRefreshTime(at(DayOfWeek.TUESDAY, 11, 29)))
        assertTrue(TradingSession.isAutoRefreshTime(at(DayOfWeek.TUESDAY, 13, 0)))
        assertTrue(TradingSession.isAutoRefreshTime(at(DayOfWeek.TUESDAY, 15, 9)))
    }

    @Test
    fun `blocks auto refresh before open during lunch and after close`() {
        assertFalse(TradingSession.isAutoRefreshTime(at(DayOfWeek.TUESDAY, 9, 13)))
        assertFalse(TradingSession.isAutoRefreshTime(at(DayOfWeek.TUESDAY, 11, 30)))
        assertFalse(TradingSession.isAutoRefreshTime(at(DayOfWeek.TUESDAY, 12, 59)))
        assertFalse(TradingSession.isAutoRefreshTime(at(DayOfWeek.TUESDAY, 15, 10)))
    }

    @Test
    fun `blocks auto refresh on weekends`() {
        assertFalse(TradingSession.isAutoRefreshTime(at(DayOfWeek.SATURDAY, 10, 0)))
        assertFalse(TradingSession.isAutoRefreshTime(at(DayOfWeek.SUNDAY, 14, 0)))
    }

    private fun at(dayOfWeek: DayOfWeek, hour: Int, minute: Int): LocalDateTime {
        val monday = LocalDateTime.of(2026, 5, 25, hour, minute)
        return monday.plusDays((dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())
    }
}
