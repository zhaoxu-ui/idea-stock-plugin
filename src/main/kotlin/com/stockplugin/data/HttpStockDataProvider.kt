package com.stockplugin.data

import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class HttpStockDataProvider : StockDataProvider {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val client = HttpClient(CIO) {
        install(HttpTimeout) {
            requestTimeoutMillis = 10_000
            connectTimeoutMillis = 5_000
        }
    }

    // ---- secid 计算 ----
    // 沪市(6/5开头6位) -> 1.xxx
    // 深市(0/3开头6位) -> 0.xxx
    // 港股(5位数字)    -> 116.xxx
    // 美股(字母)       -> 105.xxx
    private fun toSecid(symbol: String): String {
        val s = symbol.trim().uppercase()
        return when {
            s.length == 6 && s.all { it.isDigit() } -> {
                if (s.startsWith("6") || s.startsWith("5")) "1.$s" else "0.$s"
            }
            s.length == 5 && s.all { it.isDigit() } -> "116.$s"
            else -> "105.$s"
        }
    }

    // ---- 搜索 ----
    override suspend fun search(keyword: String): List<StockSearchResult> {
        if (keyword.isBlank()) return emptyList()
        return try {
            val url = "https://searchapi.eastmoney.com/api/suggest/get" +
                    "?input=${keyword.encodeURLParameter()}" +
                    "&type=14&token=D43BF722C8E33BDC906FB84D85E326E8&count=20"
            val body = client.get(url).bodyAsText()
            val root = json.parseToJsonElement(body).jsonObject
            val items = root["QuotationCodeTable"]?.jsonObject?.get("Data")?.jsonArray ?: return emptyList()
            items.mapNotNull { elem ->
                val obj = elem.jsonObject
                val code = obj["Code"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val name = obj["Name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val marketCode = obj["MktNum"]?.jsonPrimitive?.content ?: "0"
                val market = when {
                    code.length == 6 && code.all { it.isDigit() } ->
                        if (marketCode == "1" || code.startsWith("6")) "A-SHARE" else "A-SHARE"
                    code.length == 5 && code.all { it.isDigit() } -> "HK"
                    else -> "US"
                }
                StockSearchResult(symbol = code, name = name, market = market)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // ---- 实时报价 ----
    override suspend fun getQuote(symbol: String): StockQuote {
        val secid = toSecid(symbol)
        val url = "https://push2.eastmoney.com/api/qt/stock/get" +
                "?secid=$secid" +
                "&fields=f43,f44,f45,f46,f47,f48,f57,f58,f60,f169,f170" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = client.get(url).bodyAsText()
        val root = json.parseToJsonElement(body).jsonObject
        val d = root["data"]?.jsonObject ?: throw RuntimeException("无数据: $symbol")

        val name = d.str("f58") ?: symbol
        val rawPrice = d.int("f43")
        val prevClose = d.int("f60").let { if (it != 0) it / 100.0 else 0.0 }
        val price = rawPrice.let { if (it > 0) it / 100.0 else prevClose }
        val open = d.int("f46").let { if (it > 0) it / 100.0 else price }
        val high = d.int("f44").let { if (it > 0) it / 100.0 else price }
        val low = d.int("f45").let { if (it > 0) it / 100.0 else price }
        val volume = d.long("f47")
        val amount = d.double("f48")
        val change = price - prevClose
        val changePercent = if (prevClose > 0) (change / prevClose) * 100 else 0.0

        if (prevClose <= 0.0 && price <= 0.0) throw RuntimeException("未找到股票: $symbol")

        return StockQuote(
            symbol = symbol,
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
            updatedAt = java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        )
    }

    // ---- K 线 ----
    override suspend fun getKLine(symbol: String, period: KLinePeriod): List<KLinePoint> {
        val secid = toSecid(symbol)
        val klt = when (period) {
            KLinePeriod.DAY -> 101
            KLinePeriod.WEEK -> 102
            KLinePeriod.MONTH -> 103
        }
        val lmt = when (period) {
            KLinePeriod.DAY -> 60
            KLinePeriod.WEEK -> 52
            KLinePeriod.MONTH -> 24
        }
        val url = "https://push2his.eastmoney.com/api/qt/stock/kline/get" +
                "?secid=$secid&fields1=f1,f2,f3,f4,f5,f6" +
                "&fields2=f51,f52,f53,f54,f55,f56,f57" +
                "&klt=$klt&fqt=1&end=20500101&lmt=$lmt" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = client.get(url).bodyAsText()
        val root = json.parseToJsonElement(body).jsonObject
        val klines = root["data"]?.jsonObject?.get("klines")?.jsonArray ?: return emptyList()

        return klines.map { elem ->
            val parts = elem.jsonPrimitive.content.split(",")
            // date,open,close,high,low,volume,amount,changePercent
            KLinePoint(
                time = parts[0],
                open = parts[1].toDoubleOrNull() ?: 0.0,
                close = parts[2].toDoubleOrNull() ?: 0.0,
                high = parts[3].toDoubleOrNull() ?: 0.0,
                low = parts[4].toDoubleOrNull() ?: 0.0,
                volume = parts[5].toLongOrNull() ?: 0L
            )
        }
    }

    // ---- 分时 ----
    override suspend fun getIntraday(symbol: String): List<IntradayPoint> {
        val secid = toSecid(symbol)
        val url = "https://push2his.eastmoney.com/api/qt/stock/trends2/get" +
                "?secid=$secid&fields1=f1,f2,f3,f4,f5,f6,f7,f8,f9,f10,f11,f12,f13" +
                "&fields2=f51,f52,f53,f54,f55,f56,f57,f58" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = client.get(url).bodyAsText()
        val root = json.parseToJsonElement(body).jsonObject
        val trends = root["data"]?.jsonObject?.get("trends")?.jsonArray ?: return emptyList()

        return trends.map { elem ->
            val parts = elem.jsonPrimitive.content.split(",")
            // time,price,change,changePercent,volume,amount,avgPrice
            val timeFull = parts[0]
            val timeShort = if (timeFull.length >= 16) timeFull.substring(11, 16) else timeFull
            IntradayPoint(
                time = timeShort,
                price = parts[1].toDoubleOrNull() ?: 0.0,
                volume = parts[4].toLongOrNull() ?: 0L
            )
        }
    }

    // ---- 辅助扩展 ----
    private fun JsonObject.int(key: String): Int {
        val v = this[key]
        if (v == null || v is JsonNull) return 0
        return v.jsonPrimitive.intOrNull ?: 0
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
