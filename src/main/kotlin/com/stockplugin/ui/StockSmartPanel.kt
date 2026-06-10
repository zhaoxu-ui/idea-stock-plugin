package com.stockplugin.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.stockplugin.ai.StockAiAnalysisInput
import com.stockplugin.ai.StockAiAnalysisOutcome
import com.stockplugin.ai.StockAiConnectionSettings
import com.stockplugin.chart.TechnicalSignalAnalyzer
import com.stockplugin.data.IntradayPoint
import com.stockplugin.data.KLinePeriod
import com.stockplugin.data.KLinePoint
import com.stockplugin.data.NewsItem
import com.stockplugin.data.StockQuote
import com.stockplugin.data.TradeDetail
import com.stockplugin.service.StockQuoteService
import com.stockplugin.smart.IdeaSmartNotificationSink
import com.stockplugin.smart.SmartAlertNotifier
import com.stockplugin.smart.SmartAnalysisResult
import com.stockplugin.smart.SmartRadarEvent
import com.stockplugin.smart.SmartReviewBuilder
import com.stockplugin.smart.SmartScorecard
import com.stockplugin.smart.SmartSignalAnalyzer
import com.stockplugin.smart.SmartSignalSeverity
import com.stockplugin.smart.SmartSignalSnapshot
import com.stockplugin.service.StockAiAnalysisService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import kotlin.math.roundToLong

