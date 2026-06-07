package com.stockplugin.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToLong

class MockStockDataProvider : StockDataProvider {

    private data class StockInfo(
        val name: String,
        val market: String,
        val previousClose: Double,
        val pinyin: String
    )

    private val stockDb = mapOf(
        "600519" to StockInfo("贵州茅台", "A-SHARE", 1680.00, "gzmt"),
        "000001" to StockInfo("平安银行", "A-SHARE", 12.50, "payh"),
        "000858" to StockInfo("五粮液", "A-SHARE", 155.00, "wly"),
        "601398" to StockInfo("工商银行", "A-SHARE", 5.20, "gsyh"),
        "600036" to StockInfo("招商银行", "A-SHARE", 35.80, "zsyh"),
        "601318" to StockInfo("中国平安", "A-SHARE", 48.60, "zgpa"),
        "000333" to StockInfo("美的集团", "A-SHARE", 62.30, "mdjt"),
        "002594" to StockInfo("比亚迪", "A-SHARE", 265.00, "byd"),
        "600900" to StockInfo("长江电力", "A-SHARE", 28.50, "cjdl"),
        "601012" to StockInfo("隆基绿能", "A-SHARE", 18.90, "ljln"),
        "AAPL"   to StockInfo("Apple Inc.", "US", 198.32, "aapl"),
        "TSLA"   to StockInfo("Tesla Inc.", "US", 342.10, "tsla"),
        "GOOGL"  to StockInfo("Alphabet Inc.", "US", 175.50, "googl"),
        "MSFT"   to StockInfo("Microsoft Corp.", "US", 430.20, "msft"),
        "NVDA"   to StockInfo("NVIDIA Corp.", "US", 135.80, "nvda"),
        "AMZN"   to StockInfo("Amazon.com Inc.", "US", 198.50, "amzn"),
        "META"   to StockInfo("Meta Platforms", "US", 525.00, "meta"),
        "NFLX"   to StockInfo("Netflix Inc.", "US", 480.00, "nflx"),
        "AMD"    to StockInfo("AMD Inc.", "US", 118.00, "amd"),
        "00700"  to StockInfo("腾讯控股", "HK", 378.40, "txkg"),
        "09988"  to StockInfo("阿里巴巴", "HK", 82.15, "albb"),
        "00005"  to StockInfo("汇丰控股", "HK", 62.30, "hskg"),
        "09888"  to StockInfo("百度集团", "HK", 95.60, "bdjt"),
        "09618"  to StockInfo("京东集团", "HK", 128.50, "jdjt"),
        "03690"  to StockInfo("美团", "HK", 145.20, "mt"),
    )

    // 固定基准价，用 symbol 的 hashCode 确定，同一股票每次启动一致
    private val basePriceCache = ConcurrentHashMap<String, StockInfo>()

    private fun resolveStock(symbol: String): StockInfo {
        return stockDb[symbol] ?: basePriceCache.getOrPut(symbol) {
            val hash = abs(symbol.hashCode())
            val market = when {
                symbol.all { it.isDigit() } && symbol.length == 6 -> "A-SHARE"
                symbol.all { it.isDigit() } && symbol.length == 5 -> "HK"
                else -> "US"
            }
            val priceRange = when (market) {
                "A-SHARE" -> 5.0 to 200.0
                "HK" -> 20.0 to 400.0
                else -> 30.0 to 500.0
            }
            val base = priceRange.first + (hash % 10000) / 10000.0 * (priceRange.second - priceRange.first)
            StockInfo(symbol, market, (base * 100).roundToLong() / 100.0, symbol.lowercase())
        }
    }

    // 用 symbol+日期 做 seed，同一天内同一股票涨跌幅一致
    private fun daySeed(symbol: String): Long {
        val dateStr = LocalDate.now().format(DateTimeFormatter.ISO_DATE)
        return (symbol + dateStr).hashCode().toLong()
    }

    override suspend fun search(keyword: String): List<StockSearchResult> {
        val kw = keyword.trim().lowercase()
        if (kw.isEmpty()) return emptyList()

        return stockDb.entries.mapNotNull { (symbol, info) ->
            val match = symbol.contains(kw, ignoreCase = true) ||
                    info.name.contains(kw, ignoreCase = true) ||
                    info.pinyin.contains(kw) ||
                    info.pinyin.startsWith(kw)
            if (match) StockSearchResult(symbol, info.name, info.market) else null
        }
    }

    override suspend fun getQuote(symbol: String): StockQuote {
        val info = resolveStock(symbol)
        val prevClose = info.previousClose

        // 同一天内基于 symbol+日期 的确定性的涨跌幅，小幅波动模拟实时
        val seed = daySeed(symbol)
        val baseChangeRatio = (seed % 601 - 300) / 10000.0   // -3% ~ +3%
        val tickJitter = (System.currentTimeMillis() / 5000 % 11 - 5) / 10000.0  // 微幅实时波动
        val changeRatio = baseChangeRatio + tickJitter

        val price = round2(prevClose * (1.0 + changeRatio))
        val change = round2(price - prevClose)
        val changePercent = round2(changeRatio * 100)
        val open = round2(prevClose * (1.0 + (seed % 201 - 100) / 10000.0))
        val high = round2(maxOf(price, open, prevClose) * (1.0 + (seed % 51) / 10000.0))
        val low = round2(minOf(price, open, prevClose) * (1.0 - (seed % 51) / 10000.0))
        val volume = 10_000_000L + seed % 90_000_000L
        val amount = round2(volume * price)

        return StockQuote(
            symbol = symbol,
            name = info.name,
            price = price,
            change = change,
            changePercent = changePercent,
            open = open,
            high = high,
            low = low,
            previousClose = prevClose,
            volume = volume,
            amount = amount,
            updatedAt = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        )
    }

