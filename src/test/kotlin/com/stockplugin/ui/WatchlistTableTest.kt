package com.stockplugin.ui

import com.stockplugin.data.StockQuote
import javax.swing.SwingUtilities
import javax.swing.event.TableModelEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WatchlistTableTest {

    @Test
    fun `keeps selected symbol after quotes refresh`() = runInEdt {
        val table = WatchlistTable(redUpGreenDownProvider = { true })
        table.updateQuotes(listOf(quote("600004"), quote("000001")))
        table.setRowSelectionInterval(0, 0)

        table.updateQuotes(listOf(quote("600004"), quote("000001")))

        assertEquals("600004", table.getSelectedSymbol())
    }

    @Test
    fun `selects nearest remaining row when selected symbol disappears after refresh`() = runInEdt {
        val table = WatchlistTable(redUpGreenDownProvider = { true })
        table.updateQuotes(listOf(quote("600004"), quote("000001"), quote("300750")))
        table.selectSymbol("000001")

        table.updateQuotes(listOf(quote("600004"), quote("300750")))

        assertEquals("300750", table.getSelectedSymbol())
    }

    @Test
    fun `model reports unchanged quotes without replacing data`() {
        val model = WatchlistTableModel(redUpGreenDownProvider = { true })
        val quotes = listOf(quote("600004"))

        assertTrue(model.replaceQuotes(quotes))
        assertFalse(model.replaceQuotes(quotes))
    }

    @Test
    fun `model preformats change cells without exposing raw strings`() {
        val model = WatchlistTableModel(redUpGreenDownProvider = { true })

        model.replaceQuotes(
            listOf(
                quote(
                    symbol = "600004",
                    price = 8.31,
                    change = 0.12,
                    changePercent = 1.46
                )
            )
        )

        val changeCell = model.getValueAt(0, 3)
        val percentCell = model.getValueAt(0, 4)

        assertEquals("+0.12", changeCell.toString())
        assertEquals("+1.46%", percentCell.toString())
        assertFalse(changeCell is String)
        assertFalse(percentCell is String)
    }

    @Test
    fun `model rebuilds formatted rows when color mode changes`() {
        var redUpGreenDown = true
        val model = WatchlistTableModel(redUpGreenDownProvider = { redUpGreenDown })
        val quotes = listOf(quote("600004"))

        assertTrue(model.replaceQuotes(quotes))
        assertFalse(model.replaceQuotes(quotes))
        redUpGreenDown = false

        assertTrue(model.replaceQuotes(quotes))
    }

    @Test
    fun `model colors change amount and percent independently`() {
        val model = WatchlistTableModel(redUpGreenDownProvider = { true })

        model.replaceQuotes(listOf(quote("600004", change = 0.0, changePercent = 1.46)))

        val changeCell = model.getValueAt(0, 3) as WatchlistChangeCell
        val percentCell = model.getValueAt(0, 4) as WatchlistChangeCell

        assertEquals(java.awt.Color.GRAY, changeCell.foreground)
        assertEquals(java.awt.Color(0xEF, 0x53, 0x50), percentCell.foreground)
    }

    @Test
    fun `table skips duplicate repaint unless forced`() = runInEdt {
        val table = WatchlistTable(redUpGreenDownProvider = { true })
        val quotes = listOf(quote("600004"))
        var events = 0
        table.model.addTableModelListener { event ->
            if (event.type == TableModelEvent.UPDATE) events++
        }

        table.updateQuotes(quotes)
        table.updateQuotes(quotes)
        table.updateQuotes(quotes, forceRepaint = true)

        assertEquals(2, events)
    }

    private fun quote(
        symbol: String,
        price: Double = 1.0,
        change: Double = 0.0,
        changePercent: Double = 0.0
    ): StockQuote {
        return StockQuote(
            symbol = symbol,
            name = symbol,
            price = price,
            change = change,
            changePercent = changePercent,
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
