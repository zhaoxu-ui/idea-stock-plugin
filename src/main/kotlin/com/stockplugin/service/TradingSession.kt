package com.stockplugin.service

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

object TradingSession {
    private val chinaZone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val morningStart: LocalTime = LocalTime.of(9, 14)
    private val morningEnd: LocalTime = LocalTime.of(11, 30)
    private val afternoonStart: LocalTime = LocalTime.of(13, 0)
    private val afternoonEnd: LocalTime = LocalTime.of(15, 10)

    fun isAutoRefreshTime(now: LocalDateTime = LocalDateTime.now(chinaZone)): Boolean {
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) {
            return false
        }
        val time = now.toLocalTime()
        return time.inRange(morningStart, morningEnd) || time.inRange(afternoonStart, afternoonEnd)
    }

    private fun LocalTime.inRange(startInclusive: LocalTime, endExclusive: LocalTime): Boolean {
        return !isBefore(startInclusive) && isBefore(endExclusive)
    }
}
