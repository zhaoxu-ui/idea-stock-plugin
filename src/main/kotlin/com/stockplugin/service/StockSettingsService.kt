package com.stockplugin.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil

@State(name = "StockSettings", storages = [Storage("stock-settings.xml")])
class StockSettingsService : PersistentStateComponent<StockSettingsService.State> {

    private var state = State()

    data class State(
        var defaultMarket: String = "A-SHARE",
        var autoRefresh: Boolean = true,
        var refreshIntervalSeconds: Int = 1,
        var redUpGreenDown: Boolean = true,
        var dataSourceBaseUrl: String = "http://localhost:8080",
        var requestTimeoutSeconds: Int = 10,
        var useMockData: Boolean = false,
        var proxyHost: String = "",
        var proxyPort: Int = 0
    )

    override fun getState(): State = state
    override fun loadState(state: State) {
        XmlSerializerUtil.copyBean(state, this.state)
    }

    var defaultMarket: String
        get() = state.defaultMarket
        set(value) { state.defaultMarket = value }

    var autoRefresh: Boolean
        get() = state.autoRefresh
        set(value) { state.autoRefresh = value }

    var refreshIntervalSeconds: Int
        get() = state.refreshIntervalSeconds
        set(value) { state.refreshIntervalSeconds = value }

    var redUpGreenDown: Boolean
        get() = state.redUpGreenDown
        set(value) { state.redUpGreenDown = value }

    var dataSourceBaseUrl: String
        get() = state.dataSourceBaseUrl
        set(value) { state.dataSourceBaseUrl = value }

    var requestTimeoutSeconds: Int
        get() = state.requestTimeoutSeconds
        set(value) { state.requestTimeoutSeconds = value }

    var useMockData: Boolean
        get() = state.useMockData
        set(value) { state.useMockData = value }

    var proxyHost: String
        get() = state.proxyHost
        set(value) { state.proxyHost = value }

    var proxyPort: Int
        get() = state.proxyPort
        set(value) { state.proxyPort = value }

    companion object {
        fun getInstance(): StockSettingsService =
            ApplicationManager.getApplication().getService(StockSettingsService::class.java)
    }
}
