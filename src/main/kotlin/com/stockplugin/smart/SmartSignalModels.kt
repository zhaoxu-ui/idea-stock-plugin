package com.stockplugin.smart

import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.KLinePoint
import com.stockplugin.data.NewsItem
import com.stockplugin.data.StockQuote
import com.stockplugin.data.TechnicalSignalReport
import com.stockplugin.data.TradeDetail
import java.time.Instant

enum class SmartRadarEventType {
    PRICE_SURGE,
    PRICE_DROP,
    VOLUME_SPIKE,
    BREAKOUT,
    TECHNICAL_SIGNAL,
    AUCTION_SIGNAL,
    NEWS_SIGNAL
}

enum class SmartSignalSeverity(val priority: Int) {
    HIGH(3),
    MEDIUM(2),
    LOW(1)
}

data class SmartSignalSnapshot(
    val symbol: String,
    val name: String,
    val quote: StockQuote? = null,
    val intraday: List<IntradayPoint> = emptyList(),
    val dayK: List<KLinePoint> = emptyList(),
    val auctionDetails: List<TradeDetail> = emptyList(),
    val tradeDetails: List<TradeDetail> = emptyList(),
    val news: List<NewsItem> = emptyList(),
    val technicalReport: TechnicalSignalReport? = null,
    val missingData: List<String> = emptyList()
)

data class SmartRadarEvent(
    val symbol: String,
    val name: String,
    val type: SmartRadarEventType,
    val severity: SmartSignalSeverity,
    val title: String,
    val description: String,
    val evidence: List<String>,
    val createdAt: Instant
)

data class SmartScorecard(
    val symbol: String,
    val name: String,
    val trendScore: Int,
    val volumeScore: Int,
    val newsScore: Int,
    val riskScore: Int,
    val attentionScore: Int,
    val explanations: List<String>,
    val riskNotes: List<String>,
    val missingData: List<String>,
    val eventCount: Int
)

data class SmartAnalysisResult(
    val events: List<SmartRadarEvent>,
    val scorecards: List<SmartScorecard>
)

data class SmartDailyReview(
    val strongestSymbols: List<String>,
    val riskSymbols: List<String>,
    val volumeSpikeSymbols: List<String>,
    val newsSignalSymbols: List<String>,
    val highEventCount: Int,
    val mediumEventCount: Int,
    val summaryLines: List<String>
)
