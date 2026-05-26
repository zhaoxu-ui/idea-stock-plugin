package com.stockplugin.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil

@State(name = "StockWatchlist", storages = [Storage("stock-watchlist.xml")])
class WatchlistService : PersistentStateComponent<WatchlistService.State> {

    private var state = State()

    data class State(
        var symbols: List<String> = emptyList()
    )

    override fun getState(): State = state
    override fun loadState(state: State) {
        this.state = state
    }

    val watchlist: List<String> get() = state.symbols

    fun addSymbol(symbol: String): Boolean {
        val normalized = symbol.trim().uppercase()
        if (normalized.isEmpty() || normalized in state.symbols) return false
        state.symbols = state.symbols + normalized
        return true
    }

    fun removeSymbol(symbol: String) {
        state.symbols = state.symbols.filterNot { it == symbol.uppercase() }
    }

    companion object {
        fun getInstance(): WatchlistService =
            ApplicationManager.getApplication().getService(WatchlistService::class.java)
    }
}
