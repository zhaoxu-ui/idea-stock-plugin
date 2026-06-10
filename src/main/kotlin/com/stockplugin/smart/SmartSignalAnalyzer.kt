package com.stockplugin.smart

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object SmartSignalAnalyzer {
    private val newsKeywords = listOf("公告", "业绩", "减持", "增持", "并购", "涨停", "跌停", "利好", "利空")
    private val negativeNewsKeywords = listOf("减持", "跌停", "利空")

    fun analyze(
        snapshots: List<SmartSignalSnapshot>,
        now: Instant = Instant.now()
    ): SmartAnalysisResult {
        val events = mutableListOf<SmartRadarEvent>()
        val scorecards = snapshots.map { snapshot ->
            val snapshotEvents = analyzeEvents(snapshot, now)
            events.addAll(snapshotEvents)
            buildScorecard(snapshot, snapshotEvents, now)
        }
        return SmartAnalysisResult(
            events = events.sortedWith(
                compareByDescending<SmartRadarEvent> { it.severity.priority }
                    .thenBy { it.symbol }
                    .thenBy { it.type.name }
            ),
            scorecards = scorecards.sortedByDescending { it.attentionScore }
        )
    }

    private fun analyzeEvents(snapshot: SmartSignalSnapshot, now: Instant): List<SmartRadarEvent> {
        val events = mutableListOf<SmartRadarEvent>()
        val quote = snapshot.quote
        if (quote != null) {
            if (quote.changePercent >= 3.0) {
                events.add(
                    event(
                        snapshot,
                        SmartRadarEventType.PRICE_SURGE,
                        SmartSignalSeverity.HIGH,
                        "涨幅异动",
                        "${snapshot.name} 当前涨幅达到 ${formatSignedPercent(quote.changePercent)}",
                        listOf("涨跌幅 ${formatSignedPercent(quote.changePercent)}", "现价 ${formatPrice(quote.price)}"),
                        now
                    )
                )
            }
            if (quote.changePercent <= -3.0) {
                events.add(
                    event(
                        snapshot,
                        SmartRadarEventType.PRICE_DROP,
                        SmartSignalSeverity.HIGH,
                        "跌幅异动",
                        "${snapshot.name} 当前跌幅达到 ${formatSignedPercent(quote.changePercent)}",
                        listOf("涨跌幅 ${formatSignedPercent(quote.changePercent)}", "现价 ${formatPrice(quote.price)}"),
                        now
                    )
                )
            }

            val breakoutEvidence = breakoutEvidence(snapshot, quote.price, quote.open, quote.previousClose)
            if (breakoutEvidence.isNotEmpty()) {
                events.add(
                    event(
                        snapshot,
                        SmartRadarEventType.BREAKOUT,
                        if (quote.changePercent >= 3.0) SmartSignalSeverity.HIGH else SmartSignalSeverity.MEDIUM,
                        "价格突破",
                        "${snapshot.name} 突破 ${breakoutEvidence.joinToString("、")}",
                        breakoutEvidence,
                        now
                    )
                )
            }
        }

        volumeSpikeRatio(snapshot.intraday)?.let { ratio ->
            events.add(
                event(
                    snapshot,
                    SmartRadarEventType.VOLUME_SPIKE,
                    if (ratio >= 3.0) SmartSignalSeverity.HIGH else SmartSignalSeverity.MEDIUM,
                    "分时放量",
                    "${snapshot.name} 最新分时成交量约为前序均量 ${formatRatio(ratio)} 倍",
                    listOf("分时量比 ${formatRatio(ratio)}"),
                    now
                )
            )
        }

        technicalEvent(snapshot, now)?.let(events::add)
        auctionEvent(snapshot, now)?.let(events::add)
        newsEvent(snapshot, now)?.let(events::add)

        return events
    }

    private fun buildScorecard(
        snapshot: SmartSignalSnapshot,
        events: List<SmartRadarEvent>,
        now: Instant
    ): SmartScorecard {
        val quote = snapshot.quote
        val technical = snapshot.technicalReport
        val trendScore = clampScore(
            50 +
                (quote?.changePercent ?: 0.0) * 5.0 +
                ((technical?.score ?: 0).toDouble() / maxOf(technical?.maxScore ?: 5, 1)) * 25.0
        )
        val volumeRatio = volumeSpikeRatio(snapshot.intraday)
        val volumeScore = clampScore(
            35 +
                (if ((quote?.volume ?: 0L) > 0) 15 else 0) +
                ((volumeRatio ?: 1.0) - 1.0) * 8.0 +
                (if (snapshot.tradeDetails.isNotEmpty() || snapshot.auctionDetails.isNotEmpty()) 8 else 0)
        )
        val keywordHits = newsKeywordHits(snapshot, now)
        val negativeHits = keywordHits.filter { it in negativeNewsKeywords }
        val newsScore = clampScore(
            10.0 +
                snapshot.news.size.coerceAtMost(5) * 8 +
                keywordHits.size * 15
        )
        val riskScore = clampScore(
            abs(minOf(quote?.changePercent ?: 0.0, 0.0)) * 14.0 +
                abs(quote?.changePercent ?: 0.0).takeIf { it >= 5.0 }?.times(6.0).orZero() +
                negativeHits.size * 24.0
        )
        val highEventBoost = events.count { it.severity == SmartSignalSeverity.HIGH } * 6
        val attentionScore = clampScore(
            trendScore * 0.32 +
                volumeScore * 0.24 +
                newsScore * 0.20 +
                riskScore * 0.12 +
                highEventBoost
        )

        val explanations = buildList {
            quote?.let { add("涨跌幅 ${formatSignedPercent(it.changePercent)}") }
            volumeRatio?.let { add("分时放量 ${formatRatio(it)} 倍") }
            if (keywordHits.isNotEmpty()) add("资讯关键词 ${keywordHits.distinct().joinToString("、")}")
            technical?.takeIf { it.label != "数据不足" }?.let { add("技术信号 ${it.label}") }
            if (isEmpty()) add("暂无明显异动")
        }
        val riskNotes = buildList {
            if ((quote?.changePercent ?: 0.0) <= -3.0) add("价格快速下行")
            negativeHits.distinct().forEach { add("资讯出现 $it") }
            if ((quote?.changePercent ?: 0.0).let { abs(it) >= 5.0 }) add("波动幅度较大")
        }

        return SmartScorecard(
            symbol = snapshot.symbol,
            name = snapshot.name,
            trendScore = trendScore,
            volumeScore = volumeScore,
            newsScore = newsScore,
            riskScore = riskScore,
            attentionScore = attentionScore,
            explanations = explanations,
            riskNotes = riskNotes,
            missingData = snapshot.missingData,
            eventCount = events.size
        )
    }

    private fun technicalEvent(snapshot: SmartSignalSnapshot, now: Instant): SmartRadarEvent? {
        val report = snapshot.technicalReport ?: return null
        if (report.label == "数据不足" || abs(report.score) < 2) return null
        val severity = if (abs(report.score) >= 4) SmartSignalSeverity.HIGH else SmartSignalSeverity.MEDIUM
        return event(
            snapshot,
            SmartRadarEventType.TECHNICAL_SIGNAL,
            severity,
            "技术信号",
            "${snapshot.name} 技术信号为 ${report.label}",
            report.reasons.take(3),
            now
        )
    }

    private fun auctionEvent(snapshot: SmartSignalSnapshot, now: Instant): SmartRadarEvent? {
        if (snapshot.auctionDetails.isEmpty()) return null
        val buyVolume = snapshot.auctionDetails.filter { it.side.contains("买") }.sumOf { it.volume }
        val sellVolume = snapshot.auctionDetails.filter { it.side.contains("卖") }.sumOf { it.volume }
        if (buyVolume <= 0L && sellVolume <= 0L) return null
        val larger = maxOf(buyVolume, sellVolume).toDouble()
        val smaller = maxOf(minOf(buyVolume, sellVolume), 1L).toDouble()
        val ratio = larger / smaller
        if (ratio < 1.8) return null
        val side = if (buyVolume >= sellVolume) "买盘" else "卖盘"
        return event(
            snapshot,
            SmartRadarEventType.AUCTION_SIGNAL,
            SmartSignalSeverity.MEDIUM,
            "竞价异动",
            "${snapshot.name} 集合竞价${side}明显占优",
            listOf("买盘 $buyVolume", "卖盘 $sellVolume", "比例 ${formatRatio(ratio)}"),
            now
        )
    }

    private fun newsEvent(snapshot: SmartSignalSnapshot, now: Instant): SmartRadarEvent? {
        val hits = newsKeywordHits(snapshot, now).distinct()
        if (hits.isEmpty()) return null
        val high = hits.any { it in listOf("减持", "涨停", "跌停", "利好", "利空", "并购") }
        return event(
            snapshot,
            SmartRadarEventType.NEWS_SIGNAL,
            if (high) SmartSignalSeverity.HIGH else SmartSignalSeverity.MEDIUM,
            "资讯信号",
            "${snapshot.name} 资讯命中关键词：${hits.joinToString("、")}",
            hits.map { "命中关键词 $it" },
            now
        )
    }

    private fun breakoutEvidence(
        snapshot: SmartSignalSnapshot,
        price: Double,
        open: Double,
        previousClose: Double
    ): List<String> {
        val evidence = mutableListOf<String>()
        if (isMeaningfulBreakout(price, open)) evidence.add("开盘价 ${formatPrice(open)}")
        if (isMeaningfulBreakout(price, previousClose)) evidence.add("昨收 ${formatPrice(previousClose)}")
        snapshot.dayK.dropLast(1).takeLast(20).maxOfOrNull { it.high }?.let { recentHigh ->
            if (isMeaningfulBreakout(price, recentHigh)) evidence.add("近K高点 ${formatPrice(recentHigh)}")
        }
        return if (evidence.size >= 2) evidence else emptyList()
    }

    private fun isMeaningfulBreakout(price: Double, reference: Double): Boolean {
        if (reference <= 0.0 || price <= reference) return false
        return (price - reference) / reference >= BREAKOUT_MIN_DISTANCE
    }

    private fun volumeSpikeRatio(intraday: List<com.stockplugin.data.IntradayPoint>): Double? {
        if (intraday.size < 6) return null
        val previousAverage = intraday.takeLast(6).dropLast(1).map { it.volume }.average()
        if (previousAverage <= 0.0) return null
        val ratio = intraday.last().volume / previousAverage
        return ratio.takeIf { it >= 1.8 }
    }

    private fun newsKeywordHits(snapshot: SmartSignalSnapshot, now: Instant): List<String> {
        return snapshot.news.filter { item -> isFreshNews(item.time, now) }.flatMap { item ->
            val text = "${item.title} ${item.summary}"
            newsKeywords.filter { keyword -> text.contains(keyword) }
        }
    }

    private fun isFreshNews(time: String, now: Instant): Boolean {
        val publishedAt = parseNewsTime(time) ?: return false
        val ageDays = ChronoUnit.DAYS.between(publishedAt, now)
        return ageDays in 0..NEWS_FRESHNESS_DAYS
    }

    private fun parseNewsTime(time: String): Instant? {
        val normalized = time.trim()
        if (normalized.isBlank()) return null
        return runCatching {
            LocalDateTime.parse(normalized, NEWS_TIME_FORMATTER)
                .atZone(MARKET_ZONE)
                .toInstant()
        }.getOrNull() ?: runCatching {
            LocalDate.parse(normalized, DateTimeFormatter.ISO_LOCAL_DATE)
                .atStartOfDay(MARKET_ZONE)
                .toInstant()
        }.getOrNull()
    }

    private fun event(
        snapshot: SmartSignalSnapshot,
        type: SmartRadarEventType,
        severity: SmartSignalSeverity,
        title: String,
        description: String,
        evidence: List<String>,
        now: Instant
    ): SmartRadarEvent {
        return SmartRadarEvent(
            symbol = snapshot.symbol,
            name = snapshot.name,
            type = type,
            severity = severity,
            title = title,
            description = description,
            evidence = evidence,
            createdAt = now
        )
    }

    private fun clampScore(value: Double): Int = value.roundToInt().coerceIn(0, 100)

    private fun formatSignedPercent(value: Double): String = String.format(Locale.US, "%+.2f%%", value)

    private fun formatPrice(value: Double): String = String.format(Locale.US, "%.2f", value)

    private fun formatRatio(value: Double): String = String.format(Locale.US, "%.2f", value)

    private fun Double?.orZero(): Double = this ?: 0.0

    private const val BREAKOUT_MIN_DISTANCE = 0.005
    private const val NEWS_FRESHNESS_DAYS = 7L
    private val MARKET_ZONE = ZoneId.of("Asia/Shanghai")
    private val NEWS_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
}
