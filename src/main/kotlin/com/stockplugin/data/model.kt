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
data class StockSearchResult(
    val symbol: String,
    val name: String,
    val market: String
)

enum class KLinePeriod {
    DAY, WEEK, MONTH
}
