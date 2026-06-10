package com.stockplugin.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.ui.JBColor
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBuilder
import com.stockplugin.chart.EChartsHtmlBuilder
import com.stockplugin.data.*
import com.stockplugin.service.StockQuoteService
import com.stockplugin.service.StockSettingsService
import kotlinx.coroutines.*
import java.awt.BorderLayout
import java.awt.CardLayout
import java.util.concurrent.atomic.AtomicLong
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities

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

    @Volatile private var currentSymbol: String? = null
    @Volatile private var hadError = false
    @Volatile private var hadPartialLoad = false
    @Volatile private var disposed = false
    @Volatile private var realtimeFingerprint: StockRealtimeUpdateFingerprint? = null
    private var loadJob: Job? = null
    private var realtimeJob: Job? = null
    private val requestSequence = AtomicLong(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        border = BorderFactory.createTitledBorder("图表")
        add(container, BorderLayout.CENTER)
        container.add(loadingLabel, "loading")
        container.add(errorLabel, "error")

        if (JBCefApp.isSupported()) {
            browser = StockChartBrowserFactory.createBrowser()
            container.add(browser!!.component, "browser")
            browser!!.loadHTML(StockChartPlaceholderHtml.selectStock)
            cardLayout.show(container, "browser")
        } else {
            cardLayout.show(container, "error")
        }
    }

    fun loadCharts(symbol: String, name: String, previousClose: Double = 0.0, forceRefresh: Boolean = false) {
        if (disposed) return
        if (!StockChartPanelLoadPolicy.shouldLoad(currentSymbol, symbol, hadError, hadPartialLoad, forceRefresh)) return
        val requestId = requestSequence.incrementAndGet()
        loadJob?.cancel()
        realtimeJob?.cancel()
        realtimeFingerprint = null
        currentSymbol = symbol
        hadError = false
        hadPartialLoad = false
        runOnEdt { cardLayout.show(container, "loading") }

        loadJob = scope.launch {
            try {
                val service = StockQuoteService.getInstance()
                val settings = StockSettingsService.getInstance()
                val snapshot = coroutineScope {
                    val intraday = async { service.getIntraday(symbol) }
                    val dayK = async { service.getKLine(symbol, KLinePeriod.DAY) }
                    val weekK = async { service.getKLine(symbol, KLinePeriod.WEEK) }
                    val monthK = async { service.getKLine(symbol, KLinePeriod.MONTH) }
                    val auctionDetails = async { service.getAuctionDetails(symbol) }
                    val tradeDetails = async { service.getTradeDetails(symbol, 60) }
                    StockChartDataSnapshot.fromResults(
                        intraday = intraday.await(),
                        dayK = dayK.await(),
                        weekK = weekK.await(),
                        monthK = monthK.await(),
                        auctionDetails = auctionDetails.await(),
                        tradeDetails = tradeDetails.await()
                    )
                }
                applyChartSnapshot(
                    requestId,
                    symbol,
                    name,
                    snapshot,
                    resolvePreviousClose(symbol, previousClose),
                    settings.redUpGreenDown
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ApplicationManager.getApplication().invokeLater {
                    if (!StockAsyncRequestPolicy.shouldApply(
                            requestId,
                            requestSequence.get(),
                            currentSymbol,
                            symbol,
                            disposed
                        )
                    ) return@invokeLater
                    hadError = true
                    errorLabel.text = "图表加载失败：${e.message}"
                    cardLayout.show(container, "error")
                }
            }
        }
    }

    private fun applyChartSnapshot(
        requestId: Long,
        symbol: String,
        name: String,
        snapshot: StockChartDataSnapshot,
        resolvedPreviousClose: Double,
        redUpGreenDown: Boolean
    ) {
        if (!StockAsyncRequestPolicy.shouldApply(
                requestId,
                requestSequence.get(),
                currentSymbol,
                symbol,
                disposed
            )
        ) return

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
            redUpGreenDown,
            warnings = snapshot.warnings
        )
        val nextRealtimeFingerprint = StockRealtimeUpdateFingerprint.from(
            snapshot.intraday,
            snapshot.tradeDetails,
            resolvedPreviousClose
        )

        ApplicationManager.getApplication().invokeLater {
            if (!StockAsyncRequestPolicy.shouldApply(
                    requestId,
                    requestSequence.get(),
                    currentSymbol,
                    symbol,
                    disposed
                )
            ) return@invokeLater
            try {
                browser?.loadHTML(html)
                hadPartialLoad = snapshot.warnings.isNotEmpty()
                realtimeFingerprint = nextRealtimeFingerprint
                if (browser != null) cardLayout.show(container, "browser")
                else cardLayout.show(container, "error")
            } catch (_: Exception) {
                hadError = true
                hadPartialLoad = false
                errorLabel.text = "图表渲染失败"
                cardLayout.show(container, "error")
            }
        }
    }

    fun refreshRealtime(symbol: String, name: String, previousClose: Double = 0.0) {
        if (disposed) return
        if (StockChartRealtimeRefreshPolicy.shouldSkipRealtime(browserAvailable = browser != null)) return
        if (StockChartRealtimeRefreshPolicy.shouldLoadFullChart(
                currentSymbol = currentSymbol,
                requestedSymbol = symbol,
                hadError = hadError
            )
        ) {
            loadCharts(symbol, name, previousClose, forceRefresh = currentSymbol == symbol)
            return
        }
        if (loadJob?.isActive == true || realtimeJob?.isActive == true) return
        val requestId = requestSequence.get()

        realtimeJob = scope.launch {
            try {
                val service = StockQuoteService.getInstance()
                val (intradayResult, tradeDetailsResult, resolvedPreviousClose) = coroutineScope {
                    val intraday = async { service.getIntraday(symbol) }
                    val tradeDetails = async { service.getTradeDetails(symbol, 60) }
                    val resolvedPreviousClose = async { resolvePreviousClose(symbol, previousClose) }
                    Triple(intraday.await(), tradeDetails.await(), resolvedPreviousClose.await())
                }
                if (!StockRealtimeUpdateResultPolicy.shouldBuildScript(intradayResult, tradeDetailsResult)) {
                    intradayResult.exceptionOrNull()?.let { logger.warn("Realtime intraday data failed for $symbol", it) }
                    tradeDetailsResult.exceptionOrNull()?.let { logger.warn("Realtime trade details failed for $symbol", it) }
                    return@launch
                }
                val intraday = intradayResult.getOrThrow()
                val tradeDetails = tradeDetailsResult.getOrThrow()
                val nextFingerprint = StockRealtimeUpdateFingerprint.from(intraday, tradeDetails, resolvedPreviousClose)
                if (!StockRealtimeUpdatePolicy.shouldUpdate(realtimeFingerprint, nextFingerprint)) return@launch
                val script = EChartsHtmlBuilder.buildRealtimeUpdateScript(intraday, tradeDetails, resolvedPreviousClose)

                ApplicationManager.getApplication().invokeLater {
                    if (!StockAsyncRequestPolicy.shouldApply(
                            requestId,
                            requestSequence.get(),
                            currentSymbol,
                            symbol,
                            disposed
                        )
                    ) return@invokeLater
                    try {
                        browser?.cefBrowser?.executeJavaScript(script, "about:blank", 0)
                        realtimeFingerprint = nextFingerprint
                    } catch (e: Exception) {
                        logger.warn("Realtime chart update failed for $symbol", e)
                    }
                }
            } catch (e: CancellationException) {
                throw e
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
        requestSequence.incrementAndGet()
        currentSymbol = null
        hadError = false
        hadPartialLoad = false
        realtimeFingerprint = null
        loadJob?.cancel()
        realtimeJob?.cancel()
        runOnEdt {
            browser?.loadHTML(StockChartPlaceholderHtml.selectStock)
        }
    }

    fun dispose() {
        disposed = true
        requestSequence.incrementAndGet()
        scope.cancel()
        runOnEdt { browser?.dispose() }
    }

    private fun runOnEdt(action: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            action()
        } else {
            ApplicationManager.getApplication().invokeLater(action)
        }
    }
}

