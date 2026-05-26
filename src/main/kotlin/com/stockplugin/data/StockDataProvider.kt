package com.stockplugin.data

interface StockDataProvider {
    suspend fun search(keyword: String): List<StockSearchResult>
    suspend fun getQuote(symbol: String): StockQuote
    suspend fun getKLine(symbol: String, period: KLinePeriod): List<KLinePoint>
    suspend fun getIntraday(symbol: String): List<IntradayPoint>
    suspend fun getTradeDetails(symbol: String, limit: Int = 20): List<TradeDetail>
    suspend fun getAuctionDetails(symbol: String): List<TradeDetail>
}
