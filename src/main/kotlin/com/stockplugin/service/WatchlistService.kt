package com.stockplugin.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil
import com.stockplugin.data.StockSymbolResolver

@State(name = "StockWatchlist", storages = [Storage("stock-watchlist.xml")])
class WatchlistService : PersistentStateComponent<WatchlistService.State> {

    private var state = State()

    data class State(
        var symbols: List<String> = emptyList()
    )

    override fun getState(): State = state
    override fun loadState(state: State) {
        this.state = State(normalizeSymbols(state.symbols))
    }

    val watchlist: List<String> get() = state.symbols

    fun addSymbol(symbol: String): Boolean {
        val normalized = normalizeSymbol(symbol)
        if (normalized.isEmpty() || normalized in state.symbols) return false
        if (state.symbols.size >= MAX_WATCHLIST_SYMBOLS) return false
        state.symbols = state.symbols + normalized
        return true
    }

    fun removeSymbol(symbol: String) {
        val normalized = normalizeSymbol(symbol)
        state.symbols = state.symbols.filterNot { it == normalized }
    }

    private fun normalizeSymbols(symbols: List<String>): List<String> {
        return symbols.map(::normalizeSymbol).filter { it.isNotEmpty() }.distinct().take(MAX_WATCHLIST_SYMBOLS)
    }

    private fun normalizeSymbol(symbol: String): String {
        return StockSymbolResolver.toWatchlistSymbol(symbol)
    }

    companion object {
        internal const val MAX_WATCHLIST_SYMBOLS = 200

        fun getInstance(): WatchlistService =
            ApplicationManager.getApplication().getService(WatchlistService::class.java)
    }
}
