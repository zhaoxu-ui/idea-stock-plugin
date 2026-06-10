package com.stockplugin.ui

import com.stockplugin.data.StockQuote
import com.stockplugin.service.StockSettingsService
import java.awt.BorderLayout
import java.awt.Color
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel

class StockDetailPanel : JPanel(BorderLayout()) {

    private val priceLabel = JLabel("--")
    private val changeLabel = JLabel("--")
    private val fields = mutableMapOf<String, JLabel>()

    init {
        border = BorderFactory.createTitledBorder("股票详情")
        buildUI()
    }

    private fun buildUI() {
        val header = JPanel(FlowLayout(FlowLayout.LEFT, 10, 5))
        priceLabel.font = priceLabel.font.deriveFont(Font.BOLD, 22f)
        changeLabel.font = changeLabel.font.deriveFont(Font.PLAIN, 14f)
        header.add(priceLabel)
        header.add(changeLabel)
        add(header, BorderLayout.NORTH)

        val grid = JPanel(GridBagLayout())
        val gbc = GridBagConstraints()
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.insets = Insets(3, 8, 3, 8)

        val fieldDefs = listOf(
            "开盘价" to "open", "最高价" to "high", "最低价" to "low",
            "昨收价" to "previousClose", "成交量" to "volume", "成交额" to "amount",
            "涨跌幅" to "changePercent", "更新时间" to "updatedAt"
        )

        gbc.gridy = 0
        for ((i, pair) in fieldDefs.withIndex()) {
            gbc.gridx = (i % 4) * 2
            gbc.weightx = 0.0
            val nameLabel = JLabel(pair.first + ":").apply { foreground = Color.GRAY }
            grid.add(nameLabel, gbc)

            gbc.gridx = (i % 4) * 2 + 1
            gbc.weightx = 1.0
            val valueLabel = JLabel("--")
            fields[pair.second] = valueLabel
            grid.add(valueLabel, gbc)

            if (i % 4 == 3) gbc.gridy++
        }

        add(grid, BorderLayout.CENTER)
    }

    fun updateQuote(quote: StockQuote?) {
        if (quote == null) {
            priceLabel.text = "--"
            priceLabel.foreground = Color.GRAY
            changeLabel.text = "--"
            changeLabel.foreground = Color.GRAY
            fields.values.forEach { it.text = "--" }
            return
        }

        val settings = StockSettingsService.getInstance()
        val upColor = if (settings.redUpGreenDown) Color(0xEF, 0x53, 0x50) else Color(0x26, 0xA6, 0x9A)
        val downColor = if (settings.redUpGreenDown) Color(0x26, 0xA6, 0x9A) else Color(0xEF, 0x53, 0x50)

        priceLabel.text = String.format("%.2f", quote.price)
        priceLabel.foreground = when {
            quote.change > 0 -> upColor
            quote.change < 0 -> downColor
            else -> Color.GRAY
        }

        changeLabel.text = String.format("%+.2f (%+.2f%%)", quote.change, quote.changePercent)
        changeLabel.foreground = priceLabel.foreground

        fields["open"]?.text = String.format("%.2f", quote.open)
        fields["high"]?.text = String.format("%.2f", quote.high)
        fields["low"]?.text = String.format("%.2f", quote.low)
        fields["previousClose"]?.text = String.format("%.2f", quote.previousClose)
        fields["volume"]?.text = formatNumber(quote.volume)
        fields["amount"]?.text = formatNumber(quote.amount.toLong())
        fields["changePercent"]?.text = String.format("%+.2f%%", quote.changePercent)
        fields["updatedAt"]?.text = if (quote.updatedAt.length >= 19) quote.updatedAt.substring(0, 19) else quote.updatedAt
    }

    private fun formatNumber(n: Long): String {
        return when {
            n >= 100_000_000 -> String.format("%.2f亿", n / 100_000_000.0)
            n >= 10_000 -> String.format("%.2f万", n / 10_000.0)
            else -> n.toString()
        }
    }
}
