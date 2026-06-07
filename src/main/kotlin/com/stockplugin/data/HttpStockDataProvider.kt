package com.stockplugin.data

import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.*
import java.net.URI
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.format.DateTimeFormatter

class HttpStockDataProvider : StockDataProvider {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private var cachedClientSettings: HttpTransportSettings? = null
    private var cachedClient: HttpClient? = null

    // ---- secid 计算 ----
    // 东财搜索返回的 QuoteID 可直接作为 secid，例如 1.000001、0.399006、90.BK1663。
    // 沪市(6/5开头6位) -> 1.xxx
    // 深市(0/3开头6位) -> 0.xxx
    // 港股(5位数字)    -> 116.xxx
    // 板块(BK开头)     -> 90.xxx
    // 美股(字母)       -> 105.xxx
    private fun toSecid(symbol: String): String {
        val s = symbol.trim().uppercase()
        val alias = when (s) {
            "大盘", "沪指", "上证", "上证指数" -> "1.000001"
            "创业板", "创业板指", "创业板指数" -> "0.399006"
            "深成指", "深证成指", "深证指数" -> "0.399001"
            "科创50", "科创板50" -> "1.000688"
            else -> null
        }
        if (alias != null) return alias
        return when {
            Regex("^\\d+\\..+").matches(s) -> s
            s.startsWith("BK") -> "90.$s"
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
            val body = getBody(listOf(url), keyword)
            val root = parseJsonObject(body)
            val items = root["QuotationCodeTable"]?.jsonObject?.get("Data")?.jsonArray ?: return emptyList()
            items.mapNotNull { elem ->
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
        } catch (_: Exception) {
            emptyList()
        }
    }

    // ---- 实时报价 ----
    override suspend fun getQuote(symbol: String): StockQuote {
        val normalized = symbol.trim().uppercase()
        val secid = toSecid(normalized)
        val query = "?secid=$secid" +
                "&fields=f43,f44,f45,f46,f47,f48,f57,f58,f60,f169,f170" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = getBody(
            listOf(
                "https://push2delay.eastmoney.com/api/qt/stock/get$query",
                "https://push2.eastmoney.com/api/qt/stock/get$query"
            ),
            normalized
        )
        val root = parseJsonObject(body)
        val d = root["data"]?.jsonObject ?: throw RuntimeException("无数据: $normalized")

        val name = d.str("f58") ?: normalized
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

        if (prevClose <= 0.0 && price <= 0.0) throw RuntimeException("未找到股票: $normalized")

        return StockQuote(
            symbol = normalized,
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
        val normalized = symbol.trim().uppercase()
        val lmt = when (period) {
            KLinePeriod.DAY -> 60
            KLinePeriod.WEEK -> 52
            KLinePeriod.MONTH -> 24
        }
        var eastMoneyError: Exception? = null

        try {
            val points = getEastMoneyKLine(normalized, period, lmt)
            if (points.isNotEmpty()) return points
        } catch (e: Exception) {
            eastMoneyError = e
        }

        val fallback = getTencentKLine(normalized, period, lmt)
        if (fallback.isNotEmpty()) return fallback

        if (eastMoneyError != null) throw RuntimeException("K线无数据: $normalized", eastMoneyError)
        return emptyList()
    }

    private suspend fun getEastMoneyKLine(symbol: String, period: KLinePeriod, lmt: Int): List<KLinePoint> {
        val secid = toSecid(symbol)
        val klt = when (period) {
            KLinePeriod.DAY -> 101
            KLinePeriod.WEEK -> 102
            KLinePeriod.MONTH -> 103
        }
        val query = "?cb=stockPlugin&secid=$secid&fields1=f1,f2,f3,f4,f5,f6" +
                "&fields2=f51,f52,f53,f54,f55,f56,f57" +
                "&klt=$klt&fqt=1&end=20500101&lmt=$lmt" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = getBody(
            listOf(
                "https://push2his.eastmoney.com/api/qt/stock/kline/get$query",
                "https://push2his.eastmoney.com/api/qt/stock/kline/get${query.replace("?cb=stockPlugin&", "?beg=0&")}"
            ),
            symbol
        )
        val root = parseJsonObject(body)
        val klines = root["data"]?.jsonObject?.get("klines")?.jsonArray ?: return emptyList()

        return klines.takeLast(lmt).mapNotNull { elem ->
            val parts = elem.jsonPrimitive.content.split(",")
            if (parts.size < 6) return@mapNotNull null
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

    private suspend fun getTencentKLine(symbol: String, period: KLinePeriod, lmt: Int): List<KLinePoint> {
        val marketSymbol = toTencentSymbol(symbol) ?: return emptyList()
        val scale = when (period) {
            KLinePeriod.DAY -> "day"
            KLinePeriod.WEEK -> "week"
            KLinePeriod.MONTH -> "month"
        }
        val key = "qfq$scale"
        val url = "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get" +
                "?param=$marketSymbol,$scale,,,$lmt,qfq"
        val body = getBody(listOf(url), symbol)
        val root = parseJsonObject(body)
        val rows = root["data"]
            ?.jsonObject
            ?.get(marketSymbol)
            ?.jsonObject
            ?.get(key)
            ?.jsonArray
            ?: return emptyList()

        return rows.takeLast(lmt).mapNotNull { elem ->
            val values = elem.jsonArray.take(6).map { it.jsonPrimitive.content }
            if (values.size < 6) return@mapNotNull null
            KLinePoint(
                time = values[0],
                open = values[1].toDoubleOrNull() ?: 0.0,
                close = values[2].toDoubleOrNull() ?: 0.0,
                high = values[3].toDoubleOrNull() ?: 0.0,
                low = values[4].toDoubleOrNull() ?: 0.0,
                volume = values[5].toDoubleOrNull()?.toLong() ?: 0L
            )
        }
    }

    private fun toTencentSymbol(symbol: String): String? {
        return when {
            symbol.length == 6 && symbol.all { it.isDigit() } ->
                if (symbol.startsWith("6") || symbol.startsWith("5")) "sh$symbol" else "sz$symbol"
            symbol.length == 5 && symbol.all { it.isDigit() } -> "hk$symbol"
            else -> null
        }
    }

    // ---- 分时 ----
    override suspend fun getIntraday(symbol: String): List<IntradayPoint> {
        val normalized = symbol.trim().uppercase()
        var eastMoneyError: Exception? = null

        try {
            val points = getEastMoneyIntraday(normalized)
            if (points.isNotEmpty()) return points
        } catch (e: Exception) {
            eastMoneyError = e
        }

        val fallback = getTencentIntraday(normalized)
        if (fallback.isNotEmpty()) return fallback

        if (eastMoneyError != null) throw RuntimeException("分时无数据: $normalized", eastMoneyError)
        return emptyList()
    }

    private suspend fun getEastMoneyIntraday(symbol: String): List<IntradayPoint> {
        val secid = toSecid(symbol)
        val url = "https://push2his.eastmoney.com/api/qt/stock/trends2/get" +
                "?secid=$secid&fields1=f1,f2,f3,f4,f5,f6,f7,f8,f9,f10,f11,f12,f13" +
                "&fields2=f51,f52,f53,f54,f55,f56,f57,f58" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = getBody(listOf(url), symbol)
        val root = parseJsonObject(body)
        val trends = root["data"]?.jsonObject?.get("trends")?.jsonArray ?: return emptyList()

        return EastMoneyIntradayParser.parseRows(trends.map { it.jsonPrimitive.content })
    }

    private suspend fun getTencentIntraday(symbol: String): List<IntradayPoint> {
        val marketSymbol = toTencentSymbol(symbol) ?: return emptyList()
        val url = "https://web.ifzq.gtimg.cn/appstock/app/minute/query?code=$marketSymbol"
        val body = getBody(listOf(url), symbol)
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

        return TencentIntradayParser.parseRows(rows.map { it.jsonPrimitive.content })
    }

    override suspend fun getTradeDetails(symbol: String, limit: Int): List<TradeDetail> {
        val normalized = symbol.trim().uppercase()
        val count = limit.coerceIn(1, 200)
        return getEastMoneyTradeDetails(normalized, position = "-$count", limit = count, takeLatest = true)
    }

    override suspend fun getAuctionDetails(symbol: String): List<TradeDetail> {
        val normalized = symbol.trim().uppercase()
        val opening = getEastMoneyTradeDetails(normalized, position = "0", limit = 240, takeLatest = false)
        val closing = try {
            getEastMoneyTradeDetails(normalized, position = "-1000", limit = 1000, takeLatest = false)
        } catch (_: Exception) {
            emptyList()
        }
        return (opening + closing)
            .distinctBy { "${it.time}-${it.price}-${it.volume}-${it.side}" }
            .sortedBy { it.time }
    }

    private suspend fun getEastMoneyTradeDetails(
        symbol: String,
        position: String,
        limit: Int,
        takeLatest: Boolean
    ): List<TradeDetail> {
        val secid = toSecid(symbol)
        val query = "?secid=$secid" +
                "&fields1=f1,f2,f3,f4,f5" +
                "&fields2=f51,f52,f53,f54,f55" +
                "&pos=$position&num=$limit" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = getBody(
            listOf(
                "https://push2delay.eastmoney.com/api/qt/stock/details/get$query",
                "https://push2.eastmoney.com/api/qt/stock/details/get$query"
            ),
            symbol
        )
        val root = parseJsonObject(body)
        val details = root["data"]
            ?.jsonObject
            ?.get("details")
            ?.jsonArray
            ?: return emptyList()

        val rows = details.map { it.jsonPrimitive.content }
        return if (takeLatest) {
            EastMoneyTradeDetailParser.parseLatest(rows, limit)
        } else {
            EastMoneyTradeDetailParser.parseAuction(rows, limit)
        }
    }

    // ---- 辅助扩展 ----
    private suspend fun getBody(urls: List<String>, symbol: String): String {
        val transportSettings = currentTransportSettings()
        val client = clientFor(transportSettings)
        var lastError: Exception? = null
        urls.forEach { url ->
            try {
                val request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(transportSettings.requestTimeout)
                    .header("User-Agent", "curl/8.7.1")
                    .GET()
                    .build()
                val response = client.send(request, HttpResponse.BodyHandlers.ofString())
                if (response.statusCode() !in 200..299) {
                    lastError = RuntimeException("HTTP ${response.statusCode()}")
                    return@forEach
                }
                val body = response.body()
                if (body.isNotBlank()) return body
                lastError = RuntimeException("empty response")
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw RuntimeException("接口无响应或响应不完整: $symbol", lastError)
    }

    private fun currentTransportSettings(): HttpTransportSettings {
        return HttpTransportSettings.currentOrDefault()
    }

    private fun clientFor(settings: HttpTransportSettings): HttpClient {
        val cached = cachedClient
        if (cached != null && cachedClientSettings == settings) return cached

        val builder = HttpClient.newBuilder()
            .connectTimeout(settings.connectTimeout)
            .followRedirects(HttpClient.Redirect.NORMAL)
        if (settings.proxyHost != null && settings.proxyPort != null) {
            builder.proxy(ProxySelector.of(InetSocketAddress(settings.proxyHost, settings.proxyPort)))
        }

        return builder.build().also {
            cachedClientSettings = settings
            cachedClient = it
        }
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

internal object TencentIntradayParser {
    fun parseRows(rows: List<String>): List<IntradayPoint> {
        var previousCumulativeVolume = 0L
        return rows.mapNotNull { row ->
            val parts = row.trim().split(Regex("\\s+"))
            if (parts.size < 3) return@mapNotNull null
            val cumulativeVolume = parts[2].toDoubleOrNull()?.toLong() ?: 0L
            val minuteVolume = (cumulativeVolume - previousCumulativeVolume).coerceAtLeast(0L)
            previousCumulativeVolume = cumulativeVolume
            IntradayPoint(
                time = formatMinute(parts[0]),
                price = parts[1].toDoubleOrNull() ?: return@mapNotNull null,
                volume = minuteVolume
            )
        }
    }

    private fun formatMinute(raw: String): String {
        return if (raw.length == 4) "${raw.substring(0, 2)}:${raw.substring(2, 4)}" else raw
    }
}

internal object EastMoneyIntradayParser {
    fun parseRows(rows: List<String>): List<IntradayPoint> {
        return rows.mapNotNull { row ->
            val parts = row.split(",")
            if (parts.size < 5) return@mapNotNull null
            val timeFull = parts[0]
            val timeShort = if (timeFull.length >= 16) timeFull.substring(11, 16) else timeFull
            if (!isContinuousIntradayTime(timeShort)) return@mapNotNull null
            IntradayPoint(
                time = timeShort,
                price = parts[1].toDoubleOrNull() ?: return@mapNotNull null,
                volume = parts[4].toLongOrNull() ?: 0L
            )
        }
    }

    fun isContinuousIntradayTime(time: String): Boolean {
        return time >= "09:30" && time <= "15:00"
    }
}

internal object EastMoneyTradeDetailParser {
    fun parseLatest(rows: List<String>, limit: Int): List<TradeDetail> {
        return rows
            .mapNotNull(::parseRow)
            .filter { it.time >= "09:30:00" }
            .sortedBy { it.time }
            .takeLast(limit)
    }

    fun parseAuction(rows: List<String>, limit: Int): List<TradeDetail> {
        return rows
            .mapNotNull(::parseRow)
            .filter { isAuctionTime(it.time) }
            .take(limit)
    }

    fun isAuctionTime(time: String): Boolean {
        return (time >= "09:15:00" && time < "09:25:00") ||
                (time >= "14:57:00" && time <= "15:00:59")
    }

    private fun parseRow(row: String): TradeDetail? {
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
}
