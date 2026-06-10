package com.stockplugin.smart

object SmartReviewBuilder {
    fun build(result: SmartAnalysisResult): SmartDailyReview {
        if (result.scorecards.isEmpty()) {
            return SmartDailyReview(
                strongestSymbols = emptyList(),
                riskSymbols = emptyList(),
                volumeSpikeSymbols = emptyList(),
                newsSignalSymbols = emptyList(),
                highEventCount = 0,
                mediumEventCount = 0,
                summaryLines = listOf("添加自选股后查看智能盯盘")
            )
        }

        val strongest = result.scorecards
            .filter { it.attentionScore >= 70 }
            .sortedByDescending { it.attentionScore }
            .take(3)
            .map { it.symbol }
        val risk = result.scorecards
            .filter { it.riskScore >= 70 }
            .sortedByDescending { it.riskScore }
            .take(3)
            .map { it.symbol }
        val volume = result.scorecards
            .filter { it.volumeScore >= 70 }
            .sortedByDescending { it.attentionScore }
            .take(3)
            .map { it.symbol }
        val news = result.scorecards
            .filter { it.newsScore >= 60 }
            .sortedByDescending { it.attentionScore }
            .take(3)
            .map { it.symbol }
        val highEvents = result.events.count { it.severity == SmartSignalSeverity.HIGH }
        val mediumEvents = result.events.count { it.severity == SmartSignalSeverity.MEDIUM }

        val lines = buildList {
            if (strongest.isNotEmpty()) add("重点关注：${strongest.joinToString("、")}")
            if (risk.isNotEmpty()) add("风险抬头：${risk.joinToString("、")}")
            if (volume.isNotEmpty()) add("放量活跃：${volume.joinToString("、")}")
            if (news.isNotEmpty()) add("资讯驱动：${news.joinToString("、")}")
            add("雷达事件：高优先级 $highEvents 个，中优先级 $mediumEvents 个")
        }

        return SmartDailyReview(
            strongestSymbols = strongest,
            riskSymbols = risk,
            volumeSpikeSymbols = volume,
            newsSignalSymbols = news,
            highEventCount = highEvents,
            mediumEventCount = mediumEvents,
            summaryLines = lines
        )
    }
}
