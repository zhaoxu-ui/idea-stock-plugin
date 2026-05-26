package com.stockplugin.chart

import com.stockplugin.data.KLinePoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TechnicalSignalAnalyzerTest {

    @Test
    fun `reports bullish signals for rising kline with stronger volume`() {
        val points = (1..40).map { i ->
            KLinePoint(
                time = "2026-05-${i.toString().padStart(2, '0')}",
                open = i.toDouble(),
                close = i.toDouble() + 0.4,
                low = i.toDouble() - 0.2,
                high = i.toDouble() + 0.8,
                volume = if (i == 40) 3000L else 1000L
            )
        }

        val report = TechnicalSignalAnalyzer.analyze(points)

        assertEquals("偏多", report.label)
        assertTrue(report.score > 0)
        assertTrue(report.reasons.isNotEmpty())
    }
}
