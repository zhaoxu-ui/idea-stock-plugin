package com.stockplugin.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.stockplugin.data.StockQuote
import com.stockplugin.data.StockSearchResult
import com.stockplugin.service.StockQuoteService
import com.stockplugin.service.StockRefreshScheduler
import com.stockplugin.service.StockSettingsListener
import com.stockplugin.service.StockSettingsService
import com.stockplugin.service.TradingSession
import com.stockplugin.service.WatchlistService
import kotlinx.coroutines.*
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import javax.swing.*

class StockToolWindowPanel(_project: Project) : JPanel(BorderLayout()) {

    private val logger = Logger.getInstance(StockToolWindowPanel::class.java)
    private val watchlistService = WatchlistService.getInstance()
    private val quoteService = StockQuoteService.getInstance()
    private val settingsService = StockSettingsService.getInstance()
    private val scheduler = StockRefreshScheduler()
    private val settingsConnection = ApplicationManager.getApplication().messageBus.connect()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val searchField = JBTextField().apply {
        emptyText.text = "搜索股票：代码、名称或拼音"
        preferredSize = Dimension(200, 30)
    }
    private val addButton = JButton("添加")
    private val removeButton = JButton("删除")
    private val refreshButton = JButton("刷新")

    private val watchlistTable = WatchlistTable()
    private val detailPanel = StockDetailPanel()
    private val chartPanel = StockChartPanel()
    private val newsPanel = StockNewsPanel()
    private val smartPanel = StockSmartPanel(
        project = _project,
        onSymbolSelected = { symbol -> watchlistTable.selectSymbol(symbol) }
    )
    private val contentTabs = JTabbedPane()

    private val quotes = mutableMapOf<String, StockQuote>()
    private val refreshRequests = StockRefreshRequestState()
    private val refreshFlags = StockToolWindowRefreshFlags()
    private val searchSuppression = StockSearchSuppressionState()
    @Volatile private var disposed = false

    // 搜索弹出框
    private val popupMenu = JPopupMenu().apply {
        isFocusable = false
    }
    private var searchJob: Job? = null

    init {
        buildUI()
        setupListeners()
        loadInitialData()
        startAutoRefresh()
    }

    private fun buildUI() {
        val toolBar = JPanel(FlowLayout(FlowLayout.LEFT, 4, 2))
        toolBar.add(searchField)
        toolBar.add(addButton)
        toolBar.add(removeButton)
        toolBar.add(refreshButton)
        add(toolBar, BorderLayout.NORTH)

        val splitPane = JSplitPane(JSplitPane.VERTICAL_SPLIT)
        splitPane.resizeWeight = 0.35
        splitPane.dividerLocation = 200

        val tableScroll = JBScrollPane(watchlistTable)
        splitPane.topComponent = tableScroll

        val bottomPanel = JPanel(BorderLayout())
        val detailScroll = JBScrollPane(detailPanel)
        val splitBottom = JSplitPane(JSplitPane.VERTICAL_SPLIT)
        splitBottom.resizeWeight = 0.3
        splitBottom.dividerLocation = 120
        splitBottom.topComponent = detailScroll
        contentTabs.addTab("图表", chartPanel)
        contentTabs.addTab("资讯", newsPanel)
        contentTabs.addTab("智能", smartPanel)
        splitBottom.bottomComponent = contentTabs
        bottomPanel.add(splitBottom, BorderLayout.CENTER)

        splitPane.bottomComponent = bottomPanel
        add(splitPane, BorderLayout.CENTER)
    }

