package com.stockplugin.chart

import com.stockplugin.data.KLinePoint
import com.stockplugin.data.TechnicalSignalReport

object TechnicalSignalAnalyzer {
    fun analyze(dayK: List<KLinePoint>): TechnicalSignalReport {
        if (dayK.size < 26) {
            return TechnicalSignalReport("数据不足", 0, 5, listOf("日K数据少于26根，暂不生成技术信号"))
        }

        val reasons = mutableListOf<String>()
        var score = 0
        val closes = dayK.map { it.close }
        val last = dayK.last()
        val previous = dayK[dayK.lastIndex - 1]
        val macd = MacdCalculator.calculate(dayK)
        val lastMacd = macd.last()
        val previousMacd = macd[macd.lastIndex - 1]

        if (previousMacd.dif <= previousMacd.dea && lastMacd.dif > lastMacd.dea) {
            score += 2
            reasons.add("MACD金叉，动能转强")
        } else if (previousMacd.dif >= previousMacd.dea && lastMacd.dif < lastMacd.dea) {
            score -= 2
            reasons.add("MACD死叉，动能转弱")
        } else if (lastMacd.dif > lastMacd.dea && lastMacd.macd > 0) {
            score += 1
            reasons.add("MACD位于多头区域")
        } else if (lastMacd.dif < lastMacd.dea && lastMacd.macd < 0) {
            score -= 1
            reasons.add("MACD位于空头区域")
        }

        val ma5 = averageLast(closes, 5)
        val ma10 = averageLast(closes, 10)
        val ma20 = averageLast(closes, 20)
        if (ma5 != null && ma10 != null && ma20 != null) {
            when {
                ma5 > ma10 && ma10 > ma20 && last.close > ma20 -> {
                    score += 2
                    reasons.add("MA5/MA10/MA20多头排列")
                }
                ma5 < ma10 && ma10 < ma20 && last.close < ma20 -> {
                    score -= 2
                    reasons.add("MA5/MA10/MA20空头排列")
                }
                last.close > ma20 -> {
                    score += 1
                    reasons.add("收盘价站上MA20")
                }
                last.close < ma20 -> {
                    score -= 1
                    reasons.add("收盘价跌破MA20")
                }
            }
        }

        val avgVolume5 = dayK.takeLast(6).dropLast(1).map { it.volume }.average()
        if (avgVolume5 > 0 && last.volume > avgVolume5 * 1.3) {
            if (last.close > previous.close) {
                score += 1
                reasons.add("放量上涨")
            } else if (last.close < previous.close) {
                score -= 1
                reasons.add("放量下跌")
            }
        }

        val recent = dayK.dropLast(1).takeLast(20)
        val recentHigh = recent.maxOfOrNull { it.high }
        val recentLow = recent.minOfOrNull { it.low }
        if (recentHigh != null && last.close > recentHigh) {
            score += 1
            reasons.add("收盘价突破近20日高点")
        }
        if (recentLow != null && last.close < recentLow) {
            score -= 1
            reasons.add("收盘价跌破近20日低点")
        }

        val clipped = score.coerceIn(-5, 5)
        val label = when {
            clipped >= 2 -> "偏多"
            clipped <= -2 -> "偏空"
            else -> "观望"
        }
        return TechnicalSignalReport(label, clipped, 5, reasons.ifEmpty { listOf("暂无明确技术信号") })
    }

    private fun averageLast(values: List<Double>, count: Int): Double? {
        if (values.size < count) return null
        return values.takeLast(count).average()
    }
}
