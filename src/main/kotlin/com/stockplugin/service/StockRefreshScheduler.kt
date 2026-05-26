package com.stockplugin.service

import kotlinx.coroutines.*

class StockRefreshScheduler {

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
                if (!isRefreshing) {
                    isRefreshing = true
                    try {
                        onRefresh?.invoke()
                    } catch (_: Exception) {
                    } finally {
                        isRefreshing = false
                    }
                }
                delay(intervalSeconds * 1000L)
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
