package com.stockplugin.ui

import com.stockplugin.data.StockQuote
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

class WatchlistTableTest {

    @Test
    fun `keeps selected symbol after quotes refresh`() = runInEdt {
        val table = WatchlistTable()
        table.updateQuotes(listOf(quote("600004"), quote("000001")))
        table.setRowSelectionInterval(0, 0)

        table.updateQuotes(listOf(quote("600004"), quote("000001")))

        assertEquals("600004", table.getSelectedSymbol())
    }

    private fun quote(symbol: String): StockQuote {
        return StockQuote(
            symbol = symbol,
            name = symbol,
            price = 1.0,
            change = 0.0,
            changePercent = 0.0,
            open = 1.0,
            high = 1.0,
            low = 1.0,
            previousClose = 1.0,
            volume = 0L,
            amount = 0.0,
            updatedAt = "2026-05-26 16:00:00"
        )
    }

    private fun runInEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            block()
        } else {
            SwingUtilities.invokeAndWait(block)
        }
    }
}
