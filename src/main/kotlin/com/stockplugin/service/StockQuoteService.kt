package com.stockplugin.service

import com.intellij.openapi.application.ApplicationManager
import com.stockplugin.data.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class StockQuoteService {

    private val mockProvider = MockStockDataProvider()
    private val realProvider = HttpStockDataProvider()

    private fun provider(): StockDataProvider {
        return if (StockSettingsService.getInstance().useMockData) mockProvider else realProvider
    }

    suspend fun search(keyword: String): List<StockSearchResult> {
        return try { provider().search(keyword) } catch (_: Exception) { emptyList() }
    }

    suspend fun getQuote(symbol: String): Result<StockQuote> {
        return try { Result.success(provider().getQuote(symbol)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getKLine(symbol: String, period: KLinePeriod): Result<List<KLinePoint>> {
        return try { Result.success(provider().getKLine(symbol, period)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getIntraday(symbol: String): Result<List<IntradayPoint>> {
        return try { Result.success(provider().getIntraday(symbol)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getTradeDetails(symbol: String, limit: Int = 20): Result<List<TradeDetail>> {
        return try { Result.success(provider().getTradeDetails(symbol, limit)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getAuctionDetails(symbol: String): Result<List<TradeDetail>> {
        return try { Result.success(provider().getAuctionDetails(symbol)) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun refreshAllQuotes(symbols: List<String>): Map<String, Result<StockQuote>> {
        return coroutineScope {
            val semaphore = Semaphore(8)
            val requests = symbols.distinct().associateWith { symbol ->
                async { semaphore.withPermit { getQuote(symbol) } }
            }
            requests.mapValues { (_, quote) -> quote.await() }
        }
    }

    companion object {
        fun getInstance(): StockQuoteService =
            ApplicationManager.getApplication().getService(StockQuoteService::class.java)
    }
}
