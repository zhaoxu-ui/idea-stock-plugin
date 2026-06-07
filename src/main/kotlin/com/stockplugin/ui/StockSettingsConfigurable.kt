package com.stockplugin.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.stockplugin.service.StockRefreshScheduler
import com.stockplugin.service.StockSettingsListener
import com.stockplugin.service.StockSettingsService
import java.awt.*
import javax.swing.*

class StockSettingsConfigurable : Configurable {

    private val settings = StockSettingsService.getInstance()

    private val marketCombo = ComboBox(arrayOf("A-SHARE", "US", "HK"))
    private val autoRefreshCheck = JBCheckBox("启用自动刷新")
    private val refreshIntervalField = JBTextField()
    private val redUpCheck = JBCheckBox("红涨绿跌（中国习惯）")
    private val baseUrlField = JBTextField()
    private val timeoutField = JBTextField()
    private val useMockCheck = JBCheckBox("使用 Mock 数据源")
    private val proxyHostField = JBTextField()
    private val proxyPortField = JBTextField()

    override fun getDisplayName(): String = "Stock Quote Settings"

    override fun createComponent(): JComponent {
        val panel = JPanel(GridBagLayout())
        val gbc = GridBagConstraints()
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.insets = Insets(4, 8, 4, 8)
        gbc.weightx = 1.0

        var row = 0

        fun addRow(label: String, component: JComponent, fullRow: Boolean = false) {
            gbc.gridx = 0
            gbc.gridy = row
            gbc.gridwidth = 1
            gbc.weightx = 0.0
            panel.add(JLabel(label), gbc)

            gbc.gridx = 1
            gbc.gridwidth = if (fullRow) 1 else 1
            gbc.weightx = 1.0
            panel.add(component, gbc)
            row++
        }

        fun addFullRow(component: JComponent) {
            gbc.gridx = 0
            gbc.gridy = row
            gbc.gridwidth = 2
            gbc.weightx = 1.0
            panel.add(component, gbc)
            row++
        }

        addRow("默认市场:", marketCombo)
        addFullRow(autoRefreshCheck)
        addRow("交易时段自动刷新间隔（秒）:", refreshIntervalField)
        refreshIntervalField.isEditable = false
        refreshIntervalField.toolTipText = "自动刷新仅在工作日 09:14-11:30、13:00-15:10 生效，固定每秒刷新；其他时间请手动刷新。"
        addFullRow(redUpCheck)
        addFullRow(useMockCheck)
        addRow("数据源 URL:", baseUrlField)
        addRow("请求超时（秒）:", timeoutField)
        addRow("代理地址:", proxyHostField)
        addRow("代理端口:", proxyPortField)
        addRow("插件作者:", JLabel("魏少杰"))

        reset()
        return panel
    }

    override fun isModified(): Boolean {
        return marketCombo.selectedItem != settings.defaultMarket ||
                autoRefreshCheck.isSelected != settings.autoRefresh ||
                settings.refreshIntervalSeconds != StockRefreshScheduler.TRADING_REFRESH_INTERVAL_SECONDS ||
                redUpCheck.isSelected != settings.redUpGreenDown ||
                useMockCheck.isSelected != settings.useMockData ||
                baseUrlField.text != settings.dataSourceBaseUrl ||
                timeoutField.text != settings.requestTimeoutSeconds.toString() ||
                proxyHostField.text != settings.proxyHost ||
                proxyPortField.text != settings.proxyPort.toString()
    }

    override fun apply() {
        val refreshInterval = StockRefreshScheduler.TRADING_REFRESH_INTERVAL_SECONDS

        settings.defaultMarket = marketCombo.selectedItem as? String ?: "A-SHARE"
        settings.autoRefresh = autoRefreshCheck.isSelected
        settings.refreshIntervalSeconds = refreshInterval
        refreshIntervalField.text = refreshInterval.toString()
        settings.redUpGreenDown = redUpCheck.isSelected
        settings.useMockData = useMockCheck.isSelected
        settings.dataSourceBaseUrl = baseUrlField.text.trim()
        settings.requestTimeoutSeconds = timeoutField.text.toIntOrNull() ?: 4
        settings.proxyHost = proxyHostField.text.trim()
        settings.proxyPort = proxyPortField.text.toIntOrNull() ?: 0

        ApplicationManager.getApplication()
            .messageBus
            .syncPublisher(StockSettingsListener.TOPIC)
            .settingsChanged()
    }

    override fun reset() {
        marketCombo.selectedItem = settings.defaultMarket
        autoRefreshCheck.isSelected = settings.autoRefresh
        refreshIntervalField.text = StockRefreshScheduler.TRADING_REFRESH_INTERVAL_SECONDS.toString()
        redUpCheck.isSelected = settings.redUpGreenDown
        useMockCheck.isSelected = settings.useMockData
        baseUrlField.text = settings.dataSourceBaseUrl
        timeoutField.text = settings.requestTimeoutSeconds.toString()
        proxyHostField.text = settings.proxyHost
        proxyPortField.text = settings.proxyPort.toString()
    }
}
