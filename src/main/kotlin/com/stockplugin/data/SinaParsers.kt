package com.stockplugin.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object SinaParsers {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseQuote(symbol: String, body: String, updatedAt: String): StockQuote? {
        val normalized = StockSymbolResolver.normalize(symbol)
        val payload = body.substringAfter('"', missingDelimiterValue = "")
            .substringBeforeLast('"', missingDelimiterValue = "")
        if (payload.isBlank()) return null

        val parts = payload.split(",")
        if (parts.size < 32) return null

        val name = parts[0].ifBlank { normalized }
        val open = parts[1].toDoubleOrNull() ?: 0.0
        val previousClose = parts[2].toDoubleOrNull() ?: 0.0
        val price = parts[3].toDoubleOrNull()?.takeIf { it > 0.0 } ?: previousClose
        val high = parts[4].toDoubleOrNull() ?: price
        val low = parts[5].toDoubleOrNull() ?: price
        val volume = parts[8].toLongOrNull() ?: 0L
        val amount = parts[9].toDoubleOrNull() ?: 0.0
        val change = price - previousClose
        val changePercent = if (previousClose > 0.0) change / previousClose * 100 else 0.0

        if (previousClose <= 0.0 && price <= 0.0) return null

        return StockQuote(
            symbol = normalized,
            name = name,
            price = price,
            change = change,
            changePercent = changePercent,
            open = if (open > 0.0) open else price,
            high = high,
            low = low,
            previousClose = previousClose,
            volume = volume,
            amount = amount,
            updatedAt = updatedAt
        )
    }

    fun parseIntraday(body: String): List<IntradayPoint> {
        val start = body.indexOf('[')
        val end = body.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()

        return runCatching {
            json.parseToJsonElement(body.substring(start, end + 1)).jsonArray.mapNotNull { elem ->
                val obj = elem.jsonObject
                val time = obj["m"]?.jsonPrimitive?.content?.take(5) ?: return@mapNotNull null
                if (!EastMoneyParsers.isContinuousIntradayTime(time)) return@mapNotNull null
                IntradayPoint(
                    time = time,
                    price = obj["p"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null,
                    volume = obj["v"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
                )
            }
        }.getOrDefault(emptyList())
    }
}