    private fun setupListeners() {
        // 搜索框实时联想
        searchField.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = doSearch()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = doSearch()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = doSearch()
        })

        searchField.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) {
                    popupMenu.isVisible = false
                    addStock()
                } else if (e.keyCode == KeyEvent.VK_ESCAPE) {
                    popupMenu.isVisible = false
                }
            }
        })

        addButton.addActionListener {
            popupMenu.isVisible = false
            addStock()
        }
        removeButton.addActionListener { removeSelectedStock() }
        refreshButton.addActionListener { refreshAll(refreshNews = true) }

        watchlistTable.onStockSelected = { symbol ->
            val quote = quotes[symbol]
            detailPanel.updateQuote(quote)
            loadSelectedChart()
            refreshSelectedNews()
            smartPanel.setSelectedSymbol(symbol)
        }

        contentTabs.addChangeListener {
            when (contentTabs.selectedComponent) {
                chartPanel -> loadSelectedChart()
                newsPanel -> refreshSelectedNews()
                smartPanel -> refreshSmartPanel()
            }
        }

        scheduler.setRefreshCallback { refreshAll(queueIfBusy = false) }
        settingsConnection.subscribe(StockSettingsListener.TOPIC, object : StockSettingsListener {
            override fun settingsChanged() {
                if (disposed) return
                quoteService.invalidateMarketDataCaches()
                smartPanel.clearSignalCache()
                refreshFlags.requestSettingsRefresh()
                scheduler.restart()
                refreshAll(refreshNews = true)
            }
        })
    }

    private fun doSearch() {
        if (!searchSuppression.consumeShouldSearch()) return
        val keyword = searchField.text.trim()
        if (keyword.length < 1) {
            popupMenu.isVisible = false
            return
        }

        searchJob?.cancel()
        searchJob = scope.launch {
            delay(300) // 防抖 300ms
            val results = quoteService.search(keyword)
            if (disposed) return@launch

            ApplicationManager.getApplication().invokeLater {
                if (disposed) return@invokeLater
                if (
                    StockSearchPopupPolicy.shouldShowResults(
                        currentKeyword = searchField.text.trim(),
                        requestedKeyword = keyword,
                        resultCount = results.size,
                        anchorShowing = searchField.isShowing
                    )
                ) {
                    showSearchResults(results)
                } else {
                    popupMenu.isVisible = false
                }
            }
        }
    }

    private fun showSearchResults(results: List<StockSearchResult>) {
        popupMenu.removeAll()
        results.take(10).forEach { item ->
            val display = "${item.symbol} - ${item.name} (${item.market})"
            val menuItem = JMenuItem(display)
            menuItem.addActionListener {
                searchSuppression.suppressNext()
                searchField.text = item.symbol
                popupMenu.isVisible = false
                addStock(item.quoteId ?: item.symbol)
            }
            popupMenu.add(menuItem)
        }
        popupMenu.pack()
        popupMenu.show(searchField, 0, searchField.height)
        searchField.requestFocusInWindow()
    }

    private fun loadInitialData() {
        val symbols = watchlistService.watchlist
        if (symbols.isEmpty()) return
        refreshTable()
        if (TradingSession.isAutoRefreshTime()) {
            refreshAll()
        }
    }

    private fun addStock(symbolOverride: String? = null) {
        val symbol = (symbolOverride ?: searchField.text).trim().uppercase()
        if (symbol.isEmpty()) return

        scope.launch {
            val result = quoteService.getQuote(symbol)
            if (disposed) return@launch
            ApplicationManager.getApplication().invokeLater {
                if (disposed) return@invokeLater
                result.onSuccess {
                    val added = watchlistService.addSymbol(symbol)
                    if (StockAddResultPolicy.shouldClearSearchAfterAdd(added)) {
                        searchField.text = ""
                    }
                    if (StockAddResultPolicy.shouldRefreshAfterAdd(added)) {
                        refreshAll()
                    } else {
                        Messages.showInfoMessage(
                            this@StockToolWindowPanel,
                            "$symbol 已在自选股中，或自选股数量已达到上限。",
                            "未添加"
                        )
                    }
                }.onFailure {
                    Messages.showErrorDialog(
                        this@StockToolWindowPanel,
                        "无法查询: $symbol\n${it.message}",
                        "添加失败"
                    )
                }
            }
        }
    }

    private fun removeSelectedStock() {
        val symbol = watchlistTable.getSelectedSymbol()
        if (symbol == null) {
            Messages.showInfoMessage(
                this,
                "请先在上方自选股列表中单击选中一行，再点击删除。",
                "未选中股票"
            )
            return
        }
        val confirmed = Messages.showYesNoDialog(
            this, "确认删除 $symbol ？", "删除自选股", Messages.getQuestionIcon()
        )
        if (confirmed == Messages.YES) {
            watchlistService.removeSymbol(symbol)
            quotes.remove(symbol)
            detailPanel.updateQuote(null)
            chartPanel.clearChart()
            newsPanel.clearNews()
            refreshTable()
            smartPanel.clearSmartData()
            refreshSmartPanel(forceRefresh = true)
        }
    }

    private fun refreshAll(refreshNews: Boolean = false, queueIfBusy: Boolean = true) {
        if (!refreshRequests.tryStart(refreshNews, queueIfBusy)) return

        scope.launch {
            var releaseOnExit = true
            try {
                val symbols = watchlistService.watchlist
                val results = quoteService.refreshAllQuotes(symbols)
                if (disposed) {
                    return@launch
                }
                ApplicationManager.getApplication().invokeLater {
                    try {
                        if (!disposed) {
                            val searchActive = StockSearchFocusPolicy.isSearchActive(
                                searchHasFocus = searchField.isFocusOwner,
                                searchPopupVisible = popupMenu.isVisible
                            )
                            results.forEach { (symbol, result) ->
                                result.onSuccess { quotes[symbol] = it }
                                    .onFailure { logger.warn("Refresh quote failed for $symbol", it) }
                            }
                            val forceState = refreshFlags.consumeAfterQuoteRefresh(
                                refreshNews = refreshNews,
                                chartTabSelected = contentTabs.selectedComponent == chartPanel
                            )
                            refreshTable(forceRepaint = forceState.forceTableRepaint)
                            val selected = watchlistTable.getSelectedSymbol()
                            if (selected != null) {
                                detailPanel.updateQuote(quotes[selected])
                                if (forceState.forceFullChartRefresh) {
                                    loadSelectedChart(forceRefresh = true)
                                } else if (
                                    StockChartRefreshPolicy.shouldRefreshChart(
                                        chartTabSelected = contentTabs.selectedComponent == chartPanel
                                    ) &&
                                    StockSearchFocusPolicy.shouldRefreshChartRealtime(searchActive)
                                ) {
                                    chartPanel.refreshRealtime(
                                        selected,
                                        quotes[selected]?.name ?: selected,
                                        quotes[selected]?.previousClose ?: 0.0
                                    )
                                }
                                refreshSelectedNews(forceRefresh = refreshNews)
                            }
                            refreshSmartPanel(forceRefresh = forceState.forceSmartRefresh)
                            if (searchActive) {
                                SwingUtilities.invokeLater {
                                    if (!disposed) searchField.requestFocusInWindow()
                                }
                            }
                        }
                    } finally {
                        finishRefreshAndRunPending()
                    }
                }
                releaseOnExit = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn("Refresh quotes failed", e)
            } finally {
                if (releaseOnExit) finishRefreshAndRunPending()
            }
        }
    }

    private fun finishRefreshAndRunPending() {
        val pendingRefreshNews = refreshRequests.finishAndConsumePendingRefreshNews()
        if (!disposed && pendingRefreshNews != null) {
            refreshAll(refreshNews = pendingRefreshNews)
        }
    }

    private fun refreshTable(forceRepaint: Boolean = false) {
        val sortedQuotes = watchlistService.watchlist.map { symbol ->
            quotes[symbol] ?: emptyQuote(symbol)
        }
        watchlistTable.updateQuotes(sortedQuotes, forceRepaint)
    }

    private fun refreshSmartPanel(forceRefresh: Boolean = false) {
        if (!StockSmartRefreshPolicy.shouldRefreshSmartTab(
                smartTabSelected = contentTabs.selectedComponent == smartPanel,
                forceRefresh = forceRefresh
            )
        ) return
        smartPanel.refreshSmartData(
            symbols = watchlistService.watchlist,
            quotes = quotes.toMap(),
            forceRefresh = forceRefresh
        )
    }

    private fun loadSelectedChart(forceRefresh: Boolean = false) {
        if (!StockChartRefreshPolicy.shouldRefreshChart(contentTabs.selectedComponent == chartPanel)) return
        val pendingForceRefresh = refreshFlags.consumeChartRefreshWhenVisible()
        val selected = watchlistTable.getSelectedSymbol() ?: return
        val quote = quotes[selected]
        chartPanel.loadCharts(
            selected,
            quote?.name ?: selected,
            quote?.previousClose ?: 0.0,
            forceRefresh = forceRefresh || pendingForceRefresh
        )
    }

    private fun refreshSelectedNews(forceRefresh: Boolean = false) {
        val newsTabSelected = contentTabs.selectedComponent == newsPanel
        if (StockNewsRefreshPolicy.shouldClearHiddenNews(newsTabSelected, forceRefresh)) {
            newsPanel.clearNews()
            refreshFlags.requestNewsRefreshWhenVisible()
            return
        }
        if (!StockNewsRefreshPolicy.shouldLoadNewsTab(newsTabSelected)) return
        val selected = watchlistTable.getSelectedSymbol() ?: return
        val quote = quotes[selected]
        val pendingForceRefresh = refreshFlags.consumeNewsRefreshWhenVisible()
        newsPanel.loadNews(
            selected,
            quote?.name ?: selected,
            forceRefresh = forceRefresh || pendingForceRefresh
        )
    }

    private fun emptyQuote(symbol: String): StockQuote {
        return StockQuote(
            symbol = symbol,
            name = symbol,
            price = 0.0,
            change = 0.0,
            changePercent = 0.0,
            open = 0.0,
            high = 0.0,
            low = 0.0,
            previousClose = 0.0,
            volume = 0L,
            amount = 0.0,
            updatedAt = "--"
        )
    }

    private fun startAutoRefresh() {
        if (settingsService.autoRefresh) {
            scheduler.start(settingsService.refreshIntervalSeconds)
        }
    }

    fun dispose() {
        disposed = true
        searchJob?.cancel()
        if (StockSearchPopupCleanupPolicy.shouldCleanup(popupMenu.isVisible, popupMenu.componentCount)) {
            popupMenu.isVisible = false
            popupMenu.removeAll()
        }
        settingsConnection.disconnect()
        scheduler.destroy()
        scope.cancel()
        refreshRequests.reset()
        chartPanel.dispose()
        newsPanel.dispose()
        smartPanel.dispose()
    }
}

