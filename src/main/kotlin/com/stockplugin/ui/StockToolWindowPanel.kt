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
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.*

class StockToolWindowPanel(project: Project) : JPanel(BorderLayout()) {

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

    private val quotes = mutableMapOf<String, StockQuote>()
    private val refreshing = AtomicBoolean(false)
    private var disposed = false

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
        val contentTabs = JTabbedPane()
        contentTabs.addTab("图表", chartPanel)
        contentTabs.addTab("资讯", newsPanel)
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
            chartPanel.loadCharts(symbol, quote?.name ?: symbol, quote?.previousClose ?: 0.0)
            newsPanel.loadNews(symbol, quote?.name ?: symbol)
        }

        scheduler.setRefreshCallback { refreshAll() }
        settingsConnection.subscribe(StockSettingsListener.TOPIC, object : StockSettingsListener {
            override fun settingsChanged() {
                if (disposed) return
                scheduler.restart()
                if (TradingSession.isAutoRefreshTime()) {
                    refreshAll()
                } else {
                    refreshTable()
                }
            }
        })
    }

    private fun doSearch() {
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
                if (StockSearchPopupPolicy.shouldShowResults(searchField.text.trim(), keyword, results.size)) {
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
                    watchlistService.addSymbol(symbol)
                    searchField.text = ""
                    refreshAll()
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
        }
    }

    private fun refreshAll(refreshNews: Boolean = false) {
        if (!refreshing.compareAndSet(false, true)) return

        scope.launch {
            val symbols = watchlistService.watchlist
            val results = quoteService.refreshAllQuotes(symbols)
            if (disposed) { refreshing.set(false); return@launch }
            ApplicationManager.getApplication().invokeLater {
                if (!disposed) {
                    val searchActive = StockSearchFocusPolicy.isSearchActive(
                        searchHasFocus = searchField.isFocusOwner,
                        searchPopupVisible = popupMenu.isVisible
                    )
                    results.forEach { (symbol, result) ->
                        result.onSuccess { quotes[symbol] = it }
                            .onFailure { logger.warn("Refresh quote failed for $symbol", it) }
                    }
                    refreshTable()
                    val selected = watchlistTable.getSelectedSymbol()
                    if (selected != null) {
                        detailPanel.updateQuote(quotes[selected])
                        if (StockSearchFocusPolicy.shouldRefreshChartRealtime(searchActive)) {
                            chartPanel.refreshRealtime(
                                selected,
                                quotes[selected]?.name ?: selected,
                                quotes[selected]?.previousClose ?: 0.0
                            )
                        }
                        if (refreshNews) {
                            newsPanel.refreshNews()
                        }
                    }
                    if (searchActive) {
                        SwingUtilities.invokeLater {
                            if (!disposed) searchField.requestFocusInWindow()
                        }
                    }
                }
                refreshing.set(false)
            }
        }
    }

    private fun refreshTable() {
        val sortedQuotes = watchlistService.watchlist.map { symbol ->
            quotes[symbol] ?: emptyQuote(symbol)
        }
        watchlistTable.updateQuotes(sortedQuotes)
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
        settingsConnection.disconnect()
        scheduler.destroy()
        scope.cancel()
        chartPanel.dispose()
        newsPanel.dispose()
    }
}

internal object StockSearchFocusPolicy {
    fun isSearchActive(searchHasFocus: Boolean, searchPopupVisible: Boolean): Boolean {
        return searchHasFocus || searchPopupVisible
    }

    fun shouldRefreshChartRealtime(searchActive: Boolean): Boolean {
        return !searchActive
    }
}

internal object StockSearchPopupPolicy {
    fun shouldShowResults(currentKeyword: String, requestedKeyword: String, resultCount: Int): Boolean {
        return currentKeyword == requestedKeyword && resultCount > 0
    }
}
