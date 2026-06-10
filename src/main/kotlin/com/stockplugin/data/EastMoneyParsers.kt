package com.stockplugin.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.pow

internal object EastMoneyParsers {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseSearchResults(body: String): List<StockSearchResult> {
        val root = parseJsonObject(body)
        val items = root["QuotationCodeTable"]?.jsonObject?.get("Data")?.jsonArray ?: return emptyList()
        return items.mapNotNull { elem ->
            val obj = elem.jsonObject
            val code = obj["Code"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val name = obj["Name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val marketCode = obj["MktNum"]?.jsonPrimitive?.content ?: "0"
            val quoteId = obj["QuoteID"]?.jsonPrimitive?.contentOrNull
                ?: obj["ID"]?.jsonPrimitive?.contentOrNull
            val market = when {
                quoteId?.startsWith("90.") == true -> "板块"
                obj["SecurityTypeName"]?.jsonPrimitive?.contentOrNull == "指数" -> "指数"
                code.length == 6 && code.all { it.isDigit() } ->
                    if (marketCode == "1" || code.startsWith("6")) "A-SHARE" else "A-SHARE"
                code.length == 5 && code.all { it.isDigit() } -> "HK"
                else -> "US"
            }
            StockSearchResult(symbol = code, name = name, market = market, quoteId = quoteId)
        }
    }

    fun parseQuote(normalizedSymbol: String, body: String, updatedAt: String): StockQuote {
        val root = parseJsonObject(body)
        val d = root["data"]?.jsonObject ?: throw RuntimeException("无数据: $normalizedSymbol")

        val name = d.str("f58") ?: normalizedSymbol
        val rawPrice = d.int("f43")
        val priceScale = 10.0.pow(d.optionalInt("f59")?.takeIf { it in 0..6 } ?: 2)
        val prevClose = d.int("f60").let { if (it != 0) it / priceScale else 0.0 }
        val price = rawPrice.let { if (it > 0) it / priceScale else prevClose }
        val open = d.int("f46").let { if (it > 0) it / priceScale else price }
        val high = d.int("f44").let { if (it > 0) it / priceScale else price }
        val low = d.int("f45").let { if (it > 0) it / priceScale else price }
        val volume = d.long("f47")
        val amount = d.double("f48")
        val change = price - prevClose
        val changePercent = if (prevClose > 0) (change / prevClose) * 100 else 0.0

        if (prevClose <= 0.0 && price <= 0.0) throw RuntimeException("未找到股票: $normalizedSymbol")

        return StockQuote(
            symbol = normalizedSymbol,
            name = name,
            price = price,
            change = change,
            changePercent = changePercent,
            open = open,
            high = high,
            low = low,
            previousClose = prevClose,
            volume = volume,
            amount = amount,
            updatedAt = updatedAt
        )
    }

    fun parseKLine(body: String, limit: Int): List<KLinePoint> {
        val root = parseJsonObject(body)
        val klines = root["data"]?.jsonObject?.get("klines")?.jsonArray ?: return emptyList()
        return klines.mapNotNull { elem ->
            val parts = elem.jsonPrimitive.content.split(",")
            if (parts.size < 6) return@mapNotNull null
            KLinePoint(
                time = parts[0],
                open = parts[1].toDoubleOrNull() ?: return@mapNotNull null,
                close = parts[2].toDoubleOrNull() ?: return@mapNotNull null,
                high = parts[3].toDoubleOrNull() ?: return@mapNotNull null,
                low = parts[4].toDoubleOrNull() ?: return@mapNotNull null,
                volume = parts[5].toLongOrNull() ?: return@mapNotNull null
            )
        }.takeLast(limit)
    }

    fun parseIntraday(body: String): List<IntradayPoint> {
        val root = parseJsonObject(body)
        val trends = root["data"]?.jsonObject?.get("trends")?.jsonArray ?: return emptyList()
        return parseIntradayRows(trends.map { it.jsonPrimitive.content })
    }

    fun parseIntradayRows(rows: List<String>): List<IntradayPoint> {
        return rows.mapNotNull { row ->
            val parts = row.split(",")
            if (parts.size < 6) return@mapNotNull null
            val timeFull = parts[0]
            val timeShort = if (timeFull.length >= 16) timeFull.substring(11, 16) else timeFull
            if (!isContinuousIntradayTime(timeShort)) return@mapNotNull null
            IntradayPoint(
                time = timeShort,
                price = parts[1].toDoubleOrNull() ?: return@mapNotNull null,
                volume = parts[5].toLongOrNull() ?: 0L
            )
        }
    }

    fun parseLatestTradeDetails(body: String, limit: Int): List<TradeDetail> {
        return parseTradeRows(body).let { parseLatestTradeRows(it, limit) }
    }

    fun parseAuctionTradeDetails(body: String, limit: Int): List<TradeDetail> {
        return parseTradeRows(body).let { parseAuctionTradeRows(it, limit) }
    }

    fun parseLatestTradeRows(rows: List<String>, limit: Int): List<TradeDetail> {
        return rows
            .mapNotNull(::parseTradeRow)
            .filter { isContinuousTradeTime(it.time) }
            .sortedBy { it.time }
            .takeLast(limit)
    }

    fun parseAuctionTradeRows(rows: List<String>, limit: Int): List<TradeDetail> {
        return rows
            .mapNotNull(::parseTradeRow)
            .filter { isAuctionTime(it.time) }
            .take(limit)
    }

    fun isAuctionTime(time: String): Boolean {
        return (time >= "09:15:00" && time < "09:25:00") ||
                (time >= "14:57:00" && time <= "15:00:59")
    }

    fun isContinuousIntradayTime(time: String): Boolean {
        return (time >= "09:30" && time <= "11:30") ||
                (time >= "13:00" && time <= "15:00")
    }

    private fun isContinuousTradeTime(time: String): Boolean {
        return (time >= "09:30:00" && time <= "11:30:59") ||
                (time >= "13:00:00" && time < "14:57:00")
    }

    private fun parseTradeRows(body: String): List<String> {
        val root = parseJsonObject(body)
        val details = root["data"]?.jsonObject?.get("details")?.jsonArray ?: return emptyList()
        return details.map { it.jsonPrimitive.content }
    }

    private fun parseTradeRow(row: String): TradeDetail? {
        val parts = row.split(",")
        if (parts.size < 5) return null
        val price = parts[1].toDoubleOrNull() ?: return null
        val volume = parts[2].toLongOrNull() ?: return null
        return TradeDetail(
            time = parts[0],
            price = price,
            volume = volume,
            amount = price * volume * 100,
            side = when (parts[4]) {
                "1" -> "卖盘"
                "2" -> "买盘"
                else -> "中性"
            }
        )
    }

    private fun parseJsonObject(body: String): JsonObject {
        val cleaned = body.trim().removePrefix("\uFEFF").trim()
        val jsonText = if (cleaned.startsWith("{")) {
            cleaned
        } else {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
        }
        return json.parseToJsonElement(jsonText).jsonObject
    }

    private fun JsonObject.int(key: String): Int {
        val v = this[key]
        if (v == null || v is JsonNull) return 0
        return v.jsonPrimitive.intOrNull ?: 0
    }

    private fun JsonObject.optionalInt(key: String): Int? {
        val v = this[key]
        if (v == null || v is JsonNull) return null
        return v.jsonPrimitive.intOrNull
    }

    private fun JsonObject.long(key: String): Long {
        val v = this[key]
        if (v == null || v is JsonNull) return 0L
        return v.jsonPrimitive.longOrNull ?: 0L
    }

    private fun JsonObject.double(key: String): Double {
        val v = this[key]
        if (v == null || v is JsonNull) return 0.0
        return v.jsonPrimitive.doubleOrNull ?: 0.0
    }

    private fun JsonObject.str(key: String): String? {
        val v = this[key]
        if (v == null || v is JsonNull) return null
        return v.jsonPrimitive.contentOrNull
    }
}
