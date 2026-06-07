package com.stockplugin.data

import com.stockplugin.service.StockSettingsService
import java.time.Duration

internal data class HttpTransportSettings(
    val connectTimeout: Duration,
    val requestTimeout: Duration,
    val proxyHost: String?,
    val proxyPort: Int?
) {
    companion object {
        fun currentOrDefault(): HttpTransportSettings {
            val state = runCatching { StockSettingsService.getInstance().state }
                .getOrDefault(StockSettingsService.State())
            return from(state)
        }

        fun from(state: StockSettingsService.State): HttpTransportSettings {
            val timeoutSeconds = state.requestTimeoutSeconds.coerceAtLeast(1).toLong()
            val host = state.proxyHost.trim().takeIf { it.isNotEmpty() && state.proxyPort > 0 }
            return HttpTransportSettings(
                connectTimeout = Duration.ofSeconds(timeoutSeconds),
                requestTimeout = Duration.ofSeconds(timeoutSeconds),
                proxyHost = host,
                proxyPort = if (host != null) state.proxyPort else null
            )
        }
    }
}
