package com.stockplugin.chart

import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.IntradaySignalMarker
import com.stockplugin.data.IntradaySignalReport
import com.stockplugin.data.TradeDetail
import kotlin.math.abs

object IntradaySignalAnalyzer {
    fun analyze(intraday: List<IntradayPoint>, trades: List<TradeDetail>): IntradaySignalReport {
        if (intraday.size < 20) {
            return IntradaySignalReport("数据不足", "弱", listOf("分时数据少于20个点"), emptyList())
        }

        val last = intraday.last()
        val previous = intraday[intraday.lastIndex - 1]
        val dayLow = intraday.minOf { it.price }
        val dayHigh = intraday.maxOf { it.price }
        val range = (dayHigh - dayLow).takeIf { it > 0.0 } ?: 0.01
        val position = (last.price - dayLow) / range
        val macd = MacdCalculator.calculateIntraday(intraday)

        val buyVolume = trades.filter { it.side == "买盘" }.sumOf { it.volume }
        val sellVolume = trades.filter { it.side == "卖盘" }.sumOf { it.volume }
        val outerStrong = buyVolume > sellVolume * 1.2 && buyVolume > 0
        val innerStrong = sellVolume > buyVolume * 1.2 && sellVolume > 0
        val avgRecentVolume = intraday.takeLast(6).dropLast(1).map { it.volume }.average()
        val volumeExpanded = avgRecentVolume > 0 && last.volume > avgRecentVolume * 1.4
        val greenShrinking = isMacdShrinkingTowardZero(macd, negative = true)
        val redShrinking = isMacdShrinkingTowardZero(macd, negative = false)
        val difNearDea = macd.lastOrNull()?.let { abs(it.dif - it.dea) <= maxOf(abs(it.dif), abs(it.dea), 0.01) * 0.25 } ?: false

        val lowReasons = mutableListOf<String>()
        var lowScore = 0
        if (position <= 0.28) {
            lowScore += 2
            lowReasons.add("价格接近日内低位")
        }
        if (greenShrinking) {
            lowScore += 1
            lowReasons.add("MACD绿柱连续缩短")
        }
        if (difNearDea && macd.last().dif <= macd.last().dea) {
            lowScore += 1
            lowReasons.add("DIF接近上穿DEA")
        }
        if (outerStrong) {
            lowScore += 2
            lowReasons.add("外盘强于内盘")
        }
        if (volumeExpanded && last.price >= previous.price) {
            lowScore += 1
            lowReasons.add("当前分钟放量企稳")
        }

        val highReasons = mutableListOf<String>()
        var highScore = 0
        if (position >= 0.72) {
            highScore += 2
            highReasons.add("价格接近日内高位")
        }
        if (redShrinking) {
            highScore += 1
            highReasons.add("MACD红柱连续缩短")
        }
        if (difNearDea && macd.last().dif >= macd.last().dea) {
            highScore += 1
            highReasons.add("DIF接近下穿DEA")
        }
        if (innerStrong) {
            highScore += 2
            highReasons.add("内盘强于外盘")
        }
        if (volumeExpanded && last.price <= previous.price) {
            highScore += 1
            highReasons.add("高位放量滞涨")
        }

        return when {
            highScore >= 4 && highScore >= lowScore -> report("观察止盈", highScore, highReasons, last, "high")
            lowScore >= 4 -> report("关注低吸", lowScore, lowReasons, last, "low")
            innerStrong && volumeExpanded && last.price < previous.price -> report(
                "风险升高",
                3,
                listOf("内盘强于外盘", "当前分钟放量下跌"),
                last,
                "risk"
            )
            else -> IntradaySignalReport("观望", "弱", listOf("分时综合信号未确认"), emptyList())
        }
    }

    private fun report(
        label: String,
        score: Int,
        reasons: List<String>,
        point: IntradayPoint,
        type: String
    ): IntradaySignalReport {
        return IntradaySignalReport(
            label = label,
            confidence = when {
                score >= 6 -> "强"
                score >= 4 -> "中"
                else -> "弱"
            },
            reasons = reasons,
            markers = listOf(IntradaySignalMarker(point.time, point.price, label, type))
        )
    }

    private fun isMacdShrinkingTowardZero(macd: List<com.stockplugin.data.MacdPoint>, negative: Boolean): Boolean {
        val recent = macd.takeLast(4).map { it.macd }
        if (recent.size < 4) return false
        return if (negative) {
            recent.all { it < 0 } && recent.zipWithNext().all { (a, b) -> b > a }
        } else {
            recent.all { it > 0 } && recent.zipWithNext().all { (a, b) -> b < a }
        }
    }
}
