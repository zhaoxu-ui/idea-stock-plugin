package com.stockplugin.data

import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class HttpStockDataProvider internal constructor(
    private val bodyClient: HttpBodyClient = JavaHttpBodyClient(),
    private val now: () -> LocalDateTime = { LocalDateTime.now() }
) : StockDataProvider {

    override suspend fun search(keyword: String): List<StockSearchResult> {
        if (keyword.isBlank()) return emptyList()
        return try {
            val url = "https://searchapi.eastmoney.com/api/suggest/get" +
                    "?input=${keyword.encodeURLParameter()}" +
                    "&type=14&token=D43BF722C8E33BDC906FB84D85E326E8&count=20"
            EastMoneyParsers.parseSearchResults(bodyClient.getBody(listOf(url), keyword))
        } catch (e: Exception) {
            rethrowIfCancellation(e)
            emptyList()
        }
    }

    override suspend fun getQuote(symbol: String): StockQuote {
        val normalized = StockSymbolResolver.normalize(symbol)
        var eastMoneyError: Exception? = null
        try {
            return getEastMoneyQuote(normalized)
        } catch (e: Exception) {
            rethrowIfCancellation(e)
            eastMoneyError = e
        }

        val sinaQuote = getSinaQuote(normalized)
        if (sinaQuote != null) return sinaQuote

        throw RuntimeException("报价无数据: $normalized", eastMoneyError)
    }

    private suspend fun getEastMoneyQuote(normalized: String): StockQuote {
        val secid = StockSymbolResolver.toEastMoneySecid(normalized)
        val query = "?secid=$secid" +
                "&fields=f43,f44,f45,f46,f47,f48,f57,f58,f59,f60,f169,f170" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = bodyClient.getBody(
            listOf(
                "https://push2delay.eastmoney.com/api/qt/stock/get$query",
                "https://push2.eastmoney.com/api/qt/stock/get$query"
            ),
            normalized
        )
        return EastMoneyParsers.parseQuote(normalized, body, now().format(TIME_FORMATTER))
    }

    private suspend fun getSinaQuote(normalized: String): StockQuote? {
        val sinaSymbol = StockSymbolResolver.toSinaSymbol(normalized) ?: return null
        val url = "https://hq.sinajs.cn/list=$sinaSymbol"
        val body = bodyClient.getBody(listOf(url), normalized)
        return SinaParsers.parseQuote(normalized, body, now().format(TIME_FORMATTER))
    }

    override suspend fun getKLine(symbol: String, period: KLinePeriod): List<KLinePoint> {
        val normalized = StockSymbolResolver.normalize(symbol)
        val limit = when (period) {
            KLinePeriod.DAY -> 60
            KLinePeriod.WEEK -> 52
            KLinePeriod.MONTH -> 24
        }
        var eastMoneyError: Exception? = null

        try {
            val points = getEastMoneyKLine(normalized, period, limit)
            if (points.isNotEmpty()) return points
        } catch (e: Exception) {
            rethrowIfCancellation(e)
            eastMoneyError = e
        }

        try {
            val fallback = getTencentKLine(normalized, period, limit)
            if (fallback.isNotEmpty()) return fallback
        } catch (e: Exception) {
            rethrowIfCancellation(e)
        }

        if (eastMoneyError != null) throw RuntimeException("K线无数据: $normalized", eastMoneyError)
        return emptyList()
    }

    override suspend fun getIntraday(symbol: String): List<IntradayPoint> {
        val normalized = StockSymbolResolver.normalize(symbol)
        var eastMoneyError: Exception? = null

        try {
            val points = getEastMoneyIntraday(normalized)
            if (points.isNotEmpty()) return points
        } catch (e: Exception) {
            rethrowIfCancellation(e)
            eastMoneyError = e
        }

        try {
            val fallback = getTencentIntraday(normalized)
            if (fallback.isNotEmpty()) return fallback
        } catch (e: Exception) {
            rethrowIfCancellation(e)
        }

        try {
            val sinaFallback = getSinaIntraday(normalized)
            if (sinaFallback.isNotEmpty()) return sinaFallback
        } catch (e: Exception) {
            rethrowIfCancellation(e)
        }

        if (eastMoneyError != null) throw RuntimeException("分时无数据: $normalized", eastMoneyError)
        return emptyList()
    }

    override suspend fun getTradeDetails(symbol: String, limit: Int): List<TradeDetail> {
        val normalized = StockSymbolResolver.normalize(symbol)
        val count = limit.coerceIn(1, 200)
        return getEastMoneyTradeDetails(normalized, position = "-$count", limit = count, takeLatest = true)
    }

    override suspend fun getAuctionDetails(symbol: String): List<TradeDetail> {
        val normalized = StockSymbolResolver.normalize(symbol)
        val opening = try {
            getEastMoneyTradeDetails(normalized, position = "0", limit = 240, takeLatest = false)
        } catch (e: Exception) {
            rethrowIfCancellation(e)
            emptyList()
        }
        val closing = try {
            getEastMoneyTradeDetails(normalized, position = "-1000", limit = 1000, takeLatest = false)
        } catch (e: Exception) {
            rethrowIfCancellation(e)
            emptyList()
        }
        return (opening + closing)
            .distinctBy { "${it.time}-${it.price}-${it.volume}-${it.side}" }
            .sortedBy { it.time }
    }

    override suspend fun getStockNews(symbol: String, name: String, limit: Int): List<NewsItem> {
        val normalized = StockSymbolResolver.normalize(symbol)
        val safeLimit = limit.coerceIn(1, 50)
        return collectNews(
            safeLimit,
            listOf(
                { remaining -> getTonghuashunStockNews(normalized, name, remaining) },
                { remaining -> getSinaStockNews(normalized, remaining) },
                { remaining -> getXueqiuSearchNews(normalized, name, remaining) }
            )
        )
    }

    override suspend fun getHotNews(limit: Int): List<NewsItem> {
        val safeLimit = limit.coerceIn(1, 50)
        return collectNews(
            safeLimit,
            listOf(
                { remaining -> getTonghuashunMarketNews(remaining) },
                { remaining -> getSinaFeedNews(remaining) },
                { remaining -> getXueqiuHotNews(remaining) }
            )
        )
    }

    override suspend fun getAllNews(limit: Int): List<NewsItem> {
        val safeLimit = limit.coerceIn(1, 50)
        return collectNews(
            safeLimit,
            listOf(
                { remaining -> getSinaFeedNews(remaining) },
                { remaining -> getTonghuashunMarketNews(remaining) },
                { remaining -> getXueqiuHotNews(remaining) }
            )
        )
    }

    private suspend fun getEastMoneyKLine(symbol: String, period: KLinePeriod, limit: Int): List<KLinePoint> {
        val secid = StockSymbolResolver.toEastMoneySecid(symbol)
        val klt = when (period) {
            KLinePeriod.DAY -> 101
            KLinePeriod.WEEK -> 102
            KLinePeriod.MONTH -> 103
        }
        val query = "?cb=stockPlugin&secid=$secid&fields1=f1,f2,f3,f4,f5,f6" +
                "&fields2=f51,f52,f53,f54,f55,f56,f57" +
                "&klt=$klt&fqt=1&end=20500101&lmt=$limit" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = bodyClient.getBody(
            listOf(
                "https://push2his.eastmoney.com/api/qt/stock/kline/get$query",
                "https://push2his.eastmoney.com/api/qt/stock/kline/get${query.replace("?cb=stockPlugin&", "?beg=0&")}"
            ),
            symbol
        )
        return EastMoneyParsers.parseKLine(body, limit)
    }

    private suspend fun getTencentKLine(symbol: String, period: KLinePeriod, limit: Int): List<KLinePoint> {
        val marketSymbol = StockSymbolResolver.toTencentSymbol(symbol) ?: return emptyList()
        val scale = when (period) {
            KLinePeriod.DAY -> "day"
            KLinePeriod.WEEK -> "week"
            KLinePeriod.MONTH -> "month"
        }
        val url = "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get" +
                "?param=$marketSymbol,$scale,,,$limit,qfq"
        val body = bodyClient.getBody(listOf(url), symbol)
        return TencentParsers.parseKLine(body, marketSymbol, scale, limit)
    }

    private suspend fun getEastMoneyIntraday(symbol: String): List<IntradayPoint> {
        val secid = StockSymbolResolver.toEastMoneySecid(symbol)
        val url = "https://push2his.eastmoney.com/api/qt/stock/trends2/get" +
                "?secid=$secid&fields1=f1,f2,f3,f4,f5,f6,f7,f8,f9,f10,f11,f12,f13" +
                "&fields2=f51,f52,f53,f54,f55,f56,f57,f58" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        return EastMoneyParsers.parseIntraday(bodyClient.getBody(listOf(url), symbol))
    }

    private suspend fun getTencentIntraday(symbol: String): List<IntradayPoint> {
        val marketSymbol = StockSymbolResolver.toTencentSymbol(symbol) ?: return emptyList()
        val url = "https://web.ifzq.gtimg.cn/appstock/app/minute/query?code=$marketSymbol"
        return TencentParsers.parseIntraday(bodyClient.getBody(listOf(url), symbol), marketSymbol)
    }

    private suspend fun getSinaIntraday(symbol: String): List<IntradayPoint> {
        val sinaSymbol = StockSymbolResolver.toSinaSymbol(symbol) ?: return emptyList()
        val url = "https://quotes.sina.cn/cn/api/jsonp.php/var%20stockPlugin=/CN_MinlineService.getMinlineData" +
                "?symbol=$sinaSymbol&dpc=1"
        return SinaParsers.parseIntraday(bodyClient.getBody(listOf(url), symbol))
    }

    private suspend fun getEastMoneyTradeDetails(
        symbol: String,
        position: String,
        limit: Int,
        takeLatest: Boolean
    ): List<TradeDetail> {
        val secid = StockSymbolResolver.toEastMoneySecid(symbol)
        val query = "?secid=$secid" +
                "&fields1=f1,f2,f3,f4,f5" +
                "&fields2=f51,f52,f53,f54,f55" +
                "&pos=$position&num=$limit" +
                "&ut=fa5fd1943c7b386f172d6893dbfba10b"
        val body = bodyClient.getBody(
            listOf(
                "https://push2delay.eastmoney.com/api/qt/stock/details/get$query",
                "https://push2.eastmoney.com/api/qt/stock/details/get$query"
            ),
            symbol
        )
        return if (takeLatest) {
            EastMoneyParsers.parseLatestTradeDetails(body, limit)
        } else {
            EastMoneyParsers.parseAuctionTradeDetails(body, limit)
        }
    }

    private suspend fun getTonghuashunStockNews(symbol: String, name: String, limit: Int): List<NewsItem> {
        val stockCode = pureAStockCode(symbol) ?: return emptyList()
        val url = "https://news.10jqka.com.cn/tapp/news/push/stock/?stockcode=$stockCode&page=1&tag="
        return NewsParsers.parseTonghuashunStockNews(bodyClient.getBody(listOf(url), symbol), stockCode, name, limit)
    }

    private suspend fun getTonghuashunMarketNews(limit: Int): List<NewsItem> {
        val url = "https://news.10jqka.com.cn/tapp/news/push/stock/?page=1&tag="
        return NewsParsers.parseTonghuashunNews(bodyClient.getBody(listOf(url), "同花顺新闻"), limit)
    }

    private suspend fun getSinaStockNews(symbol: String, limit: Int): List<NewsItem> {
        val sinaSymbol = StockSymbolResolver.toSinaSymbol(symbol) ?: return emptyList()
        val url = "https://vip.stock.finance.sina.com.cn/corp/go.php/vCB_AllNewsStock/symbol/$sinaSymbol.phtml"
        return NewsParsers.parseSinaStockNewsHtml(bodyClient.getBody(listOf(url), symbol), limit)
    }

    private suspend fun getSinaFeedNews(limit: Int): List<NewsItem> {
        val pageSize = limit.coerceIn(1, 50)
        val url = "https://zhibo.sina.com.cn/api/zhibo/feed?zhibo_id=152&page=1&page_size=$pageSize"
        return NewsParsers.parseSinaFeedNews(bodyClient.getBody(listOf(url), "新浪财经新闻"), limit)
    }

    private suspend fun getXueqiuSearchNews(symbol: String, name: String, limit: Int): List<NewsItem> {
        val stockCode = pureAStockCode(symbol)
        val keyword = name.takeIf { it.isNotBlank() && it != symbol } ?: stockCode ?: symbol
        val url = "https://xueqiu.com/query/v1/search/status.json" +
                "?q=${keyword.encodeURLParameter()}&count=${limit.coerceIn(1, 20)}&page=1"
        return NewsParsers.parseXueqiuNews(bodyClient.getBody(listOf(url), symbol), limit)
            .filter { item -> matchesStockNews(item, stockCode, name) }
    }

    private suspend fun getXueqiuHotNews(limit: Int): List<NewsItem> {
        val url = "https://xueqiu.com/statuses/hot/listV2.json?since_id=-1&max_id=-1&size=${limit.coerceIn(1, 20)}"
        return NewsParsers.parseXueqiuNews(bodyClient.getBody(listOf(url), "雪球热点"), limit)
    }

    private suspend fun collectNews(
        limit: Int,
        sources: List<suspend (remaining: Int) -> List<NewsItem>>
    ): List<NewsItem> {
        val items = mutableListOf<NewsItem>()
        val seenKeys = mutableSetOf<String>()
        for (source in sources) {
            val more = try {
                source(limit)
            } catch (e: Exception) {
                rethrowIfCancellation(e)
                emptyList()
            }
            for (item in more) {
                val key = NewsParsers.dedupeKey(item)
                if (seenKeys.add(key)) {
                    items.add(item)
                }
            }
        }
        return NewsParsers.sortNewestFirst(items).take(limit)
    }

    private fun pureAStockCode(symbol: String): String? {
        val normalized = StockSymbolResolver.normalize(symbol)
        val code = if (normalized.contains(".")) {
            val market = normalized.substringBefore(".")
            val marketCode = normalized.substringAfterLast(".")
            if (isIndexSecid(market, marketCode) || market !in A_SHARE_MARKETS) return null
            marketCode
        } else {
            normalized
        }
        return code.takeIf { it.length == 6 && it.all(Char::isDigit) }
    }

    private fun isIndexSecid(market: String, code: String): Boolean {
        return (market == "1" && code.length == 6 && code.startsWith("000")) ||
                (market == "0" && code.length == 6 && code.startsWith("399"))
    }

    private fun matchesStockNews(item: NewsItem, stockCode: String?, stockName: String): Boolean {
        val text = "${item.title} ${item.summary}"
        val name = stockName.trim()
        return (stockCode != null && text.contains(stockCode)) ||
                (name.length >= 2 && text.contains(name))
    }

    companion object {
        private val TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val A_SHARE_MARKETS = setOf("0", "1")

        private fun rethrowIfCancellation(e: Exception) {
            if (e is CancellationException) throw e
        }
    }
}