class StockSmartPanel(
    project: Project? = null,
    private val quoteService: StockQuoteService = StockQuoteService.getInstance(),
    private val alertNotifier: SmartAlertNotifier = SmartAlertNotifier(IdeaSmartNotificationSink(project)),
    private val aiAnalysisService: StockAiAnalysisService = defaultAiAnalysisService(),
    private val onSymbolSelected: (String) -> Unit = {},
    private val runOnUiThread: (() -> Unit) -> Unit = { action ->
        ApplicationManager.getApplication().invokeLater(action)
    }
) : JPanel(BorderLayout()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestSequence = AtomicLong(0)
    private val selectedSymbolSequence = AtomicLong(0)
    private val renderTracker = StockSmartRenderTracker()
    private val contentPanel = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
    }
    private val snapshotCache = StockSmartSnapshotCache()
    private var loadJob: Job? = null
    private var selectionAiJob: Job? = null
    @Volatile private var disposed = false
    @Volatile private var selectedSymbol: String? = null
    @Volatile private var lastRefreshCompletedAt: Instant? = null
    @Volatile private var lastRefreshInputSignature: StockSmartInputSignature? = null
    @Volatile private var latestAiContext: StockSmartAiContext? = null

    init {
        border = BorderFactory.createTitledBorder("智能盯盘")
        add(JBScrollPane(contentPanel), BorderLayout.CENTER)
        render(StockSmartViewModel.empty())
    }

    fun setSelectedSymbol(symbol: String?) {
        if (selectedSymbol != symbol) {
            selectedSymbol = symbol
            val selectedSymbolRequestId = selectedSymbolSequence.incrementAndGet()
            restartAiAnalysisForSelection(selectedSymbolRequestId, symbol)
        } else {
            selectedSymbol = symbol
        }
    }

    fun refreshSmartData(
        symbols: List<String>,
        quotes: Map<String, StockQuote>,
        forceRefresh: Boolean = false
    ) {
        if (disposed) return
        val now = Instant.now()
        val distinctSymbols = symbols.distinct()
        val currentSelectedSymbol = selectedSymbol
        val inputSignature = StockSmartInputSignature.from(distinctSymbols, quotes, currentSelectedSymbol)
        if (!StockSmartRefreshRequestPolicy.shouldStartRefresh(
                active = loadJob?.isActive == true,
                forceRefresh = forceRefresh,
                lastCompletedAt = lastRefreshCompletedAt,
                now = now,
                minInterval = SMART_REFRESH_MIN_INTERVAL,
                inputChanged = inputSignature != lastRefreshInputSignature
            )
        ) return
        if (forceRefresh) {
            renderTracker.reset()
        }
        val requestId = requestSequence.incrementAndGet()
        loadJob?.cancel()
        if (distinctSymbols.isEmpty()) {
            latestAiContext = null
            renderOnEdt(StockSmartViewModel.empty())
            lastRefreshInputSignature = inputSignature
            return
        }
        renderOnEdt(StockSmartViewModel.loading())

        loadJob = scope.launch {
            try {
                val snapshots = loadSnapshots(distinctSymbols, quotes, forceRefresh)
                val analysis = SmartSignalAnalyzer.analyze(snapshots)
                if (!shouldApplyCompletionSideEffects(requestId)) return@launch
                alertNotifier.notify(analysis.events)
                val review = SmartReviewBuilder.build(analysis)
                val model = StockSmartViewModel.from(
                    analysis = analysis,
                    reviewLines = review.summaryLines,
                    aiState = StockSmartAiViewState.loading().takeIf { analysis.scorecards.isNotEmpty() }
                        ?: StockSmartAiViewState.hidden()
                )
                lastRefreshCompletedAt = Instant.now()
                lastRefreshInputSignature = inputSignature
                val aiContext = StockSmartAiContext(
                    requestId = requestId,
                    model = model,
                    snapshots = snapshots,
                    analysis = analysis,
                    reviewLines = review.summaryLines,
                    forceRefresh = forceRefresh
                ).takeIf { analysis.scorecards.isNotEmpty() }
                latestAiContext = aiContext
                runOnUiThread ui@{
                    if (!shouldApply(requestId)) return@ui
                    render(model)
                }
                if (aiContext != null) {
                    val aiSelectedSymbol = selectedSymbol
                    val aiSelectedSymbolSequence = selectedSymbolSequence.get()
                    applyAiAnalysis(
                        requestId = requestId,
                        selectedSymbolRequestId = aiSelectedSymbolSequence,
                        model = model,
                        input = aiContext.input(aiSelectedSymbol),
                        forceRefresh = forceRefresh
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!shouldApplyCompletionSideEffects(requestId)) return@launch
                lastRefreshCompletedAt = Instant.now()
                runOnUiThread ui@{
                    if (!shouldApply(requestId)) return@ui
                    render(
                        StockSmartViewModel.message(
                            "智能盯盘加载失败：${e.message ?: e::class.java.simpleName}"
                        )
                    )
                }
            }
        }
    }

    fun clearSmartData() {
        requestSequence.incrementAndGet()
        loadJob?.cancel()
        selectionAiJob?.cancel()
        latestAiContext = null
        renderTracker.reset()
        lastRefreshCompletedAt = null
        lastRefreshInputSignature = null
        snapshotCache.clear()
        renderOnEdt(StockSmartViewModel.empty())
    }

    fun clearSignalCache() {
        requestSequence.incrementAndGet()
        loadJob?.cancel()
        loadJob = null
        selectionAiJob?.cancel()
        selectionAiJob = null
        latestAiContext = null
        alertNotifier.clear()
        renderTracker.reset()
        snapshotCache.clear()
        aiAnalysisService.clearCache()
        lastRefreshCompletedAt = null
        lastRefreshInputSignature = null
    }

    fun dispose() {
        disposed = true
        requestSequence.incrementAndGet()
        selectionAiJob?.cancel()
        scope.cancel()
    }

    private suspend fun loadSnapshots(
        symbols: List<String>,
        quotes: Map<String, StockQuote>,
        forceRefresh: Boolean
    ): List<SmartSignalSnapshot> {
        return coroutineScope {
            val semaphore = Semaphore(3)
            symbols.map { symbol ->
                async {
                    semaphore.withPermit {
                        val quote = quotes[symbol]
                        snapshotCache.get(symbol, quote, forceRefresh)?.let { return@withPermit it }
                        val name = quote?.name ?: symbol
                        StockSmartSnapshotBuilder.buildSnapshot(
                            symbol = symbol,
                            quote = quote,
                            intraday = quoteService.getIntraday(symbol),
                            dayK = quoteService.getKLine(symbol, KLinePeriod.DAY),
                            auctionDetails = quoteService.getAuctionDetails(symbol),
                            tradeDetails = quoteService.getTradeDetails(symbol, 40),
                            news = quoteService.getStockNews(symbol, name, 10, forceRefresh = forceRefresh)
                        ).also { snapshotCache.put(it) }
                    }
                }
            }.awaitAll()
        }
    }

    private fun renderOnEdt(model: StockSmartViewModel) {
        if (SwingUtilities.isEventDispatchThread()) {
            render(model)
        } else {
            runOnUiThread {
                if (!disposed) render(model)
            }
        }
    }

    private fun render(model: StockSmartViewModel) {
        if (!renderTracker.shouldRender(model)) return
        contentPanel.removeAll()

        if (model.message != null) {
            contentPanel.add(messageLabel(model.message))
        } else {
            contentPanel.add(sectionTitle("雷达"))
            if (model.radarRows.isEmpty()) {
                contentPanel.add(messageLabel("暂无高优先级异动"))
            } else {
                model.radarRows.forEach { contentPanel.add(radarRowPanel(it)) }
            }

            contentPanel.add(sectionTitle("机会卡片"))
            model.scoreRows.forEach { contentPanel.add(scoreRowPanel(it)) }

            contentPanel.add(sectionTitle("今日复盘"))
            model.reviewLines.forEach { contentPanel.add(reviewLine(it)) }

            if (model.aiState.text != null) {
                contentPanel.add(sectionTitle("AI 解读"))
                contentPanel.add(aiLine(model.aiState))
            }
        }

        contentPanel.revalidate()
        contentPanel.repaint()
    }

    private suspend fun applyAiAnalysis(
        requestId: Long,
        selectedSymbolRequestId: Long,
        model: StockSmartViewModel,
        input: StockAiAnalysisInput,
        forceRefresh: Boolean
    ) {
        val outcome = try {
            aiAnalysisService.analyze(input, forceRefresh = forceRefresh)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            StockAiAnalysisOutcome.Failed("AI 解读失败：${e.message ?: e::class.java.simpleName}")
        }
        if (!shouldApplyAiResult(requestId, selectedSymbolRequestId)) return
        val nextModel = model.withAiOutcome(outcome)
        runOnUiThread ui@{
            if (!shouldApplyAiResult(requestId, selectedSymbolRequestId)) return@ui
            render(nextModel)
        }
    }

    private fun restartAiAnalysisForSelection(
        selectedSymbolRequestId: Long,
        selectedSymbol: String?
    ) {
        val context = latestAiContext ?: return
        if (!shouldApplyCompletionSideEffects(context.requestId)) return
        selectionAiJob?.cancel()
        val loadingModel = context.model.withAiState(StockSmartAiViewState.loading())
        runOnUiThread ui@{
            if (!shouldApplyAiResult(context.requestId, selectedSymbolRequestId)) return@ui
            render(loadingModel)
        }
        selectionAiJob = scope.launch {
            applyAiAnalysis(
                requestId = context.requestId,
                selectedSymbolRequestId = selectedSymbolRequestId,
                model = context.model,
                input = context.input(selectedSymbol),
                forceRefresh = context.forceRefresh
            )
        }
    }

    private fun radarRowPanel(row: StockSmartRadarRow): JPanel {
        val panel = smartRowPanel()
        val severityColor = when (row.severity) {
            SmartSignalSeverity.HIGH -> JBColor(UP_COLOR, UP_COLOR)
            SmartSignalSeverity.MEDIUM -> JBColor(0xF5A623, 0xD99922)
            SmartSignalSeverity.LOW -> JBColor.GRAY
        }
        val title = JLabel("${row.name}  ${row.title}").apply {
            foreground = severityColor
            font = font.deriveFont(Font.BOLD)
        }
        panel.add(title, BorderLayout.NORTH)
        panel.add(wrappingText(row.description), BorderLayout.CENTER)
        panel.add(JLabel(row.evidence.joinToString("  ")).apply {
            foreground = JBColor.GRAY
        }, BorderLayout.SOUTH)
        applyRowClickTarget(panel, row.symbol)
        return panel
    }

    private fun scoreRowPanel(row: StockSmartScoreRow): JPanel {
        val panel = smartRowPanel()
        panel.add(JLabel("${row.name}  ${row.symbol}  关注 ${row.attentionScore}").apply {
            font = font.deriveFont(Font.BOLD)
        }, BorderLayout.NORTH)
        panel.add(
            wrappingText(
                "趋势 ${row.trendScore}  量能 ${row.volumeScore}  资讯 ${row.newsScore}  风险 ${row.riskScore}\n" +
                    row.explanations.joinToString("；")
            ),
            BorderLayout.CENTER
        )
        val footer = (row.riskNotes + row.missingData.map { "缺少$it" }).joinToString("  ")
        if (footer.isNotBlank()) {
            panel.add(JLabel(footer).apply { foreground = JBColor.GRAY }, BorderLayout.SOUTH)
        }
        applyRowClickTarget(panel, row.symbol)
        return panel
    }

    private fun smartRowPanel(): JPanel {
        return JPanel(BorderLayout(8, 4)).apply {
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, separatorColor()),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)
            )
            maximumSize = Dimension(Int.MAX_VALUE, 110)
        }
    }

    private fun applyRowClickTarget(component: Component, symbol: String) {
        component.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        component.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                setSelectedSymbol(symbol)
                onSymbolSelected(symbol)
            }
        })
        if (component is Container) {
            component.components.forEach { applyRowClickTarget(it, symbol) }
        }
    }

    private fun sectionTitle(text: String): JLabel {
        return JLabel(text).apply {
            border = BorderFactory.createEmptyBorder(10, 10, 4, 10)
            font = font.deriveFont(Font.BOLD)
        }
    }

    private fun messageLabel(text: String): JLabel {
        return JLabel(text, SwingConstants.CENTER).apply {
            border = BorderFactory.createEmptyBorder(14, 10, 14, 10)
            foreground = JBColor.GRAY
            maximumSize = Dimension(Int.MAX_VALUE, 54)
        }
    }

    private fun reviewLine(text: String): JLabel {
        return JLabel(text).apply {
            border = BorderFactory.createEmptyBorder(4, 10, 4, 10)
            maximumSize = Dimension(Int.MAX_VALUE, 34)
        }
    }

    private fun aiLine(state: StockSmartAiViewState): Component {
        if (!state.isContent) return messageLabel(state.text.orEmpty())
        return wrappingText(state.text.orEmpty(), rows = 4).apply {
            border = BorderFactory.createEmptyBorder(4, 10, 10, 10)
            maximumSize = Dimension(Int.MAX_VALUE, 120)
        }
    }

    private fun wrappingText(text: String, rows: Int = 2): JTextArea {
        return JTextArea(text).apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            this.rows = rows
        }
    }

    private fun separatorColor(): Color {
        return javax.swing.UIManager.getColor("Separator.foreground") ?: JBColor.GRAY
    }

    private fun shouldApply(requestId: Long): Boolean {
        return !disposed && requestId == requestSequence.get()
    }

    private fun shouldApplyCompletionSideEffects(requestId: Long): Boolean {
        return StockSmartRefreshRequestPolicy.shouldApplyCompletionSideEffects(
            requestId = requestId,
            latestRequestId = requestSequence.get(),
            disposed = disposed
        )
    }

    private fun shouldApplyAiResult(requestId: Long, selectedSymbolRequestId: Long): Boolean {
        return shouldApplyCompletionSideEffects(requestId) &&
                selectedSymbolRequestId == selectedSymbolSequence.get()
    }
}

