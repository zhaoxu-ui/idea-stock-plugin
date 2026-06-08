package com.stockplugin.data

import kotlinx.coroutines.runBlocking
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpStockDataProviderTest {

    private val provider = HttpStockDataProvider(
        bodyClient = FixtureBodyClient(
            mapOf(
                "searchapi.eastmoney.com/api/suggest/get" to EAST_MONEY_SEARCH_BODY,
                "secid=1.000001" to eastMoneyQuoteBody("上证指数"),
                "secid=0.399006" to eastMoneyQuoteBody("创业板指"),
                "secid=90.BK1663" to eastMoneyQuoteBody("大盘股"),
                "api/qt/stock/get" to eastMoneyQuoteBody("白云机场"),
                "api/qt/stock/kline/get" to EAST_MONEY_KLINE_BODY,
                "api/qt/stock/trends2/get" to EAST_MONEY_INTRADAY_BODY,
                "api/qt/stock/details/get" to EAST_MONEY_DETAILS_BODY,
                "news.10jqka.com.cn/tapp/news/push/stock" to TONGHUASHUN_STOCK_NEWS_BODY,
                "vCB_AllNewsStock" to SINA_STOCK_NEWS_HTML,
                "zhibo.sina.com.cn/api/zhibo/feed" to SINA_FEED_NEWS_BODY,
                "xueqiu.com" to XUEQIU_HOT_NEWS_BODY
            )
        ),
        now = { LocalDateTime.of(2026, 6, 8, 10, 30, 0) }
    )

    @Test
    fun `gets quote for Shanghai stock when realtime host closes connection`() = runBlocking {
        val quote = provider.getQuote("600004")

        assertEquals("600004", quote.symbol)
        assertEquals("白云机场", quote.name)
        assertEquals(8.31, quote.price)
        assertEquals("2026-06-08 10:30:00", quote.updatedAt)
    }

    @Test
    fun `falls back to Sina quote when EastMoney quote fails`() = runBlocking {
        val fallbackProvider = HttpStockDataProvider(
            bodyClient = FixtureBodyClient(
                mapOf(
                    "push2delay.eastmoney.com/api/qt/stock/get" to "",
                    "push2.eastmoney.com/api/qt/stock/get" to "",
                    "hq.sinajs.cn" to SINA_QUOTE_BODY
                )
            ),
            now = { LocalDateTime.of(2026, 6, 8, 10, 30, 0) }
        )

        val quote = fallbackProvider.getQuote("600004")

        assertEquals("白云机场", quote.name)
        assertEquals(8.35, quote.price)
        assertEquals(8.00, quote.previousClose)
    }

    @Test
    fun `gets quote for Shanghai composite by alias and secid`() = runBlocking {
        val aliasQuote = provider.getQuote("大盘")
        val secidQuote = provider.getQuote("1.000001")

        assertEquals("上证指数", aliasQuote.name)
        assertEquals("上证指数", secidQuote.name)
        assertEquals(8.31, aliasQuote.price)
        assertEquals(8.31, secidQuote.price)
    }

    @Test
    fun `gets quote for ChiNext index by alias and secid`() = runBlocking {
        val aliasQuote = provider.getQuote("创业板")
        val secidQuote = provider.getQuote("0.399006")

        assertEquals("创业板指", aliasQuote.name)
        assertEquals("创业板指", secidQuote.name)
        assertEquals(8.31, aliasQuote.price)
        assertEquals(8.31, secidQuote.price)
    }

    @Test
    fun `keeps EastMoney quote id when searching indices and boards`() = runBlocking {
        val results = provider.search("创业板")

        val index = results.first { it.name == "创业板指" }
        assertEquals("399006", index.symbol)
        assertEquals("0.399006", index.quoteId)
        assertEquals("指数", index.market)
    }

    @Test
    fun `gets quote for EastMoney board quote id`() = runBlocking {
        val quote = provider.getQuote("90.BK1663")

        assertEquals("大盘股", quote.name)
        assertEquals(8.31, quote.price)
    }

    @Test
    fun `gets daily weekly and monthly kline points for Shanghai stock`() = runBlocking {
        listOf(KLinePeriod.DAY, KLinePeriod.WEEK, KLinePeriod.MONTH).forEach { period ->
            val points = provider.getKLine("600004", period)

            assertEquals("2026-06-06", points.last().time)
            assertEquals(8.30, points.last().close)
        }
    }

    @Test
    fun `gets intraday points for Shanghai stock after market close`() = runBlocking {
        val points = provider.getIntraday("600004")

        assertTrue(points.isNotEmpty())
        assertTrue(points.first().time.contains(":"))
        assertEquals(listOf("09:30", "10:00"), points.map { it.time })
        assertEquals(8.35, points.last().price)
    }

    @Test
    fun `falls back to Sina intraday when EastMoney and Tencent intraday fail`() = runBlocking {
        val fallbackProvider = HttpStockDataProvider(
            bodyClient = FixtureBodyClient(
                mapOf(
                    "push2his.eastmoney.com/api/qt/stock/trends2/get" to "",
                    "web.ifzq.gtimg.cn/appstock/app/minute/query" to "",
                    "CN_MinlineService.getMinlineData" to SINA_INTRADAY_BODY
                )
            )
        )

        val points = fallbackProvider.getIntraday("600004")

        assertEquals(listOf("09:30", "09:31"), points.map { it.time })
        assertEquals(listOf(8.04, 8.03), points.map { it.price })
    }

    @Test
    fun `parses Tencent intraday cumulative volume as minute volume`() {
        val points = TencentParsers.parseIntradayRows(
            listOf(
                "0930 8.31 163 135453.00",
                "0931 8.29 679 563419.00",
                "0932 8.29 1929 1598435.59"
            )
        )

        assertEquals(listOf(163L, 516L, 1250L), points.map { it.volume })
    }

    @Test
    fun `parses EastMoney intraday without opening auction points`() {
        val points = EastMoneyParsers.parseIntradayRows(
            listOf(
                "2026-06-04 09:15,40.00,0,0,100,400000,40.00",
                "2026-06-04 09:25,36.50,0,0,200,730000,36.50",
                "2026-06-04 09:30,36.60,0,0,300,1098000,36.60",
                "2026-06-04 10:00,37.20,0,0,400,1488000,37.20"
            )
        )

        assertEquals(listOf("09:30", "10:00"), points.map { it.time })
        assertEquals(listOf(36.60, 37.20), points.map { it.price })
    }

    @Test
    fun `gets latest trade details for Shanghai stock`() = runBlocking {
        val details = provider.getTradeDetails("600004", 20)

        assertTrue(details.isNotEmpty())
        assertTrue(details.first().time.contains(":"))
        assertEquals("09:30:01", details.first().time)
        assertEquals(8.30, details.first().price)
    }

    @Test
    fun `parses latest trade details from continuous trading rows only`() {
        val details = EastMoneyParsers.parseLatestTradeRows(
            rows = listOf(
                "09:15:04,8.31,1,0,4",
                "09:25:01,8.31,163,32,2",
                "09:30:01,8.30,1,1,1",
                "13:10:34,8.20,8,1,1",
                "13:11:04,8.21,4,2,2"
            ),
            limit = 2
        )

        assertEquals(listOf("13:10:34", "13:11:04"), details.map { it.time })
    }

    @Test
    fun `gets auction trade details for Shanghai stock`() = runBlocking {
        val details = provider.getAuctionDetails("600004")

        assertTrue(details.isNotEmpty())
        assertEquals(listOf("09:15:04", "15:00:00"), details.map { it.time })
        assertTrue(details.all { EastMoneyParsers.isAuctionTime(it.time) })
    }

    @Test
    fun `parses opening and closing auction trade details`() {
        val details = EastMoneyParsers.parseAuctionTradeRows(
            rows = listOf(
                "09:15:04,8.31,1,0,4",
                "09:25:01,8.31,163,32,2",
                "09:30:01,8.30,1,1,1",
                "14:56:58,8.24,2,2,2",
                "15:00:00,8.24,507,48,1"
            ),
            limit = 10
        )

        assertEquals(listOf("09:15:04", "15:00:00"), details.map { it.time })
    }

    @Test
    fun `gets stock news from Tonghuashun first`() = runBlocking {
        val news = provider.getStockNews("600004", "白云机场", 5)

        assertTrue(news.isNotEmpty())
        assertEquals("同花顺", news.first().source)
        assertEquals("白云机场口岸客流攀升", news.first().title)
    }

    @Test
    fun `filters unrelated Tonghuashun stock push news from stock news`() = runBlocking {
        val mixedProvider = HttpStockDataProvider(
            bodyClient = FixtureBodyClient(
                mapOf(
                    "news.10jqka.com.cn/tapp/news/push/stock" to TONGHUASHUN_MIXED_STOCK_NEWS_BODY,
                    "vCB_AllNewsStock" to SINA_STOCK_NEWS_HTML
                )
            )
        )

        val news = mixedProvider.getStockNews("600004", "白云机场", 5)

        assertTrue(news.isNotEmpty())
        assertTrue(news.all { it.title.contains("白云机场") || it.summary.contains("白云机场") })
        assertFalse(news.any { it.title.contains("盈康生命") })
    }

    @Test
    fun `falls back to Sina stock page when Tonghuashun stock push is unrelated`() = runBlocking {
        val fallbackProvider = HttpStockDataProvider(
            bodyClient = FixtureBodyClient(
                mapOf(
                    "news.10jqka.com.cn/tapp/news/push/stock" to TONGHUASHUN_UNRELATED_STOCK_NEWS_BODY,
                    "vCB_AllNewsStock" to SINA_STOCK_NEWS_HTML
                )
            )
        )

        val news = fallbackProvider.getStockNews("600004", "白云机场", 5)

        assertTrue(news.isNotEmpty())
        assertEquals("新浪财经", news.first().source)
        assertEquals("白云机场国际3号货站即将投运", news.first().title)
        assertFalse(news.any { it.title.contains("盈康生命") })
    }

    @Test
    fun `falls back to Sina stock news when Tonghuashun stock news fails`() = runBlocking {
        val fallbackProvider = HttpStockDataProvider(
            bodyClient = FixtureBodyClient(
                mapOf(
                    "news.10jqka.com.cn/tapp/news/push/stock" to "",
                    "vCB_AllNewsStock" to SINA_STOCK_NEWS_HTML
                )
            )
        )

        val news = fallbackProvider.getStockNews("600004", "白云机场", 5)

        assertTrue(news.isNotEmpty())
        assertEquals("新浪财经", news.first().source)
        assertEquals("白云机场国际3号货站即将投运", news.first().title)
    }

    @Test
    fun `gets hot news from compatible sources and skips blocked source`() = runBlocking {
        val fallbackProvider = HttpStockDataProvider(
            bodyClient = FixtureBodyClient(
                mapOf(
                    "news.10jqka.com.cn/tapp/news/push/stock" to TONGHUASHUN_STOCK_NEWS_BODY,
                    "zhibo.sina.com.cn/api/zhibo/feed" to SINA_FEED_NEWS_BODY,
                    "xueqiu.com/statuses/hot/listV2.json" to XUEQIU_WAF_BODY
                )
            )
        )

        val news = fallbackProvider.getHotNews(10)

        assertTrue(news.any { it.source == "同花顺" })
        assertTrue(news.any { it.source == "新浪财经" })
        assertTrue(news.none { it.source == "雪球" && it.title.contains("WAF") })
    }

    private class FixtureBodyClient(private val bodies: Map<String, String>) : HttpBodyClient {
        override suspend fun getBody(urls: List<String>, symbol: String): String {
            val errors = mutableListOf<Exception>()
            urls.forEach { url ->
                val body = bodies.entries.firstOrNull { (marker, _) -> url.contains(marker) }?.value
                if (body == null) return@forEach
                if (body.isNotBlank()) return body
                errors.add(IllegalStateException("empty fixture response"))
            }
            throw RuntimeException("No fixture for $symbol: ${urls.joinToString()}", errors.lastOrNull())
        }
    }

    private companion object {
        private val EAST_MONEY_SEARCH_BODY = """
            {
              "QuotationCodeTable": {
                "Data": [
                  {"Code":"399006","Name":"创业板指","MktNum":"0","QuoteID":"0.399006","SecurityTypeName":"指数"}
                ]
              }
            }
        """.trimIndent()

        private fun eastMoneyQuoteBody(name: String): String = """
            {
              "data": {
                "f43":831,
                "f44":845,
                "f45":820,
                "f46":825,
                "f47":12000,
                "f48":9980000.0,
                "f57":"600004",
                "f58":"$name",
                "f60":800,
                "f169":31,
                "f170":388
              }
            }
        """.trimIndent()

        private val EAST_MONEY_KLINE_BODY = """
            stockPlugin({
              "data": {
                "klines": [
                  "2026-06-05,8.00,8.20,8.30,7.90,1000,8000000,0",
                  "2026-06-06,8.20,8.30,8.40,8.10,1200,9960000,0"
                ]
              }
            })
        """.trimIndent()

        private val EAST_MONEY_INTRADAY_BODY = """
            {
              "data": {
                "trends": [
                  "2026-06-08 09:15,40.00,0,0,100,400000,40.00",
                  "2026-06-08 09:30,8.31,0,0,300,249300,8.31",
                  "2026-06-08 10:00,8.35,0,0,400,334000,8.34"
                ]
              }
            }
        """.trimIndent()

        private val EAST_MONEY_DETAILS_BODY = """
            {
              "data": {
                "details": [
                  "09:15:04,8.31,1,0,4",
                  "09:30:01,8.30,1,1,1",
                  "13:11:04,8.21,4,2,2",
                  "15:00:00,8.24,507,48,1"
                ]
              }
            }
        """.trimIndent()

        private const val SINA_QUOTE_BODY =
            "var hq_str_sh600004=\"白云机场,8.25,8.00,8.35,8.45,8.10,8.34,8.35,12000,9980000,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,2026-06-08,10:30:00,00\";"

        private const val SINA_INTRADAY_BODY = """
            var t1=([
              {"m":"09:25:00","v":"78593","p":"8.04","avg_p":"8.04"},
              {"m":"09:30:00","v":"207807","p":"8.04","avg_p":"8.064"},
              {"m":"09:31:00","v":"132200","p":"8.03","avg_p":"8.057"}
            ]);
        """

        private val TONGHUASHUN_STOCK_NEWS_BODY = """
            {
              "code": "200",
              "data": {
                "list": [
                  {
                    "title": "白云机场口岸客流攀升",
                    "digest": "广州往返阿斯塔纳直飞航线开通。",
                    "url": "https://news.10jqka.com.cn/20260603/c677273001.shtml",
                    "ctime": "1780480920",
                    "source": ""
                  }
                ]
              }
            }
        """.trimIndent()

        private val TONGHUASHUN_MIXED_STOCK_NEWS_BODY = """
            {
              "code": "200",
              "data": {
                "list": [
                  {
                    "title": "盈康生命与华为云签署合作框架协议",
                    "digest": "双方将在智慧医疗领域展开合作。",
                    "url": "https://news.10jqka.com.cn/20260607/c677273836.shtml",
                    "ctime": "1780842117",
                    "stock": [{"name": "盈康生命", "stockCode": "300143"}]
                  },
                  {
                    "title": "白云机场口岸客流继续攀升",
                    "digest": "白云机场国际航线恢复带动客流增长。",
                    "url": "https://news.10jqka.com.cn/20260603/c677273001.shtml",
                    "ctime": "1780480920",
                    "stock": [{"name": "白云机场", "stockCode": "600004"}]
                  }
                ]
              }
            }
        """.trimIndent()

        private val TONGHUASHUN_UNRELATED_STOCK_NEWS_BODY = """
            {
              "code": "200",
              "data": {
                "list": [
                  {
                    "title": "盈康生命与华为云签署合作框架协议",
                    "digest": "双方将在智慧医疗领域展开合作。",
                    "url": "https://news.10jqka.com.cn/20260607/c677273836.shtml",
                    "ctime": "1780842117",
                    "stock": [{"name": "盈康生命", "stockCode": "300143"}]
                  }
                ]
              }
            }
        """.trimIndent()

        private val SINA_STOCK_NEWS_HTML = """
            <html><body>
              &nbsp;&nbsp;&nbsp;&nbsp;2026-06-02&nbsp;19:31&nbsp;&nbsp;
              <a target='_blank' href='https://finance.sina.com.cn/stock/relnews/cn/2026-06-02/doc-inhzzqck3066714.shtml'>白云机场国际3号货站即将投运</a> <br>
              &nbsp;&nbsp;&nbsp;&nbsp;2026-05-29&nbsp;14:02&nbsp;&nbsp;
              <a target='_blank' href='https://finance.sina.com.cn/jjxw/2026-05-29/doc-inhzpwvs0880876.shtml'>白云机场：T3航站楼招商进度符合预期</a> <br>
            </body></html>
        """.trimIndent()

        private val SINA_FEED_NEWS_BODY = """
            {
              "result": {
                "data": {
                  "feed": {
                    "list": [
                      {
                        "rich_text": "国内期货夜盘收盘多数上涨。",
                        "create_time": "2026-06-08 03:31:14",
                        "docurl": "https://finance.sina.cn/7x24/2026-06-08/detail-test.d.html"
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        private val XUEQIU_HOT_NEWS_BODY = """
            {
              "list": [
                {
                  "description": "市场热点讨论升温",
                  "target": "https://xueqiu.com/status/123",
                  "created_at": 1780860674000
                }
              ]
            }
        """.trimIndent()

        private const val XUEQIU_WAF_BODY = "<textarea id=\"renderData\">WAF</textarea>"
    }
}
