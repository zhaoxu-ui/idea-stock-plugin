package com.stockplugin.chart

import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.TradeDetail
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IntradaySignalAnalyzerTest {

    @Test
    fun `reports low absorption signal when near low with shrinking green macd and stronger outer volume`() {
        val intraday = (0 until 40).map { i ->
            val price = when {
                i < 24 -> 10.0 - i * 0.03
                else -> 9.28 + (i - 24) * 0.01
            }
            IntradayPoint(
                time = "10:${i.toString().padStart(2, '0')}",
                price = price,
                volume = if (i == 39) 5000L else 1000L
            )
        }
        val trades = listOf(
            trade("14:59:01", "买盘", 180),
            trade("14:59:04", "买盘", 160),
            trade("14:59:07", "卖盘", 40)
        )

        val report = IntradaySignalAnalyzer.analyze(intraday, trades)

        assertEquals("关注低吸", report.label)
        assertTrue(report.reasons.any { it.contains("外盘") })
        assertTrue(report.markers.any { it.type == "low" })
    }

    @Test
    fun `reports high risk signal when near high with stronger inner volume`() {
        val intraday = (0 until 40).map { i ->
            val price = when {
                i < 30 -> 10.0 + i * 0.03
                else -> 10.9 - (i - 30) * 0.01
            }
            IntradayPoint(
                time = "10:${i.toString().padStart(2, '0')}",
                price = price,
                volume = if (i == 39) 5000L else 1000L
            )
        }
        val trades = listOf(
            trade("14:59:01", "卖盘", 180),
            trade("14:59:04", "卖盘", 160),
            trade("14:59:07", "买盘", 40)
        )

        val report = IntradaySignalAnalyzer.analyze(intraday, trades)

        assertEquals("观察止盈", report.label)
        assertTrue(report.reasons.any { it.contains("内盘") })
        assertTrue(report.markers.any { it.type == "high" })
    }

    private fun trade(time: String, side: String, volume: Long): TradeDetail {
        return TradeDetail(
            time = time,
            price = 10.0,
            volume = volume,
            amount = volume * 1000.0,
            side = side
        )
    }
}