internal data class StockSmartViewModel(
    val message: String?,
    val radarRows: List<StockSmartRadarRow>,
    val scoreRows: List<StockSmartScoreRow>,
    val reviewLines: List<String>,
    val aiState: StockSmartAiViewState = StockSmartAiViewState.hidden()
) {
    fun withAiOutcome(outcome: StockAiAnalysisOutcome): StockSmartViewModel {
        return copy(aiState = StockSmartAiViewState.from(outcome))
    }

    fun withAiState(state: StockSmartAiViewState): StockSmartViewModel {
        return copy(aiState = state)
    }

    companion object {
        fun empty(): StockSmartViewModel {
            return message("添加自选股后查看智能盯盘")
        }

        fun loading(): StockSmartViewModel {
            return message("智能盯盘加载中...")
        }

        fun message(text: String): StockSmartViewModel {
            return StockSmartViewModel(
                message = text,
                radarRows = emptyList(),
                scoreRows = emptyList(),
                reviewLines = emptyList()
            )
        }

        fun from(
            analysis: SmartAnalysisResult,
            reviewLines: List<String>,
            aiState: StockSmartAiViewState = StockSmartAiViewState.hidden()
        ): StockSmartViewModel {
            if (analysis.scorecards.isEmpty()) return empty()
            return StockSmartViewModel(
                message = null,
                radarRows = analysis.events
                    .filter { it.severity != SmartSignalSeverity.LOW }
                    .map { StockSmartRadarRow.from(it) },
                scoreRows = analysis.scorecards.map { StockSmartScoreRow.from(it) },
                reviewLines = reviewLines,
                aiState = aiState
            )
        }
    }
}

