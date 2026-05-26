package com.stockplugin.service

import kotlinx.coroutines.*

class StockRefreshScheduler {

    companion object {
        const val TRADING_REFRESH_INTERVAL_SECONDS: Int = 1
    }

    private var refreshJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var isRefreshing = false
    private var onRefresh: (() -> Unit)? = null

    fun setRefreshCallback(callback: () -> Unit) {
        onRefresh = callback
    }

    fun start(intervalSeconds: Int) {
        stop()
        if (intervalSeconds <= 0) return

        refreshJob = scope.launch {
            while (isActive) {
                if (TradingSession.isAutoRefreshTime() && !isRefreshing) {
                    isRefreshing = true
                    try {
                        onRefresh?.invoke()
                    } catch (_: Exception) {
                    } finally {
                        isRefreshing = false
                    }
                }
                delay(TRADING_REFRESH_INTERVAL_SECONDS * 1000L)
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
