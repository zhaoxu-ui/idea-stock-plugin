package com.stockplugin.smart

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SmartReviewBuilderTest {

    @Test
    fun `returns empty review message when no watchlist data exists`() {
        val review = SmartReviewBuilder.build(SmartAnalysisResult(events = emptyList(), scorecards = emptyList()))

        assertEquals(emptyList(), review.strongestSymbols)
        assertEquals(emptyList(), review.riskSymbols)
        assertEquals(0, review.highEventCount)
        assertEquals(listOf("添加自选股后查看智能盯盘"), review.summaryLines)
    }

    @Test
    fun `summarizes strongest risk volume and news symbols`() {
        val review = SmartReviewBuilder.build(
            SmartAnalysisResult(
                events = listOf(
                    event("600004", SmartRadarEventType.PRICE_SURGE, SmartSignalSeverity.HIGH),
                    event("300750", SmartRadarEventType.NEWS_SIGNAL, SmartSignalSeverity.MEDIUM)
                ),
                scorecards = listOf(
                    scorecard("600004", attentionScore = 86, riskScore = 22, volumeScore = 80, newsScore = 70),
                    scorecard("000001", attentionScore = 42, riskScore = 88, volumeScore = 35, newsScore = 10),
                    scorecard("300750", attentionScore = 75, riskScore = 40, volumeScore = 20, newsScore = 80)
                )
            )
        )

        assertEquals(listOf("600004", "300750"), review.strongestSymbols)
        assertEquals(listOf("000001"), review.riskSymbols)
        assertEquals(listOf("600004"), review.volumeSpikeSymbols)
        assertEquals(listOf("600004", "300750"), review.newsSignalSymbols)
        assertEquals(1, review.highEventCount)
        assertEquals(1, review.mediumEventCount)
        assertTrue(review.summaryLines.joinToString("\n").contains("重点关注"))
        assertTrue(review.summaryLines.joinToString("\n").contains("风险"))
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

    private fun scorecard(
        symbol: String,
        attentionScore: Int,
        riskScore: Int,
        volumeScore: Int,
        newsScore: Int
    ): SmartScorecard {
        return SmartScorecard(
            symbol = symbol,
            name = symbol,
            trendScore = attentionScore,
            volumeScore = volumeScore,
            newsScore = newsScore,
            riskScore = riskScore,
            attentionScore = attentionScore,
            explanations = emptyList(),
            riskNotes = emptyList(),
            missingData = emptyList(),
            eventCount = 0
        )
    }
}
