package com.stockplugin.service

import kotlinx.coroutines.*

class StockRefreshScheduler(
    private val isAutoRefreshTime: () -> Boolean = { TradingSession.isAutoRefreshTime() }
) {

    companion object {
        fun normalizeIntervalSeconds(intervalSeconds: Int): Int {
            return StockSettingsService.normalizeRefreshIntervalSeconds(intervalSeconds)
        }
    }

    private var refreshJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var onRefresh: (() -> Unit)? = null

    fun setRefreshCallback(callback: () -> Unit) {
        onRefresh = callback
    }

    fun start(intervalSeconds: Int) {
        stop()
        val refreshIntervalSeconds = normalizeIntervalSeconds(intervalSeconds)

        refreshJob = scope.launch {
            delay(refreshIntervalSeconds * 1000L)
            while (isActive) {
                if (isAutoRefreshTime()) {
                    try {
                        onRefresh?.invoke()
                    } catch (_: Exception) {
                    }
                }
                delay(refreshIntervalSeconds * 1000L)
            }
        }
    }

    fun stop() {
        refreshJob?.cancel()
        refreshJob = null
    }

    fun restart() {
        val settings = StockSettingsService.getInstance()
        if (settings.autoRefresh) {
            start(settings.refreshIntervalSeconds)
        } else {
            stop()
        }
    }

    fun destroy() {
        stop()
        scope.cancel()
    }
}
