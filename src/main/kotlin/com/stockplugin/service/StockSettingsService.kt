package com.stockplugin.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.util.xmlb.XmlSerializerUtil
import java.net.URI

@State(name = "StockSettings", storages = [Storage("stock-settings.xml")])
class StockSettingsService internal constructor(
    private val aiSecretStore: AiSecretStore = PasswordSafeAiSecretStore()
) : PersistentStateComponent<StockSettingsService.State> {

    private var state = State()
    private var transientAiApiKey: String = ""

    data class State(
        var defaultMarket: String = "A-SHARE",
        var autoRefresh: Boolean = true,
        var refreshIntervalSeconds: Int = DEFAULT_REFRESH_INTERVAL_SECONDS,
        var redUpGreenDown: Boolean = true,
        var dataSourceBaseUrl: String = "http://localhost:8080",
        var requestTimeoutSeconds: Int = 4,
        var useMockData: Boolean = false,
        var proxyHost: String = "",
        var proxyPort: Int = 0,
        var aiAnalysisEnabled: Boolean = false,
        var aiBaseUrl: String = "",
        var aiApiKey: String = "",
        var aiModel: String = ""
    )

    override fun getState(): State = state
    override fun loadState(state: State) {
        XmlSerializerUtil.copyBean(state, this.state)
        normalizeState()
        migrateAiApiKeyToSecretStore()
    }

    var defaultMarket: String
        get() = state.defaultMarket
        set(value) { state.defaultMarket = value }

    var autoRefresh: Boolean
        get() = state.autoRefresh
        set(value) { state.autoRefresh = value }

    var refreshIntervalSeconds: Int
        get() = normalizeRefreshIntervalSeconds(state.refreshIntervalSeconds)
        set(value) { state.refreshIntervalSeconds = normalizeRefreshIntervalSeconds(value) }

    var redUpGreenDown: Boolean
        get() = state.redUpGreenDown
        set(value) { state.redUpGreenDown = value }

    var dataSourceBaseUrl: String
        get() = state.dataSourceBaseUrl
        set(value) { state.dataSourceBaseUrl = value }

    var requestTimeoutSeconds: Int
        get() = normalizeRequestTimeoutSeconds(state.requestTimeoutSeconds)
        set(value) { state.requestTimeoutSeconds = normalizeRequestTimeoutSeconds(value) }

    var useMockData: Boolean
        get() = state.useMockData
        set(value) { state.useMockData = value }

    var proxyHost: String
        get() = state.proxyHost
        set(value) { state.proxyHost = value }

    var proxyPort: Int
        get() = normalizeProxyPort(state.proxyPort)
        set(value) { state.proxyPort = normalizeProxyPort(value) }

    var aiAnalysisEnabled: Boolean
        get() = state.aiAnalysisEnabled
        set(value) { state.aiAnalysisEnabled = value }

    var aiBaseUrl: String
        get() = state.aiBaseUrl
        set(value) { state.aiBaseUrl = normalizeAiBaseUrl(value) }

    var aiApiKey: String
        get() = readAiApiKey()
        set(value) { writeAiApiKey(value) }

    var aiModel: String
        get() = state.aiModel
        set(value) { state.aiModel = normalizeAiText(value) }

    private fun normalizeState() {
        state.refreshIntervalSeconds = normalizeRefreshIntervalSeconds(state.refreshIntervalSeconds)
        state.requestTimeoutSeconds = normalizeRequestTimeoutSeconds(state.requestTimeoutSeconds)
        state.proxyHost = state.proxyHost.trim()
        state.proxyPort = normalizeProxyPort(state.proxyPort)
        state.aiBaseUrl = normalizeAiBaseUrl(state.aiBaseUrl)
        state.aiApiKey = normalizeAiText(state.aiApiKey)
        state.aiModel = normalizeAiText(state.aiModel)
    }

    private fun readAiApiKey(): String {
        return aiSecretStore.read()
            .ifBlank { transientAiApiKey }
            .ifBlank { state.aiApiKey.trim() }
    }

    private fun writeAiApiKey(value: String) {
        val trimmed = normalizeAiText(value)
        transientAiApiKey = trimmed
        state.aiApiKey = ""
        aiSecretStore.write(trimmed)
    }

    private fun migrateAiApiKeyToSecretStore() {
        val legacyKey = state.aiApiKey
        if (legacyKey.isBlank()) return
        transientAiApiKey = legacyKey
        state.aiApiKey = ""
        aiSecretStore.write(legacyKey)
    }

    companion object {
        const val MIN_REFRESH_INTERVAL_SECONDS: Int = 1
        const val DEFAULT_REFRESH_INTERVAL_SECONDS: Int = 5
        const val MIN_REQUEST_TIMEOUT_SECONDS: Int = 1
        const val MAX_PROXY_PORT: Int = 65_535

        fun getInstance(): StockSettingsService =
            ApplicationManager.getApplication().getService(StockSettingsService::class.java)

        fun normalizeRefreshIntervalSeconds(value: Int): Int {
            return value.coerceAtLeast(MIN_REFRESH_INTERVAL_SECONDS)
        }

        fun normalizeRequestTimeoutSeconds(value: Int): Int {
            return value.coerceAtLeast(MIN_REQUEST_TIMEOUT_SECONDS)
        }

        fun normalizeProxyPort(value: Int): Int {
            return if (value in 1..MAX_PROXY_PORT) value else 0
        }

        fun normalizeAiBaseUrl(value: String): String {
            return normalizeAiText(value).trimEnd('/')
        }

        fun normalizeAiText(value: String): String {
            return value.trim()
        }

        fun isAllowedAiBaseUrl(value: String): Boolean {
            val uri = runCatching { URI(normalizeAiBaseUrl(value)) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            return scheme == "https" || (scheme == "http" && host in LOOPBACK_AI_HOSTS)
        }

        private val LOOPBACK_AI_HOSTS = setOf("localhost", "127.0.0.1", "::1")
    }
}

internal interface AiSecretStore {
    fun read(): String
    fun write(value: String): Boolean
}

internal class PasswordSafeAiSecretStore : AiSecretStore {
    override fun read(): String {
        return runCatching {
            PasswordSafe.instance.getPassword(AI_API_KEY_ATTRIBUTES)
        }.getOrNull()?.trim().orEmpty()
    }

    override fun write(value: String): Boolean {
        return runCatching {
            PasswordSafe.instance.setPassword(AI_API_KEY_ATTRIBUTES, value)
            true
        }.getOrDefault(false)
    }

    private companion object {
        private val AI_API_KEY_ATTRIBUTES = CredentialAttributes(
            "Stock Quote Viewer AI API Key",
            "stock-ai"
        )
    }
}
