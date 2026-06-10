package com.stockplugin.smart

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class SmartAlertNotifierTest {

    @Test
    fun `notifies only high severity events and dedupes within window`() {
        var now = Instant.parse("2026-06-09T10:00:00Z")
        val sent = mutableListOf<SmartRadarEvent>()
        val notifier = SmartAlertNotifier(
            sink = SmartNotificationSink { sent.add(it) },
            now = { now },
            dedupeWindow = Duration.ofMinutes(10)
        )

        val high = event("600004", SmartRadarEventType.PRICE_SURGE, SmartSignalSeverity.HIGH)
        notifier.notify(
            listOf(
                high,
                event("000001", SmartRadarEventType.NEWS_SIGNAL, SmartSignalSeverity.MEDIUM)
            )
        )
        notifier.notify(listOf(high))
        now = now.plus(Duration.ofMinutes(11))
        notifier.notify(listOf(high))

        assertEquals(listOf(high, high), sent)
    }

    @Test
    fun `dedupe key allows different high event types for same symbol`() {
        val sent = mutableListOf<SmartRadarEvent>()
        val notifier = SmartAlertNotifier(
            sink = SmartNotificationSink { sent.add(it) },
            now = { Instant.parse("2026-06-09T10:00:00Z") },
            dedupeWindow = Duration.ofMinutes(10)
        )

        val price = event("600004", SmartRadarEventType.PRICE_SURGE, SmartSignalSeverity.HIGH)
        val news = event("600004", SmartRadarEventType.NEWS_SIGNAL, SmartSignalSeverity.HIGH)

        notifier.notify(listOf(price, news))

        assertEquals(listOf(price, news), sent)
    }

    private fun event(
        symbol: String,
        type: SmartRadarEventType,
        severity: SmartSignalSeverity
    ): SmartRadarEvent {
        return SmartRadarEvent(
            symbol = symbol,
            name = symbol,
            type = type,
            severity = severity,
            title = type.name,
            description = type.name,
            evidence = emptyList(),
            createdAt = Instant.parse("2026-06-09T10:00:00Z")
        )
    }
}