internal object StockSmartRefreshPolicy {
    fun shouldRefreshSmartTab(smartTabSelected: Boolean, forceRefresh: Boolean): Boolean {
        return smartTabSelected || forceRefresh
    }
}

internal object StockNewsRefreshPolicy {
    fun shouldLoadNewsTab(newsTabSelected: Boolean): Boolean {
        return newsTabSelected
    }

    fun shouldClearHiddenNews(newsTabSelected: Boolean, forceRefresh: Boolean): Boolean {
        return forceRefresh && !newsTabSelected
    }
}

internal object StockChartRefreshPolicy {
    fun shouldRefreshChart(chartTabSelected: Boolean): Boolean {
        return chartTabSelected
    }
}

internal class StockToolWindowRefreshFlags {
    private var forceFullChartRefresh = false
    private var forceSmartRefresh = false
    private var forceNewsRefresh = false
    private var forceTableRepaint = false

    @Synchronized
    fun requestSettingsRefresh() {
        forceFullChartRefresh = true
        forceSmartRefresh = true
        forceTableRepaint = true
    }

    @Synchronized
    fun consumeAfterQuoteRefresh(
        refreshNews: Boolean,
        chartTabSelected: Boolean
    ): StockToolWindowRefreshForces {
        val pendingChartRefresh = forceFullChartRefresh
        val chartRefreshToApply = pendingChartRefresh && chartTabSelected
        val forces = StockToolWindowRefreshForces(
            forceFullChartRefresh = chartRefreshToApply,
            forceTableRepaint = forceTableRepaint,
            forceSmartRefresh = forceSmartRefresh
        )
        if (chartTabSelected) {
            forceFullChartRefresh = false
        }
        forceSmartRefresh = false
        forceTableRepaint = false
        return forces
    }

