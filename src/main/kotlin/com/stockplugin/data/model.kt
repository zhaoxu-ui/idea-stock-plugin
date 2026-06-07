package com.stockplugin.data

import kotlinx.serialization.Serializable

@Serializable
data class StockQuote(
    val symbol: String,
    val name: String,
    val price: Double,
    val change: Double,
    val changePercent: Double,
    val open: Double,
    val high: Double,
    val low: Double,
    val previousClose: Double,
    val volume: Long,
    val amount: Double,
    val updatedAt: String
)

@Serializable
data class KLinePoint(
    val time: String,
    val open: Double,
    val close: Double,
    val low: Double,
    val high: Double,
    val volume: Long
)

@Serializable
data class IntradayPoint(
    val time: String,
    val price: Double,
    val volume: Long
)

@Serializable
data class MacdPoint(
    val time: String,
    val dif: Double,
    val dea: Double,
    val macd: Double
)

@Serializable
data class TradeDetail(
    val time: String,
    val price: Double,
    val volume: Long,
    val amount: Double,
    val side: String
)

@Serializable
data class TechnicalSignalReport(
    val label: String,
    val score: Int,
    val maxScore: Int,
    val reasons: List<String>
)

@Serializable
data class IntradaySignalMarker(
    val time: String,
    val price: Double,
    val label: String,
    val type: String
)

@Serializable
data class IntradaySignalReport(
    val label: String,
    val confidence: String,
    val reasons: List<String>,
    val markers: List<IntradaySignalMarker>
)

@Serializable
data class StockSearchResult(
    val symbol: String,
    val name: String,
    val market: String,
    val quoteId: String? = null
)

@Serializable
data class NewsItem(
    val title: String,
    val summary: String,
    val url: String,
    val source: String,
    val time: String
)

enum class KLinePeriod {
    DAY, WEEK, MONTH
}
