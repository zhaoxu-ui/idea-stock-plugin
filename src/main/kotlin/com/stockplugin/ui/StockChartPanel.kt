package com.stockplugin.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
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
    private val logger = Logger.getInstance(StockChartPanel::class.java)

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
                val snapshot = StockChartDataSnapshot.fromResults(
                    intraday = service.getIntraday(symbol),
                    dayK = service.getKLine(symbol, KLinePeriod.DAY),
                    weekK = service.getKLine(symbol, KLinePeriod.WEEK),
                    monthK = service.getKLine(symbol, KLinePeriod.MONTH),
                    auctionDetails = service.getAuctionDetails(symbol),
                    tradeDetails = service.getTradeDetails(symbol, 60)
                )
                val resolvedPreviousClose = resolvePreviousClose(symbol, previousClose)

                val settings = StockSettingsService.getInstance()
                val html = EChartsHtmlBuilder.buildChartHtml(
                    symbol,
                    name,
                    snapshot.intraday,
                    snapshot.dayK,
                    snapshot.weekK,
                    snapshot.monthK,
                    snapshot.auctionDetails,
                    snapshot.tradeDetails,
                    resolvedPreviousClose,
                    settings.redUpGreenDown,
                    warnings = snapshot.warnings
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
                        logger.warn("Realtime chart update failed for $symbol", e)
                    }
                }
            } catch (e: Exception) {
                logger.warn("Realtime chart data failed for $symbol", e)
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

internal data class StockChartDataSnapshot(
    val intraday: List<IntradayPoint>,
    val dayK: List<KLinePoint>,
    val weekK: List<KLinePoint>,
    val monthK: List<KLinePoint>,
    val auctionDetails: List<TradeDetail>,
    val tradeDetails: List<TradeDetail>,
    val warnings: List<String>
) {
    companion object {
        fun fromResults(
            intraday: Result<List<IntradayPoint>>,
            dayK: Result<List<KLinePoint>>,
            weekK: Result<List<KLinePoint>>,
            monthK: Result<List<KLinePoint>>,
            auctionDetails: Result<List<TradeDetail>>,
            tradeDetails: Result<List<TradeDetail>>
        ): StockChartDataSnapshot {
            val warnings = mutableListOf<String>()
            return StockChartDataSnapshot(
                intraday = intraday.valueOrWarning("分时", warnings),
                dayK = dayK.valueOrWarning("日K", warnings),
                weekK = weekK.valueOrWarning("周K", warnings),
                monthK = monthK.valueOrWarning("月K", warnings),
                auctionDetails = auctionDetails.valueOrWarning("集合竞价", warnings),
                tradeDetails = tradeDetails.valueOrWarning("成交明细", warnings),
                warnings = warnings
            )
        }

        private fun <T> Result<List<T>>.valueOrWarning(label: String, warnings: MutableList<String>): List<T> {
            return getOrElse {
                warnings.add("${label}加载失败：${it.message ?: it::class.java.simpleName}")
                emptyList()
            }
        }
    }
}