    @Synchronized
    fun consumeChartRefreshWhenVisible(): Boolean {
        val forceRefresh = forceFullChartRefresh
        forceFullChartRefresh = false
        return forceRefresh
    }

    @Synchronized
    fun requestNewsRefreshWhenVisible() {
        forceNewsRefresh = true
    }

    @Synchronized
    fun consumeNewsRefreshWhenVisible(): Boolean {
        val forceRefresh = forceNewsRefresh
        forceNewsRefresh = false
        return forceRefresh
    }
}

internal data class StockToolWindowRefreshForces(
    val forceFullChartRefresh: Boolean,
    val forceTableRepaint: Boolean,
    val forceSmartRefresh: Boolean
)

internal object StockSearchFocusPolicy {
    fun isSearchActive(searchHasFocus: Boolean, searchPopupVisible: Boolean): Boolean {
        return searchHasFocus || searchPopupVisible
    }

    fun shouldRefreshChartRealtime(searchActive: Boolean): Boolean {
        return !searchActive
    }
}

internal object StockSearchPopupPolicy {
    fun shouldShowResults(
        currentKeyword: String,
        requestedKeyword: String,
        resultCount: Int,
        anchorShowing: Boolean = true
    ): Boolean {
        return anchorShowing && currentKeyword == requestedKeyword && resultCount > 0
    }
}

internal object StockSearchPopupCleanupPolicy {
    fun shouldCleanup(popupVisible: Boolean, itemCount: Int): Boolean {
        return popupVisible || itemCount > 0
    }
}

internal class StockSearchSuppressionState {
    private var suppressNextSearch = false

    @Synchronized
    fun suppressNext() {
        suppressNextSearch = true
    }

    @Synchronized
    fun consumeShouldSearch(): Boolean {
        if (!suppressNextSearch) return true
        suppressNextSearch = false
        return false
    }
}

internal object StockAddResultPolicy {
    fun shouldClearSearchAfterAdd(addSucceeded: Boolean): Boolean {
        return addSucceeded
    }

    fun shouldRefreshAfterAdd(addSucceeded: Boolean): Boolean {
        return addSucceeded
    }
}

internal class StockRefreshRequestState {
    private var active = false
    private var pending = false
    private var pendingRefreshNews = false

    @Synchronized
    fun tryStart(refreshNews: Boolean, queueIfBusy: Boolean = true): Boolean {
        if (active) {
            if (queueIfBusy) {
                pending = true
                pendingRefreshNews = pendingRefreshNews || refreshNews
            }
            return false
        }
        active = true
        return true
    }

    @Synchronized
    fun finishAndConsumePendingRefreshNews(): Boolean? {
        active = false
        if (!pending) return null
        val refreshNews = pendingRefreshNews
        pending = false
        pendingRefreshNews = false
        return refreshNews
    }

    @Synchronized
    fun reset() {
        active = false
        pending = false
        pendingRefreshNews = false
    }
}
