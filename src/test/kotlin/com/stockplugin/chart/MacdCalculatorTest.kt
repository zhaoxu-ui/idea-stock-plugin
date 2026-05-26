package com.stockplugin.chart

import com.stockplugin.data.KLinePoint
import com.stockplugin.data.IntradayPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MacdCalculatorTest {

    @Test
    fun `calculates macd points for kline closes`() {
        val points = (1..35).map { i ->
            KLinePoint(
                time = "2026-05-${i.toString().padStart(2, '0')}",
                open = i.toDouble(),
                close = i.toDouble(),
                low = i.toDouble(),
                high = i.toDouble(),
                volume = 1000L
            )
        }

        val macd = MacdCalculator.calculate(points)

        assertEquals(points.size, macd.size)
        assertEquals(points.last().time, macd.last().time)
        assertTrue(macd.last().dif > 0.0)
        assertTrue(macd.last().dea > 0.0)
    }

    @Test
    fun `calculates macd points for intraday prices`() {
        val points = (1..35).map { i ->
            IntradayPoint(
                time = "10:${i.toString().padStart(2, '0')}",
                price = i.toDouble(),
                volume = 1000L
            )
        }

        val macd = MacdCalculator.calculateIntraday(points)

        assertEquals(points.size, macd.size)
        assertEquals(points.last().time, macd.last().time)
        assertTrue(macd.last().dif > 0.0)
    }
}