    override suspend fun getKLine(symbol: String, period: KLinePeriod): List<KLinePoint> {
        val info = resolveStock(symbol)
        val prevClose = info.previousClose
        val seed = daySeed(symbol)
        val count = when (period) {
            KLinePeriod.DAY -> 60
            KLinePeriod.WEEK -> 52
            KLinePeriod.MONTH -> 24
        }
        val today = LocalDate.now()

        // 生成一条趋势线，从起点缓慢走向当前价位
        val trendStart = prevClose * (1.0 + (seed % 401 - 200) / 10000.0)
        return (0 until count).map { i ->
            val date = when (period) {
                KLinePeriod.DAY -> today.minusDays((count - i).toLong())
                KLinePeriod.WEEK -> today.minusWeeks((count - i).toLong())
                KLinePeriod.MONTH -> today.minusMonths((count - i).toLong())
            }
            val progress = i.toDouble() / count
            val trendPrice = trendStart + (prevClose - trendStart) * progress
            val barSeed = (symbol + date.toString()).hashCode().toLong()
            val noise = (barSeed % 401 - 200) / 10000.0 * prevClose
            val open = round2(trendPrice + noise * 0.5)
            val close = round2(trendPrice + noise)
            val high = round2(maxOf(open, close) + abs(noise) * 0.3)
            val low = round2(minOf(open, close) - abs(noise) * 0.3)
            KLinePoint(
                time = date.toString(),
                open = open,
                close = close,
                low = low,
                high = high,
                volume = 5_000_000L + barSeed % 75_000_000L
            )
        }
    }

    override suspend fun getIntraday(symbol: String): List<IntradayPoint> {
        val info = resolveStock(symbol)
        val prevClose = info.previousClose
        val seed = daySeed(symbol)

        // 模拟一条分时走势线：开盘后逐步走出趋势
        val trendDirection = (seed % 601 - 300) / 10000.0
        return (0..240).map { minute ->
            val totalMinutes = 9 * 60 + 30 + minute
            val hour = totalMinutes / 60
            val min = totalMinutes % 60
            val progress = minute / 240.0
            val trend = prevClose * trendDirection * progress
            val barSeed = (symbol + minute).hashCode().toLong()
            val noise = (barSeed % 201 - 100) / 10000.0 * prevClose * 0.3
            IntradayPoint(
                time = String.format("%02d:%02d", hour, min),
                price = round2(prevClose + trend + noise),
                volume = 100_000L + barSeed % 1_900_000L
            )
        }
    }

    override suspend fun getTradeDetails(symbol: String, limit: Int): List<TradeDetail> {
        val info = resolveStock(symbol)
        val count = limit.coerceIn(1, 100)
        val baseMinute = 14 * 60 + 60 - count

        return (0 until count).map { i ->
            val totalMinutes = baseMinute + i
            val hour = totalMinutes / 60
            val minute = totalMinutes % 60
            val seed = (symbol + "trade" + i).hashCode().toLong()
            val price = round2(info.previousClose * (1.0 + (seed % 201 - 100) / 10000.0))
            val volume = 1L + abs(seed % 500)
            TradeDetail(
                time = String.format("%02d:%02d:%02d", hour, minute, (i * 3) % 60),
                price = price,
                volume = volume,
                amount = round2(price * volume * 100),
                side = when (i % 3) {
                    0 -> "买盘"
                    1 -> "卖盘"
                    else -> "中性"
                }
            )
        }
    }

    override suspend fun getAuctionDetails(symbol: String): List<TradeDetail> {
        val info = resolveStock(symbol)
        return (0 until 20).map { i ->
            val minute = 15 + i / 4
            val second = (i % 4) * 10
            val price = round2(info.previousClose * (1.0 + (i - 10) / 10000.0))
            val volume = 10L + i * 3L
            TradeDetail(
                time = String.format("09:%02d:%02d", minute, second),
                price = price,
                volume = volume,
                amount = round2(price * volume * 100),
                side = if (i % 2 == 0) "买盘" else "卖盘"
            )
        }
    }

    override suspend fun getStockNews(symbol: String, name: String, limit: Int): List<NewsItem> {
        val displayName = name.ifBlank { resolveStock(symbol).name }
        return mockNews("$displayName 最新资讯", limit)
    }

    override suspend fun getHotNews(limit: Int): List<NewsItem> {
        return mockNews("市场热点", limit)
    }

    override suspend fun getAllNews(limit: Int): List<NewsItem> {
        return mockNews("财经快讯", limit)
    }

    private fun mockNews(prefix: String, limit: Int): List<NewsItem> {
        return (1..limit.coerceIn(1, 20)).map { index ->
            NewsItem(
                title = "$prefix $index",
                summary = "Mock 数据源生成的新闻摘要，用于离线演示和测试。",
                url = "",
                source = "Mock",
                time = LocalDateTime.now().minusMinutes(index.toLong()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            )
        }
    }

    private fun round2(v: Double): Double = (v * 100).roundToLong() / 100.0
}
