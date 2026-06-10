package com.stockplugin.service

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StockSettingsServiceTest {

    @BeforeTest
    @AfterTest
    fun clearStoredAiKey() {
        StockSettingsService().aiApiKey = ""
    }

    @Test
    fun `defaults to a moderate auto refresh interval`() {
        val service = StockSettingsService()

        assertEquals(5, service.refreshIntervalSeconds)
    }

    @Test
    fun `normalizes invalid network settings at service boundary`() {
        val service = StockSettingsService()

        service.requestTimeoutSeconds = -5
        service.proxyPort = 70_000

        assertEquals(1, service.requestTimeoutSeconds)
        assertEquals(0, service.proxyPort)
    }

    @Test
    fun `normalizes loaded network settings from persisted state`() {
        val service = StockSettingsService()

        service.loadState(
            StockSettingsService.State(
                refreshIntervalSeconds = -10,
                requestTimeoutSeconds = 0,
                proxyPort = 70_000
            )
        )

        assertEquals(StockSettingsService.MIN_REFRESH_INTERVAL_SECONDS, service.refreshIntervalSeconds)
        assertEquals(1, service.requestTimeoutSeconds)
        assertEquals(0, service.proxyPort)
    }

    @Test
    fun `defaults cloud ai analysis to disabled and incomplete`() {
        val service = StockSettingsService()

        assertEquals(false, service.aiAnalysisEnabled)
        assertEquals("", service.aiBaseUrl)
        assertEquals("", service.aiApiKey)
        assertEquals("", service.aiModel)
    }

    @Test
    fun `normalizes cloud ai settings at service boundary`() {
        val service = StockSettingsService()

        service.aiAnalysisEnabled = true
        service.aiBaseUrl = "  https://api.example.com///  "
        service.aiApiKey = "  sk-test  "
        service.aiModel = "  deepseek-chat  "

        assertEquals(true, service.aiAnalysisEnabled)
        assertEquals("https://api.example.com", service.aiBaseUrl)
        assertEquals("sk-test", service.aiApiKey)
        assertEquals("deepseek-chat", service.aiModel)
    }

    @Test
    fun `normalizes loaded cloud ai endpoint and model`() {
        val service = StockSettingsService()

        service.loadState(
            StockSettingsService.State(
                aiAnalysisEnabled = true,
                aiBaseUrl = "  https://api.example.com/v1///  ",
                aiModel = "  qwen-plus  "
            )
        )

        assertEquals(true, service.aiAnalysisEnabled)
        assertEquals("https://api.example.com/v1", service.aiBaseUrl)
        assertEquals("qwen-plus", service.aiModel)
    }

    @Test
    fun `validates cloud ai endpoint schemes before bearer token use`() {
        assertTrue(StockSettingsService.isAllowedAiBaseUrl("https://api.example.com/v1"))
        assertTrue(StockSettingsService.isAllowedAiBaseUrl("http://localhost:11434/v1"))
        assertTrue(StockSettingsService.isAllowedAiBaseUrl("http://127.0.0.1:11434/v1"))
        assertFalse(StockSettingsService.isAllowedAiBaseUrl("http://api.example.com/v1"))
        assertFalse(StockSettingsService.isAllowedAiBaseUrl("file:///tmp/ai"))
        assertFalse(StockSettingsService.isAllowedAiBaseUrl("not a url"))
    }

    @Test
    fun `migrates loaded cloud ai key into secret store when available`() {
        val secretStore = FakeAiSecretStore()
        val service = StockSettingsService(secretStore)

        service.loadState(StockSettingsService.State(aiApiKey = "  sk-legacy  "))

        assertEquals("sk-legacy", service.aiApiKey)
        assertEquals("sk-legacy", secretStore.password)
        assertEquals("", service.state.aiApiKey)
    }

    @Test
    fun `keeps loaded cloud ai key in memory only when secret store is unavailable`() {
        val service = StockSettingsService(FakeAiSecretStore(acceptWrites = false))

        service.loadState(StockSettingsService.State(aiApiKey = "  sk-legacy  "))

        assertEquals("sk-legacy", service.aiApiKey)
        assertEquals("", service.state.aiApiKey)
    }

    @Test
    fun `does not persist newly entered cloud ai key when secret store is unavailable`() {
        val service = StockSettingsService(FakeAiSecretStore(acceptWrites = false))

        service.aiApiKey = "  sk-session  "

        assertEquals("sk-session", service.aiApiKey)
        assertEquals("", service.state.aiApiKey)
    }

    private class FakeAiSecretStore(
        private val acceptWrites: Boolean = true
    ) : AiSecretStore {
        var password: String = ""

        override fun read(): String {
            return password
        }

        override fun write(value: String): Boolean {
            if (!acceptWrites) return false
            password = value
            return true
        }
    }
}
