package com.stockplugin.chart

import com.stockplugin.data.KLinePoint
import com.stockplugin.data.MacdPoint
import com.stockplugin.data.IntradayPoint
import kotlin.math.round

object MacdCalculator {
    fun calculate(points: List<KLinePoint>): List<MacdPoint> {
        return calculateCloses(points.map { it.time to it.close })
    }

    fun calculateIntraday(points: List<IntradayPoint>): List<MacdPoint> {
        return calculateCloses(points.map { it.time to it.price })
    }

    private fun calculateCloses(closes: List<Pair<String, Double>>): List<MacdPoint> {
        var ema12 = 0.0
        var ema26 = 0.0
        var dea = 0.0

        return closes.mapIndexed { index, (time, close) ->
            if (index == 0) {
                ema12 = close
                ema26 = close
            } else {
                ema12 = ema(close, ema12, 12)
                ema26 = ema(close, ema26, 26)
            }
            val dif = ema12 - ema26
            dea = if (index == 0) dif else ema(dif, dea, 9)
            val macd = (dif - dea) * 2

            MacdPoint(
                time = time,
                dif = round4(dif),
                dea = round4(dea),
                macd = round4(macd)
            )
        }
    }

    private fun ema(value: Double, previous: Double, period: Int): Double {
        return previous * (period - 1) / (period + 1) + value * 2 / (period + 1)
    }

    private fun round4(value: Double): Double = round(value * 10000.0) / 10000.0
}
