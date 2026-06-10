package com.stockplugin.ui

import com.intellij.ui.table.JBTable
import com.stockplugin.data.StockQuote
import com.stockplugin.service.StockSettingsService
import java.awt.Color
import java.awt.Component
import java.awt.Font
import javax.swing.JLabel
import javax.swing.JTable
import javax.swing.ListSelectionModel
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

class WatchlistTable(
    redUpGreenDownProvider: () -> Boolean = { StockSettingsService.getInstance().redUpGreenDown }
) : JBTable(WatchlistTableModel(redUpGreenDownProvider)) {

    private val model = getModel() as WatchlistTableModel

    var onStockSelected: ((String) -> Unit)? = null

    init {
        selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
        rowSelectionAllowed = true
        setRowHeight(28)

        columnModel.getColumn(0).preferredWidth = 70
        columnModel.getColumn(1).preferredWidth = 90
        columnModel.getColumn(2).preferredWidth = 70
        columnModel.getColumn(3).preferredWidth = 60
        columnModel.getColumn(4).preferredWidth = 60
        columnModel.getColumn(5).preferredWidth = 70

        columnModel.getColumn(3).cellRenderer = ChangeCellRenderer()
        columnModel.getColumn(4).cellRenderer = ChangeCellRenderer()

        selectionModel.addListSelectionListener {
            if (!it.valueIsAdjusting) {
                val modelRow = selectedModelRow()
                if (modelRow >= 0 && modelRow < model.quotes.size) {
                    onStockSelected?.invoke(model.quotes[modelRow].symbol)
                }
            }
        }
    }

    fun updateQuotes(quotes: List<StockQuote>, forceRepaint: Boolean = false) {
        val selectedSymbol = getSelectedSymbol()
        val selectedRow = selectedModelRow()
        val changed = model.replaceQuotes(quotes)
        if (!changed && !forceRepaint) return
        model.fireTableDataChanged()
        if (selectedSymbol != null) {
            selectSymbol(selectedSymbol)
            if (getSelectedSymbol() == null && model.quotes.isNotEmpty()) {
                selectModelRow(selectedRow.coerceIn(0, model.quotes.lastIndex))
            }
        }
    }

    fun getSelectedSymbol(): String? {
        val modelRow = selectedModelRow()
        return if (modelRow >= 0 && modelRow < model.quotes.size) model.quotes[modelRow].symbol else null
    }

    fun selectSymbol(symbol: String) {
        val modelRow = model.quotes.indexOfFirst { it.symbol == symbol }
        if (modelRow < 0) {
            clearSelection()
            return
        }
        val viewRow = convertRowIndexToView(modelRow)
        if (viewRow >= 0) {
            selectionModel.setSelectionInterval(viewRow, viewRow)
        }
    }

    private fun selectModelRow(modelRow: Int) {
        if (modelRow < 0 || modelRow >= model.quotes.size) return
        val viewRow = convertRowIndexToView(modelRow)
        if (viewRow >= 0) {
            selectionModel.setSelectionInterval(viewRow, viewRow)
        }
    }

    private fun selectedModelRow(): Int {
        val row = selectedRow
        return if (row >= 0) convertRowIndexToModel(row) else -1
    }
}

class WatchlistTableModel(
    private val redUpGreenDownProvider: () -> Boolean = { StockSettingsService.getInstance().redUpGreenDown }
) : AbstractTableModel() {
    var quotes: List<StockQuote> = emptyList()
        private set

    private var rows: List<WatchlistRow> = emptyList()
    private var redUpGreenDown: Boolean? = null
    private val columns = arrayOf("代码", "名称", "当前价", "涨跌额", "涨跌幅", "更新时间")

    fun replaceQuotes(nextQuotes: List<StockQuote>): Boolean {
        val nextRedUpGreenDown = redUpGreenDownProvider()
        if (quotes == nextQuotes && redUpGreenDown == nextRedUpGreenDown) return false
        quotes = nextQuotes
        rows = nextQuotes.map { WatchlistRow.from(it, nextRedUpGreenDown) }
        redUpGreenDown = nextRedUpGreenDown
        return true
    }

    override fun getRowCount(): Int = rows.size
    override fun getColumnCount(): Int = columns.size
    override fun getColumnName(column: Int): String = columns[column]

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val row = rows[rowIndex]
        return when (columnIndex) {
            0 -> row.symbol
            1 -> row.name
            2 -> row.price
            3 -> row.change
            4 -> row.changePercent
            5 -> row.updatedAt
            else -> ""
        }
    }
}

internal data class WatchlistChangeCell(
    val text: String,
    val foreground: Color
) {
    override fun toString(): String = text
}

private data class WatchlistRow(
    val symbol: String,
    val name: String,
    val price: String,
    val change: WatchlistChangeCell,
    val changePercent: WatchlistChangeCell,
    val updatedAt: String
) {
    companion object {
        fun from(quote: StockQuote, redUpGreenDown: Boolean): WatchlistRow {
            return WatchlistRow(
                symbol = quote.symbol,
                name = quote.name,
                price = String.format("%.2f", quote.price),
                change = WatchlistChangeCell(
                    String.format("%+.2f", quote.change),
                    trendColor(quote.change, redUpGreenDown)
                ),
                changePercent = WatchlistChangeCell(
                    String.format("%+.2f%%", quote.changePercent),
                    trendColor(quote.changePercent, redUpGreenDown)
                ),
                updatedAt = if (quote.updatedAt.length > 11) {
                    quote.updatedAt.substring(11, minOf(19, quote.updatedAt.length))
                } else {
                    quote.updatedAt
                }
            )
        }

        private fun trendColor(value: Double, redUpGreenDown: Boolean): Color {
            return when {
                value > 0 -> if (redUpGreenDown) UP_COLOR else DOWN_COLOR
                value < 0 -> if (redUpGreenDown) DOWN_COLOR else UP_COLOR
                else -> Color.GRAY
            }
        }
    }
}

class ChangeCellRenderer : DefaultTableCellRenderer() {
    override fun getTableCellRendererComponent(
        table: JTable?, value: Any?, isSelected: Boolean, hasFocus: Boolean, row: Int, column: Int
    ): Component {
        val label = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column) as JLabel
        label.horizontalAlignment = JLabel.RIGHT
        label.font = label.font.deriveFont(Font.PLAIN)

        if (value is WatchlistChangeCell) {
            label.text = value.text
            label.foreground = value.foreground
        }

        return label
    }
}

private val UP_COLOR = Color(0xEF, 0x53, 0x50)
private val DOWN_COLOR = Color(0x26, 0xA6, 0x9A)
