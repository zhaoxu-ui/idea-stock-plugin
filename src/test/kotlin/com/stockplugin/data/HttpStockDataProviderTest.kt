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
    fun `gets latest trade details for Shanghai stock`() = runBlocking {
        val details = provider.getTradeDetails("600004", 20)

        assertTrue(details.isNotEmpty())
        assertTrue(details.first().time.contains(":"))
        assertTrue(details.first().price > 0.0)
        assertTrue(details.first().volume > 0L)
    }

    @Test
    fun `gets auction trade details for Shanghai stock`() = runBlocking {
        val details = provider.getAuctionDetails("600004")

        assertTrue(details.isNotEmpty())
        assertTrue(details.all { it.time >= "09:15:00" && it.time < "09:25:00" })
    }
}
