package com.stockplugin.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class WatchlistServiceTest {

    @Test
    fun `normalizes and deduplicates persisted symbols on load`() {
        val service = WatchlistService()

        service.loadState(WatchlistService.State(listOf(" aapl ", "AAPL", "", "600004")))

        assertEquals(listOf("AAPL", "600004"), service.watchlist)
        assertFalse(service.addSymbol("aapl"))
    }

    @Test
    fun `deduplicates EastMoney A-share quote ids with plain stock codes`() {
        val service = WatchlistService()

        service.loadState(WatchlistService.State(listOf("1.600004", "600004", "0.000001")))

        assertEquals(listOf("600004", "000001"), service.watchlist)
        assertFalse(service.addSymbol("1.600004"))
    }

    @Test
    fun `preserves EastMoney index quote ids on load`() {
        val service = WatchlistService()

        service.loadState(WatchlistService.State(listOf("1.000001", "0.399006", "1.600004")))

        assertEquals(listOf("1.000001", "0.399006", "600004"), service.watchlist)
        assertFalse(service.addSymbol("1.000001"))
    }

    @Test
    fun `caps persisted watchlist and rejects additions beyond the cap`() {
        val service = WatchlistService()
        val symbols = (0 until 205).map { "8${it.toString().padStart(5, '0')}" }

        service.loadState(WatchlistService.State(symbols))

        assertEquals(200, service.watchlist.size)
        assertFalse(service.addSymbol("899999"))
        assertEquals(200, service.watchlist.size)
    }

    @Test
    fun `removes normalized symbols from legacy lowercase watchlist`() {
        val service = WatchlistService()
        service.loadState(WatchlistService.State(listOf("aapl", "600004")))

        service.removeSymbol("AAPL")

        assertEquals(listOf("600004"), service.watchlist)
    }
}
