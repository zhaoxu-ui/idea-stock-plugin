package com.stockplugin.ui

import com.intellij.ui.table.JBTable
import com.stockplugin.data.StockQuote
import com.stockplugin.service.StockSettingsService
import java.awt.Component
import java.awt.Font
import javax.swing.JLabel
import javax.swing.JTable
import javax.swing.ListSelectionModel
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

class WatchlistTable : JBTable(WatchlistTableModel()) {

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

    fun updateQuotes(quotes: List<StockQuote>) {
        val selectedSymbol = getSelectedSymbol()
        model.quotes = quotes
        model.fireTableDataChanged()
        if (selectedSymbol != null) {
            selectSymbol(selectedSymbol)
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

    private fun selectedModelRow(): Int {
        val row = selectedRow
        return if (row >= 0) convertRowIndexToModel(row) else -1
    }
}

class WatchlistTableModel : AbstractTableModel() {
    var quotes: List<StockQuote> = emptyList()

    private val columns = arrayOf("代码", "名称", "当前价", "涨跌额", "涨跌幅", "更新时间")

    override fun getRowCount(): Int = quotes.size
    override fun getColumnCount(): Int = columns.size
    override fun getColumnName(column: Int): String = columns[column]

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val q = quotes[rowIndex]
        return when (columnIndex) {
            0 -> q.symbol
            1 -> q.name
            2 -> String.format("%.2f", q.price)
            3 -> String.format("%+.2f", q.change)
            4 -> String.format("%+.2f%%", q.changePercent)
            5 -> if (q.updatedAt.length > 11) q.updatedAt.substring(11, minOf(19, q.updatedAt.length)) else q.updatedAt
            else -> ""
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

        val settings = StockSettingsService.getInstance()
        val text = value?.toString() ?: ""
        val numValue = text.replace("[+%]".toRegex(), "").toDoubleOrNull() ?: 0.0

        when {
            numValue > 0 -> label.foreground = if (settings.redUpGreenDown) java.awt.Color(0xEF, 0x53, 0x50) else java.awt.Color(0x26, 0xA6, 0x9A)
            numValue < 0 -> label.foreground = if (settings.redUpGreenDown) java.awt.Color(0x26, 0xA6, 0x9A) else java.awt.Color(0xEF, 0x53, 0x50)
            else -> label.foreground = java.awt.Color.GRAY
        }

        return label
    }
}
