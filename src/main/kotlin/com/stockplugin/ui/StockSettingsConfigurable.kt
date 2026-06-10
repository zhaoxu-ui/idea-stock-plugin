package com.stockplugin.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.stockplugin.ai.OpenAiCompatibleStockAiClient
import com.stockplugin.ai.StockAiConnectionSettings
import com.stockplugin.service.StockSettingsListener
import com.stockplugin.service.StockSettingsService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.awt.*
import java.time.Duration
import javax.swing.*

class StockSettingsConfigurable(
    private val settings: StockSettingsService = StockSettingsService.getInstance(),
    private val runOnUiThread: (() -> Unit) -> Unit = { action ->
        ApplicationManager.getApplication().invokeLater(action)
    },
    private val publishSettingsChanged: () -> Unit = {
        ApplicationManager.getApplication()
            .messageBus
            .syncPublisher(StockSettingsListener.TOPIC)
            .settingsChanged()
    }
) : Configurable {
    private var scope: CoroutineScope = newScope()

    private val autoRefreshCheck = JBCheckBox("启用自动刷新")
    private val refreshIntervalField = JBTextField()
    private val redUpCheck = JBCheckBox("红涨绿跌（中国习惯）")
    private val timeoutField = JBTextField()
    private val useMockCheck = JBCheckBox("使用 Mock 数据源")
    private val proxyHostField = JBTextField()
    private val proxyPortField = JBTextField()
    private val aiAnalysisCheck = JBCheckBox("启用")
    private val aiBaseUrlField = JBTextField()
    private val aiApiKeyField = JPasswordField()
    private val aiModelBox = JComboBox<String>().apply {
        isEditable = true
    }
    private val aiModelRefreshButton = JButton("刷新模型").apply {
        addActionListener { refreshAiModels() }
    }
    private val aiModelPanel = JPanel(BorderLayout(6, 0)).apply {
        add(aiModelBox, BorderLayout.CENTER)
        add(aiModelRefreshButton, BorderLayout.EAST)
    }
    private val aiClient = OpenAiCompatibleStockAiClient()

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

        addFullRow(autoRefreshCheck)
        addRow("交易时段自动刷新间隔（秒）:", refreshIntervalField)
        refreshIntervalField.toolTipText = "自动刷新只在工作日 09:14-11:30、13:00-15:10 生效，默认 5 秒，间隔最少 1 秒。"
        addFullRow(redUpCheck)
        addFullRow(useMockCheck)
        addRow("请求超时（秒）:", timeoutField)
        addRow("代理地址:", proxyHostField)
        addRow("代理端口:", proxyPortField)
        addRow("AI 解读:", aiAnalysisCheck)
        addRow("AI 站点:", aiBaseUrlField)
        aiBaseUrlField.toolTipText = "OpenAI-compatible 地址，例如 https://api.example.com 或 https://api.example.com/v1。"
        addRow("AI Key:", aiApiKeyField)
        addRow("AI 模型:", aiModelPanel)
        addRow("插件作者:", JLabel("魏少杰"))

        reset()
        return panel
    }

    override fun isModified(): Boolean {
        val refreshInterval = parseRefreshInterval()
        val requestTimeout = parseRequestTimeout()
        val proxyPort = parseProxyPort()
        return refreshInterval == null ||
                requestTimeout == null ||
                proxyPort == null ||
                autoRefreshCheck.isSelected != settings.autoRefresh ||
                refreshInterval != settings.refreshIntervalSeconds ||
                redUpCheck.isSelected != settings.redUpGreenDown ||
                useMockCheck.isSelected != settings.useMockData ||
                requestTimeout != settings.requestTimeoutSeconds ||
                proxyHostField.text != settings.proxyHost ||
                proxyPort != settings.proxyPort ||
                aiAnalysisCheck.isSelected != settings.aiAnalysisEnabled ||
                readAiBaseUrl() != settings.aiBaseUrl ||
                readAiApiKey() != settings.aiApiKey ||
                readAiModel() != settings.aiModel
    }

    override fun apply() {
        val refreshInterval = parseRefreshInterval()
            ?: throw ConfigurationException("自动刷新间隔必须是不小于 ${StockSettingsService.MIN_REFRESH_INTERVAL_SECONDS} 的整数。")
        val requestTimeout = parseRequestTimeout()
            ?: throw ConfigurationException("请求超时必须是不小于 ${StockSettingsService.MIN_REQUEST_TIMEOUT_SECONDS} 的整数。")
        val proxyPort = parseProxyPort()
            ?: throw ConfigurationException("代理端口必须为空、0，或 1-${StockSettingsService.MAX_PROXY_PORT} 之间的整数。")
        val aiBaseUrl = readAiBaseUrl()
        if (aiAnalysisCheck.isSelected && !StockSettingsService.isAllowedAiBaseUrl(aiBaseUrl)) {
            throw ConfigurationException("AI 站点必须使用 HTTPS；本机 localhost/127.0.0.1 可使用 HTTP。")
        }

        settings.autoRefresh = autoRefreshCheck.isSelected
        settings.refreshIntervalSeconds = refreshInterval
        refreshIntervalField.text = refreshInterval.toString()
        settings.redUpGreenDown = redUpCheck.isSelected
        settings.useMockData = useMockCheck.isSelected
        settings.requestTimeoutSeconds = requestTimeout
        timeoutField.text = settings.requestTimeoutSeconds.toString()
        settings.proxyHost = proxyHostField.text.trim()
        proxyHostField.text = settings.proxyHost
        settings.proxyPort = proxyPort
        proxyPortField.text = settings.proxyPort.toString()
        settings.aiAnalysisEnabled = aiAnalysisCheck.isSelected
        settings.aiBaseUrl = aiBaseUrl
        aiBaseUrlField.text = settings.aiBaseUrl
        settings.aiApiKey = readAiApiKey()
        aiApiKeyField.text = settings.aiApiKey
        settings.aiModel = readAiModel()
        setAiModel(settings.aiModel)

        publishSettingsChanged()
    }

    override fun reset() {
        autoRefreshCheck.isSelected = settings.autoRefresh
        refreshIntervalField.text = settings.refreshIntervalSeconds.toString()
        redUpCheck.isSelected = settings.redUpGreenDown
        useMockCheck.isSelected = settings.useMockData
        timeoutField.text = settings.requestTimeoutSeconds.toString()
        proxyHostField.text = settings.proxyHost
        proxyPortField.text = settings.proxyPort.toString()
        aiAnalysisCheck.isSelected = settings.aiAnalysisEnabled
        aiBaseUrlField.text = settings.aiBaseUrl
        aiApiKeyField.text = settings.aiApiKey
        setAiModel(settings.aiModel)
    }

    override fun disposeUIResources() {
        scope.cancel()
        scope = newScope()
    }

    private fun parseRefreshInterval(): Int? {
        return refreshIntervalField.text
            .trim()
            .toIntOrNull()
            ?.takeIf { it >= StockSettingsService.MIN_REFRESH_INTERVAL_SECONDS }
    }

    private fun parseRequestTimeout(): Int? {
        return timeoutField.text
            .trim()
            .toIntOrNull()
            ?.takeIf { it >= StockSettingsService.MIN_REQUEST_TIMEOUT_SECONDS }
    }

    private fun parseProxyPort(): Int? {
        val raw = proxyPortField.text.trim()
        if (raw.isBlank()) return 0
        val value = raw.toIntOrNull() ?: return null
        return when (value) {
            0 -> 0
            in 1..StockSettingsService.MAX_PROXY_PORT -> value
            else -> null
        }
    }

    private fun readAiBaseUrl(): String {
        return StockSettingsService.normalizeAiBaseUrl(aiBaseUrlField.text)
    }

    private fun readAiApiKey(): String {
        return StockSettingsService.normalizeAiText(String(aiApiKeyField.password))
    }

    private fun readAiModel(): String {
        return StockSettingsService.normalizeAiText(aiModelBox.editor.item?.toString().orEmpty())
    }

    private fun setAiModel(value: String) {
        val normalized = StockSettingsService.normalizeAiText(value)
        if (normalized.isNotBlank() && !containsAiModel(normalized)) {
            aiModelBox.addItem(normalized)
        }
        aiModelBox.selectedItem = normalized
        aiModelBox.editor.item = normalized
    }

    private fun refreshAiModels() {
        val baseUrl = readAiBaseUrl()
        val apiKey = readAiApiKey()
        if (baseUrl.isBlank() || apiKey.isBlank()) {
            aiModelRefreshButton.toolTipText = "请先填写 AI 站点和 AI Key。"
            return
        }
        if (!StockSettingsService.isAllowedAiBaseUrl(baseUrl)) {
            aiModelRefreshButton.toolTipText = "AI 站点必须使用 HTTPS；本机 localhost/127.0.0.1 可使用 HTTP。"
            return
        }

        val modelBeforeRefresh = readAiModel()
        aiModelRefreshButton.isEnabled = false
        aiModelRefreshButton.text = "刷新中"
        scope.launch {
            val result = aiClient.listModels(
                StockAiConnectionSettings(
                    enabled = true,
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = modelBeforeRefresh.ifBlank { "model-probe" },
                    timeout = Duration.ofSeconds(maxOf(parseRequestTimeout() ?: settings.requestTimeoutSeconds, 8).toLong())
                )
            )
            runOnUiThread {
                aiModelRefreshButton.isEnabled = true
                aiModelRefreshButton.text = "刷新模型"
                result.fold(
                    onSuccess = { models ->
                        replaceAiModels(models, modelBeforeRefresh)
                        aiModelRefreshButton.toolTipText = "已加载 ${models.size} 个模型。"
                    },
                    onFailure = { error ->
                        aiModelRefreshButton.toolTipText =
                            "模型列表加载失败：${error.message ?: error::class.java.simpleName}"
                    }
                )
            }
        }
    }

    private fun replaceAiModels(models: List<String>, preferredModel: String) {
        val current = StockSettingsService.normalizeAiText(preferredModel)
        val selectableModels = preferredChatModels(models)
        val nextModel = DefaultComboBoxModel<String>()
        val values = buildList {
            if (current.isNotBlank()) add(current)
            addAll(selectableModels.filterNot { it == current })
        }.distinct()
        values.forEach(nextModel::addElement)
        aiModelBox.model = nextModel
        setAiModel(current.ifBlank { selectableModels.firstOrNull().orEmpty() })
    }

    private fun containsAiModel(model: String): Boolean {
        return (0 until aiModelBox.itemCount).any { aiModelBox.getItemAt(it) == model }
    }

    private fun preferredChatModels(models: List<String>): List<String> {
        val chatLike = models.filterNot { model ->
            val lower = model.lowercase()
            lower.contains("image") ||
                    lower.contains("audio") ||
                    lower.contains("realtime") ||
                    lower.contains("embedding") ||
                    lower.contains("tts")
        }
        return chatLike.ifEmpty { models }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
    }

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