private data class StockSmartAiContext(
    val requestId: Long,
    val model: StockSmartViewModel,
    val snapshots: List<SmartSignalSnapshot>,
    val analysis: SmartAnalysisResult,
    val reviewLines: List<String>,
    val forceRefresh: Boolean
) {
    fun input(selectedSymbol: String?): StockAiAnalysisInput {
        return StockAiAnalysisInput(
            snapshots = snapshots,
            analysis = analysis,
            reviewLines = reviewLines,
            selectedSymbol = selectedSymbol
        )
    }
}

internal data class StockSmartAiViewState(
    val text: String?,
    val isContent: Boolean
) {
    companion object {
        fun hidden(): StockSmartAiViewState = StockSmartAiViewState(text = null, isContent = false)

        fun loading(): StockSmartAiViewState = StockSmartAiViewState(text = "AI 解读加载中...", isContent = false)

        fun from(outcome: StockAiAnalysisOutcome): StockSmartAiViewState {
            return when (outcome) {
                is StockAiAnalysisOutcome.Skipped -> StockSmartAiViewState(outcome.message, isContent = false)
                is StockAiAnalysisOutcome.Success -> StockSmartAiViewState(outcome.text, isContent = true)
                is StockAiAnalysisOutcome.Failed -> StockSmartAiViewState(outcome.message, isContent = false)
            }
        }
    }
}

