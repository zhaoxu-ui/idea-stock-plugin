package com.stockplugin.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.ui.JBColor
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.stockplugin.chart.EChartsHtmlBuilder
import com.stockplugin.data.*
import com.stockplugin.service.StockQuoteService
import com.stockplugin.service.StockSettingsService
import kotlinx.coroutines.*
import java.awt.BorderLayout
import java.awt.CardLayout
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel

class StockChartPanel : JPanel(BorderLayout()) {

    private var browser: JBCefBrowser? = null
    private val cardLayout = CardLayout()
    private val container = JPanel(cardLayout)
    private val errorLabel = JLabel("图表加载失败：JCEF 不可用", JLabel.CENTER).apply {
        foreground = JBColor.GRAY
    }
    private val loadingLabel = JLabel("加载中...", JLabel.CENTER).apply {
        foreground = JBColor.GRAY
    }

    private var currentSymbol: String? = null
    private var hadError = false
    private var loadJob: Job? = null
    private var realtimeJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        border = BorderFactory.createTitledBorder("图表")
        add(container, BorderLayout.CENTER)
        container.add(loadingLabel, "loading")
        container.add(errorLabel, "error")

        if (JBCefApp.isSupported()) {
            browser = JBCefBrowser()
            container.add(browser!!.component, "browser")
            cardLayout.show(container, "browser")
        } else {
            cardLayout.show(container, "error")
        }
    }

    fun loadCharts(symbol: String, name: String, previousClose: Double = 0.0, forceRefresh: Boolean = false) {
        if (!StockChartPanelLoadPolicy.shouldLoad(currentSymbol, symbol, hadError, forceRefresh)) return
        if (loadJob?.isActive == true) return
        currentSymbol = symbol
        hadError = false
        cardLayout.show(container, "loading")

        loadJob = scope.launch {
            try {
                val service = StockQuoteService.getInstance()
                val intraday = service.getIntraday(symbol).getOrDefault(emptyList())
                val dayK = service.getKLine(symbol, KLinePeriod.DAY).getOrDefault(emptyList())
                val weekK = service.getKLine(symbol, KLinePeriod.WEEK).getOrDefault(emptyList())
                val monthK = service.getKLine(symbol, KLinePeriod.MONTH).getOrDefault(emptyList())
                val auctionDetails = service.getAuctionDetails(symbol).getOrDefault(emptyList())
                val tradeDetails = service.getTradeDetails(symbol, 60).getOrDefault(emptyList())
                val resolvedPreviousClose = resolvePreviousClose(symbol, previousClose)

                val settings = StockSettingsService.getInstance()
                val html = EChartsHtmlBuilder.buildChartHtml(
                    symbol, name, intraday, dayK, weekK, monthK, auctionDetails, tradeDetails, resolvedPreviousClose, settings.redUpGreenDown
                )

                ApplicationManager.getApplication().invokeLater {
                    try {
                        browser?.loadHTML(html)
                        if (browser != null) cardLayout.show(container, "browser")
                        else cardLayout.show(container, "error")
                    } catch (_: Exception) {
                        hadError = true
                        errorLabel.text = "图表渲染失败"
                        cardLayout.show(container, "error")
                    }
                }
            } catch (e: Exception) {
                hadError = true
                ApplicationManager.getApplication().invokeLater {
                    errorLabel.text = "图表加载失败：${e.message}"
                    cardLayout.show(container, "error")
                }
            }
        }
    }

    fun refreshRealtime(symbol: String, name: String, previousClose: Double = 0.0) {
        if (browser == null || currentSymbol != symbol || hadError) {
            loadCharts(symbol, name, previousClose)
            return
        }
        if (loadJob?.isActive == true || realtimeJob?.isActive == true) return

        realtimeJob = scope.launch {
            try {
                val service = StockQuoteService.getInstance()
                val intraday = service.getIntraday(symbol).getOrDefault(emptyList())
                val tradeDetails = service.getTradeDetails(symbol, 60).getOrDefault(emptyList())
                val resolvedPreviousClose = resolvePreviousClose(symbol, previousClose)
                val script = EChartsHtmlBuilder.buildRealtimeUpdateScript(intraday, tradeDetails, resolvedPreviousClose)

                ApplicationManager.getApplication().invokeLater {
                    try {
                        browser?.cefBrowser?.executeJavaScript(script, "about:blank", 0)
                    } catch (e: Exception) {
                        println("[StockPlugin] realtime chart update failed: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                println("[StockPlugin] realtime chart data failed: ${e.message}")
            }
        }
    }

    private suspend fun resolvePreviousClose(symbol: String, previousClose: Double): Double {
        if (previousClose > 0.0) return previousClose
        return StockQuoteService.getInstance().getQuote(symbol).getOrNull()?.previousClose ?: 0.0
    }

    fun clearChart() {
        currentSymbol = null
        hadError = false
        loadJob?.cancel()
        realtimeJob?.cancel()
        browser?.loadHTML("<html><body style='background:#2b2b2b;color:#bbb;display:flex;align-items:center;justify-content:center;height:100%'><div>选择一只股票查看图表</div></body></html>")
    }

    fun dispose() {
        scope.cancel()
        browser?.dispose()
    }
}

internal object StockChartPanelLoadPolicy {
    fun shouldLoad(
        currentSymbol: String?,
        nextSymbol: String,
        hadError: Boolean,
        forceRefresh: Boolean
    ): Boolean {
        return forceRefresh || hadError || currentSymbol != nextSymbol
    }
}
