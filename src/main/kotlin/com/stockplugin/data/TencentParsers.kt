package com.stockplugin.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object TencentParsers {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseKLine(body: String, marketSymbol: String, scale: String, limit: Int): List<KLinePoint> {
        val key = "qfq$scale"
        val root = parseJsonObject(body)
        val rows = root["data"]
            ?.jsonObject
            ?.get(marketSymbol)
            ?.jsonObject
            ?.get(key)
            ?.jsonArray
            ?: return emptyList()

        return rows.mapNotNull { elem ->
            val values = elem.jsonArray.take(6).map { it.jsonPrimitive.content }
            if (values.size < 6) return@mapNotNull null
            KLinePoint(
                time = values[0],
                open = values[1].toDoubleOrNull() ?: return@mapNotNull null,
                close = values[2].toDoubleOrNull() ?: return@mapNotNull null,
                high = values[3].toDoubleOrNull() ?: return@mapNotNull null,
                low = values[4].toDoubleOrNull() ?: return@mapNotNull null,
                volume = values[5].toDoubleOrNull()?.toLong() ?: return@mapNotNull null
            )
        }.takeLast(limit)
    }

    fun parseIntraday(body: String, marketSymbol: String): List<IntradayPoint> {
        val root = parseJsonObject(body)
        val rows = root["data"]
            ?.jsonObject
            ?.get(marketSymbol)
            ?.jsonObject
            ?.get("data")
            ?.jsonObject
            ?.get("data")
            ?.jsonArray
            ?: return emptyList()

        return parseIntradayRows(rows.map { it.jsonPrimitive.content })
    }

    fun parseIntradayRows(rows: List<String>): List<IntradayPoint> {
        var previousCumulativeVolume = 0L
        return rows.mapNotNull { row ->
            val parts = row.trim().split(Regex("\\s+"))
            if (parts.size < 3) return@mapNotNull null
            val price = parts[1].toDoubleOrNull() ?: return@mapNotNull null
            val cumulativeVolume = parts[2].toDoubleOrNull()?.toLong() ?: return@mapNotNull null
            val minuteVolume = (cumulativeVolume - previousCumulativeVolume).coerceAtLeast(0L)
            previousCumulativeVolume = cumulativeVolume
            IntradayPoint(
                time = formatMinute(parts[0]),
                price = price,
                volume = minuteVolume
            )
        }
    }

    private fun parseJsonObject(body: String) = json.parseToJsonElement(body).jsonObject

    private fun formatMinute(raw: String): String {
        return if (raw.length == 4) "${raw.substring(0, 2)}:${raw.substring(2, 4)}" else raw
    }
}
