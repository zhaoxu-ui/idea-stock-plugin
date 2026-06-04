package com.stockplugin.data

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HttpStockDataProviderTest {

    private val provider = HttpStockDataProvider()

    @Test
    fun `gets quote for Shanghai stock when realtime host closes connection`() = runBlocking {
        val quote = provider.getQuote("600004")

        assertEquals("600004", quote.symbol)
        assertEquals("白云机场", quote.name)
        assertTrue(quote.price > 0.0)
    }

    @Test
    fun `gets quote for Shanghai composite by alias and secid`() = runBlocking {
        val aliasQuote = provider.getQuote("大盘")
        val secidQuote = provider.getQuote("1.000001")

        assertEquals("上证指数", aliasQuote.name)
        assertEquals("上证指数", secidQuote.name)
        assertTrue(aliasQuote.price > 0.0)
        assertTrue(secidQuote.price > 0.0)
    }

    @Test
    fun `gets quote for ChiNext index by alias and secid`() = runBlocking {
        val aliasQuote = provider.getQuote("创业板")
        val secidQuote = provider.getQuote("0.399006")

        assertEquals("创业板指", aliasQuote.name)
        assertEquals("创业板指", secidQuote.name)
        assertTrue(aliasQuote.price > 0.0)
        assertTrue(secidQuote.price > 0.0)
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
        assertTrue(quote.price > 0.0)
    }

    @Test
    fun `gets daily weekly and monthly kline points for Shanghai stock`() = runBlocking {
        listOf(KLinePeriod.DAY, KLinePeriod.WEEK, KLinePeriod.MONTH).forEach { period ->
            val points = provider.getKLine("600004", period)

            assertTrue(points.isNotEmpty(), "$period should return kline points")
            assertTrue(points.last().close > 0.0, "$period should include close price")
        }
    }

    @Test
    fun `gets intraday points for Shanghai stock after market close`() = runBlocking {
        val points = provider.getIntraday("600004")

        assertTrue(points.isNotEmpty())
        assertTrue(points.first().time.contains(":"))
        assertTrue(points.last().price > 0.0)
    }

    @Test
    fun `parses Tencent intraday cumulative volume as minute volume`() {
        val points = TencentIntradayParser.parseRows(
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
        val points = EastMoneyIntradayParser.parseRows(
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
        assertTrue(details.first().price > 0.0)
        assertTrue(details.first().volume > 0L)
    }

    @Test
    fun `parses latest trade details from continuous trading rows only`() {
        val details = EastMoneyTradeDetailParser.parseLatest(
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
        assertTrue(details.all { EastMoneyTradeDetailParser.isAuctionTime(it.time) })
    }

    @Test
    fun `parses opening and closing auction trade details`() {
        val details = EastMoneyTradeDetailParser.parseAuction(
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
}