internal object StockChartBrowserFactory {
    val creationOptions = StockChartBrowserCreationOptions(
        initialUrl = "about:blank",
        createImmediately = true
    )

    fun configureBuilder(builder: JBCefBrowserBuilder): JBCefBrowserBuilder {
        return builder
            .setUrl(creationOptions.initialUrl)
            .setCreateImmediately(creationOptions.createImmediately)
    }

    fun createBrowser(): JBCefBrowser {
        return configureBuilder(JBCefBrowser.createBuilder()).build()
    }
}

internal data class StockChartBrowserCreationOptions(
    val initialUrl: String,
    val createImmediately: Boolean
)

private object StockChartPlaceholderHtml {
    val selectStock: String = """
        <html>
        <body style="margin:0;background:#2b2b2b;color:#bbb;display:flex;align-items:center;justify-content:center;height:100%;font-family:-apple-system,sans-serif;">
        <div>选择一只股票查看图表</div>
        </body>
        </html>
    """.trimIndent()
}

internal object StockChartPanelLoadPolicy {
    fun shouldLoad(
        currentSymbol: String?,
        nextSymbol: String,
        hadError: Boolean,
        hadPartialLoad: Boolean,
        forceRefresh: Boolean
    ): Boolean {
        return forceRefresh || hadError || hadPartialLoad || currentSymbol != nextSymbol
    }
}

internal object StockChartRealtimeRefreshPolicy {
    fun shouldSkipRealtime(browserAvailable: Boolean): Boolean {
        return !browserAvailable
    }

    fun shouldLoadFullChart(
        currentSymbol: String?,
        requestedSymbol: String,
        hadError: Boolean
    ): Boolean {
        return currentSymbol != requestedSymbol || hadError
    }
}

internal object StockAsyncRequestPolicy {
    fun shouldApply(
        requestId: Long,
        latestRequestId: Long,
        currentSymbol: String?,
        requestedSymbol: String,
        disposed: Boolean = false
    ): Boolean {
        return !disposed && requestId == latestRequestId && currentSymbol == requestedSymbol
    }
}

internal data class StockRealtimeUpdateFingerprint(
    val intraday: List<IntradayPoint>,
    val tradeDetails: List<TradeDetail>,
    val previousClose: Double
) {
    companion object {
        fun from(
            intraday: List<IntradayPoint>,
            tradeDetails: List<TradeDetail>,
            previousClose: Double
        ): StockRealtimeUpdateFingerprint {
            return StockRealtimeUpdateFingerprint(
                intraday = intraday.toList(),
                tradeDetails = tradeDetails.toList(),
                previousClose = previousClose
            )
        }
    }
}

internal object StockRealtimeUpdatePolicy {
    fun shouldUpdate(
        previous: StockRealtimeUpdateFingerprint?,
        next: StockRealtimeUpdateFingerprint
    ): Boolean {
        return previous == null || previous != next
    }
}

internal object StockRealtimeUpdateResultPolicy {
    fun shouldBuildScript(
        intraday: Result<List<IntradayPoint>>,
        tradeDetails: Result<List<TradeDetail>>
    ): Boolean {
        return intraday.isSuccess && tradeDetails.isSuccess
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
