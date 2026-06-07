package com.stockplugin.ui

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.ui.components.JBScrollPane
import com.stockplugin.data.NewsItem
import com.stockplugin.service.StockQuoteService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTabbedPane
import javax.swing.JTextArea
import javax.swing.SwingConstants

class StockNewsPanel : JPanel(BorderLayout()) {

    private val service = StockQuoteService.getInstance()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tabbedPane = JTabbedPane()
    private val stockNewsPanel = newsListPanel()
    private val hotNewsPanel = newsListPanel()
    private val allNewsPanel = newsListPanel()

    private var currentSymbol: String? = null
    private var currentName: String = ""
    private var loadJob: Job? = null

    init {
        border = BorderFactory.createTitledBorder("资讯")
        tabbedPane.addTab("个股资讯", JBScrollPane(stockNewsPanel))
        tabbedPane.addTab("热点新闻", JBScrollPane(hotNewsPanel))
        tabbedPane.addTab("财经快讯", JBScrollPane(allNewsPanel))
        add(tabbedPane, BorderLayout.CENTER)
        renderMessage(stockNewsPanel, "选择一只股票查看资讯")
        renderMessage(hotNewsPanel, "选择一只股票查看资讯")
        renderMessage(allNewsPanel, "选择一只股票查看资讯")
    }

    fun loadNews(symbol: String, name: String, forceRefresh: Boolean = false) {
        if (!forceRefresh && currentSymbol == symbol) return
        currentSymbol = symbol
        currentName = name
        loadJob?.cancel()

        renderMessage(stockNewsPanel, "加载中...")
        renderMessage(hotNewsPanel, "加载中...")
        renderMessage(allNewsPanel, "加载中...")

        loadJob = scope.launch {
            val stockNews = async { service.getStockNews(symbol, name, 20) }
            val hotNews = async { service.getHotNews(20) }
            val allNews = async { service.getAllNews(20) }

            val stockResult = stockNews.await()
            val hotResult = hotNews.await()
            val allResult = allNews.await()

            ApplicationManager.getApplication().invokeLater {
                if (currentSymbol != symbol) return@invokeLater
                renderResult(stockNewsPanel, stockResult)
                renderResult(hotNewsPanel, hotResult)
                renderResult(allNewsPanel, allResult)
            }
        }
    }

    fun refreshNews() {
        val symbol = currentSymbol ?: return
        loadNews(symbol, currentName.ifBlank { symbol }, forceRefresh = true)
    }

    fun clearNews() {
        currentSymbol = null
        currentName = ""
        loadJob?.cancel()
        renderMessage(stockNewsPanel, "选择一只股票查看资讯")
        renderMessage(hotNewsPanel, "选择一只股票查看资讯")
        renderMessage(allNewsPanel, "选择一只股票查看资讯")
    }

    fun dispose() {
        scope.cancel()
    }

    private fun renderResult(panel: JPanel, result: Result<List<NewsItem>>) {
        result.onSuccess { news ->
            if (news.isEmpty()) renderMessage(panel, "暂无资讯") else renderNews(panel, news)
        }.onFailure {
            renderMessage(panel, "资讯加载失败：${it.message ?: it::class.java.simpleName}")
        }
    }

    private fun renderNews(panel: JPanel, news: List<NewsItem>) {
        panel.removeAll()
        news.forEach { item ->
            panel.add(newsItemPanel(item))
        }
        panel.revalidate()
        panel.repaint()
    }

    private fun newsItemPanel(item: NewsItem): JPanel {
        val panel = JPanel(BorderLayout(6, 4)).apply {
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(
                    0,
                    0,
                    1,
                    0,
                    javax.swing.UIManager.getColor("Separator.foreground") ?: Color.GRAY
                ),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)
            )
            maximumSize = Dimension(Int.MAX_VALUE, 120)
        }

        val title = JButton("<html><body>${escapeHtml(item.title)}</body></html>").apply {
            horizontalAlignment = SwingConstants.LEFT
            isBorderPainted = false
            isContentAreaFilled = false
            isFocusPainted = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = item.url.ifBlank { item.title }
            addActionListener {
                if (item.url.isNotBlank()) BrowserUtil.browse(item.url)
            }
        }
        panel.add(title, BorderLayout.NORTH)

        if (item.summary.isNotBlank()) {
            val summary = JTextArea(item.summary).apply {
                isEditable = false
                isOpaque = false
                lineWrap = true
                wrapStyleWord = true
                rows = 2
            }
            panel.add(summary, BorderLayout.CENTER)
        }

        val meta = listOf(item.source, item.time).filter { it.isNotBlank() }.joinToString("  ")
        panel.add(JLabel(meta), BorderLayout.SOUTH)
        return panel
    }

    private fun renderMessage(panel: JPanel, text: String) {
        panel.removeAll()
        panel.add(JLabel(text, JLabel.CENTER))
        panel.revalidate()
        panel.repaint()
    }

    private fun newsListPanel(): JPanel {
        return JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
        }
    }

    private fun escapeHtml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