internal data class StockSmartRadarRow(
    val symbol: String,
    val name: String,
    val severity: SmartSignalSeverity,
    val title: String,
    val description: String,
    val evidence: List<String>
) {
    companion object {
        fun from(event: SmartRadarEvent): StockSmartRadarRow {
            return StockSmartRadarRow(
                symbol = event.symbol,
                name = event.name,
                severity = event.severity,
                title = event.title,
                description = event.description,
                evidence = event.evidence
            )
        }
    }
}

internal data class StockSmartScoreRow(
    val symbol: String,
    val name: String,
    val trendScore: Int,
    val volumeScore: Int,
    val newsScore: Int,
    val riskScore: Int,
    val attentionScore: Int,
    val explanations: List<String>,
    val riskNotes: List<String>,
    val missingData: List<String>
) {
    companion object {
        fun from(scorecard: SmartScorecard): StockSmartScoreRow {
            return StockSmartScoreRow(
                symbol = scorecard.symbol,
                name = scorecard.name,
                trendScore = scorecard.trendScore,
                volumeScore = scorecard.volumeScore,
                newsScore = scorecard.newsScore,
                riskScore = scorecard.riskScore,
                attentionScore = scorecard.attentionScore,
                explanations = scorecard.explanations,
                riskNotes = scorecard.riskNotes,
                missingData = scorecard.missingData
            )
        }
    }
}

