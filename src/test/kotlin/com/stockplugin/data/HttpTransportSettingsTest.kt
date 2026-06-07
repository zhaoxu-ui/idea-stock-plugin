package com.stockplugin.data

import com.stockplugin.service.StockSettingsService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpTransportSettingsTest {

    @Test
    fun `uses configured request timeout for connect and request timeouts`() {
        val state = StockSettingsService.State(requestTimeoutSeconds = 15)

        val settings = HttpTransportSettings.from(state)

        assertEquals(15, settings.connectTimeout.seconds)
        assertEquals(15, settings.requestTimeout.seconds)
    }

    @Test
    fun `clamps invalid timeout to at least one second`() {
        val state = StockSettingsService.State(requestTimeoutSeconds = 0)

        val settings = HttpTransportSettings.from(state)

        assertEquals(1, settings.requestTimeout.seconds)
    }

    @Test
    fun `falls back to default settings outside IntelliJ application context`() {
        val settings = HttpTransportSettings.currentOrDefault()

        assertEquals(10, settings.requestTimeout.seconds)
        assertNull(settings.proxyHost)
    }

    @Test
    fun `uses proxy only when host and port are both valid`() {
        val configured = StockSettingsService.State(proxyHost = "127.0.0.1", proxyPort = 7890)
        val missingHost = StockSettingsService.State(proxyHost = "", proxyPort = 7890)
        val missingPort = StockSettingsService.State(proxyHost = "127.0.0.1", proxyPort = 0)

        assertEquals("127.0.0.1", HttpTransportSettings.from(configured).proxyHost)
        assertEquals(7890, HttpTransportSettings.from(configured).proxyPort)
        assertNull(HttpTransportSettings.from(missingHost).proxyHost)
        assertNull(HttpTransportSettings.from(missingPort).proxyHost)
    }
}