internal class StockSmartRenderTracker {
    private var lastModel: StockSmartViewModel? = null

    fun shouldRender(model: StockSmartViewModel): Boolean {
        if (lastModel == model) return false
        lastModel = model
        return true
    }

    fun reset() {
        lastModel = null
    }
}

internal data class StockSmartInputSignature(
    val symbols: List<String>,
    val selectedSymbol: String? = null,
    val quotes: List<StockSmartQuoteSignature> = emptyList()
) {
    companion object {
        fun from(
            symbols: List<String>,
            quotes: Map<String, StockQuote> = emptyMap(),
            selectedSymbol: String? = null
        ): StockSmartInputSignature {
            val distinctSymbols = symbols.distinct()
            return StockSmartInputSignature(
                symbols = distinctSymbols,
                selectedSymbol = selectedSymbol,
                quotes = distinctSymbols.mapNotNull { symbol ->
                    quotes[symbol]?.let { quote ->
                        StockSmartQuoteSignature(
                            symbol = symbol,
                            priceCents = roundedHundredths(quote.price),
                            changePercentBasisPoints = roundedHundredths(quote.changePercent),
                            volume = quote.volume,
                            freshnessMinute = quoteFreshnessMinute(quote.updatedAt)
                        )
                    }
                }
            )
        }
    }
}

internal data class StockSmartQuoteSignature(
    val symbol: String,
    val priceCents: Long,
    val changePercentBasisPoints: Long,
    val volume: Long,
    val freshnessMinute: String
)

private fun roundedHundredths(value: Double): Long {
    return (value * 100.0).roundToLong()
}

private fun quoteFreshnessMinute(value: String): String {
    val normalized = value.trim()
    return if (normalized.length >= 16) normalized.substring(0, 16) else normalized
}

internal object StockSmartSnapshotBuilder {
    fun buildSnapshot(
        symbol: String,
        quote: StockQuote?,
        intraday: Result<List<IntradayPoint>>,
        dayK: Result<List<KLinePoint>>,
        auctionDetails: Result<List<TradeDetail>>,
        tradeDetails: Result<List<TradeDetail>>,
        news: Result<List<NewsItem>>
    ): SmartSignalSnapshot {
        val missingData = mutableListOf<String>()
        if (quote == null) missingData.add("行情")
        val intradayPoints = intraday.valueOrMissing("分时", missingData)
        val dayKPoints = dayK.valueOrMissing("日K", missingData)
        val auction = auctionDetails.valueOrMissing("集合竞价", missingData)
        val trades = tradeDetails.valueOrMissing("成交明细", missingData)
        val newsItems = news.valueOrMissing("资讯", missingData)
        val technicalReport = dayKPoints
            .takeIf { it.isNotEmpty() }
            ?.let { TechnicalSignalAnalyzer.analyze(it) }

        return SmartSignalSnapshot(
            symbol = symbol,
            name = quote?.name ?: symbol,
            quote = quote,
            intraday = intradayPoints,
            dayK = dayKPoints,
            auctionDetails = auction,
            tradeDetails = trades,
            news = newsItems,
            technicalReport = technicalReport,
            missingData = missingData
        )
    }

    fun withQuote(
        snapshot: SmartSignalSnapshot,
        quote: StockQuote?
    ): SmartSignalSnapshot {
        val missingData = snapshot.missingData
            .filterNot { it == "行情" }
            .toMutableList()
        if (quote == null) {
            missingData.add("行情")
        }
        return snapshot.copy(
            name = quote?.name ?: snapshot.name,
            quote = quote,
            missingData = missingData
        )
    }

    private fun <T> Result<List<T>>.valueOrMissing(label: String, missingData: MutableList<String>): List<T> {
        return getOrElse {
            missingData.add(label)
            emptyList()
        }
    }
}

internal class StockSmartSnapshotCache(
    private val ttl: Duration = SMART_SNAPSHOT_CACHE_TTL,
    private val maxEntries: Int = SMART_SNAPSHOT_CACHE_MAX_ENTRIES,
    private val now: () -> Instant = { Instant.now() }
) {
    private data class Entry(
        val snapshot: SmartSignalSnapshot,
        val savedAt: Instant
    )

    private val snapshots = mutableMapOf<String, Entry>()

    @Synchronized
    fun get(
        symbol: String,
        quote: StockQuote?,
        forceRefresh: Boolean
    ): SmartSignalSnapshot? {
        if (forceRefresh) return null
        val entry = snapshots[symbol] ?: return null
        val currentTime = now()
        if (Duration.between(entry.savedAt, currentTime) >= ttl) {
            snapshots.remove(symbol)
            return null
        }
        if (!sameQuoteFreshnessMinute(entry.snapshot.quote, quote)) {
            snapshots.remove(symbol)
            return null
        }
        return StockSmartSnapshotBuilder.withQuote(entry.snapshot, quote)
    }

    @Synchronized
    fun put(snapshot: SmartSignalSnapshot) {
        if (snapshot.missingData.isNotEmpty()) return
        val savedAt = now()
        pruneExpired(savedAt)
        snapshots[snapshot.symbol] = Entry(snapshot, savedAt)
        pruneOldest()
    }

    @Synchronized
    fun clear() {
        snapshots.clear()
    }

    private fun pruneExpired(currentTime: Instant) {
        snapshots.entries.removeIf { (_, entry) -> Duration.between(entry.savedAt, currentTime) >= ttl }
    }

    private fun pruneOldest() {
        if (maxEntries <= 0) {
            snapshots.clear()
            return
        }
        while (snapshots.size > maxEntries) {
            val oldestKey = snapshots.minByOrNull { it.value.savedAt }?.key ?: return
            snapshots.remove(oldestKey)
        }
    }

    private fun sameQuoteFreshnessMinute(cached: StockQuote?, current: StockQuote?): Boolean {
        if (cached == null || current == null) return cached == current
        return quoteFreshnessMinute(cached.updatedAt) == quoteFreshnessMinute(current.updatedAt)
    }
}

internal object StockSmartRefreshRequestPolicy {
    fun shouldStartRefresh(
        active: Boolean,
        forceRefresh: Boolean,
        lastCompletedAt: Instant? = null,
        now: Instant = Instant.now(),
        minInterval: Duration = SMART_REFRESH_MIN_INTERVAL,
        inputChanged: Boolean = false
    ): Boolean {
        if (forceRefresh) return true
        if (inputChanged) return true
        if (active) return false
        val completedAt = lastCompletedAt ?: return true
        return Duration.between(completedAt, now) >= minInterval
    }

    fun shouldApplyCompletionSideEffects(
        requestId: Long,
        latestRequestId: Long,
        disposed: Boolean
    ): Boolean {
        return !disposed && requestId == latestRequestId
    }
}

private val SMART_REFRESH_MIN_INTERVAL: Duration = Duration.ofSeconds(20)
private val SMART_SNAPSHOT_CACHE_TTL: Duration = Duration.ofMinutes(1)
private const val SMART_SNAPSHOT_CACHE_MAX_ENTRIES = 256
private val UP_COLOR = Color(0xEF, 0x53, 0x50)

private fun defaultAiAnalysisService(): StockAiAnalysisService {
    return runCatching { StockAiAnalysisService.getInstance() }.getOrElse {
        StockAiAnalysisService(
            settingsProvider = {
                StockAiConnectionSettings(
                    enabled = false,
                    baseUrl = "",
                    apiKey = "",
                    model = "",
                    timeout = Duration.ofSeconds(8)
                )
            }
        )
    }
}
