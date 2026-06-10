package com.stockplugin.data

internal object StockSymbolResolver {
    fun normalize(symbol: String): String = symbol.trim().uppercase()

    fun toWatchlistSymbol(symbol: String): String {
        val s = normalize(symbol)
        val code = s.substringAfter(".")
        return when {
            isIndexSecid(s, code) -> s
            (s.startsWith("0.") || s.startsWith("1.")) &&
                    code.length == 6 &&
                    code.all { it.isDigit() } -> code
            s.startsWith("116.") &&
                    code.length == 5 &&
                    code.all { it.isDigit() } -> code
            else -> s
        }
    }

    fun toEastMoneySecid(symbol: String): String {
        val s = normalize(symbol)
        val alias = when (s) {
            "大盘", "沪指", "上证", "上证指数" -> "1.000001"
            "创业板", "创业板指", "创业板指数" -> "0.399006"
            "深成指", "深证成指", "深证指数" -> "0.399001"
            "科创50", "科创板50" -> "1.000688"
            else -> null
        }
        if (alias != null) return alias

        return when {
            Regex("^\\d+\\..+").matches(s) -> s
            s.startsWith("BK") -> "90.$s"
            s.length == 6 && s.all { it.isDigit() } ->
                if (s.startsWith("6") || s.startsWith("5")) "1.$s" else "0.$s"
            s.length == 5 && s.all { it.isDigit() } -> "116.$s"
            else -> "105.$s"
        }
    }

    fun toTencentSymbol(symbol: String): String? {
        val marketSymbol = normalizeMarketSymbol(symbol)
        if (marketSymbol != null) return marketSymbol.toTencentPrefix() + marketSymbol.code
        val s = normalize(symbol)
        return when {
            s.length == 6 && s.all { it.isDigit() } ->
                if (s.startsWith("6") || s.startsWith("5")) "sh$s" else "sz$s"
            s.length == 5 && s.all { it.isDigit() } -> "hk$s"
            else -> null
        }
    }

    fun toSinaSymbol(symbol: String): String? {
        val marketSymbol = normalizeMarketSymbol(symbol)
        if (marketSymbol != null) {
            val prefix = marketSymbol.toSinaPrefix()
            return if (prefix.isBlank()) null else prefix + marketSymbol.code
        }
        val s = normalize(symbol)
        return when {
            s.length == 6 && s.all { it.isDigit() } ->
                if (s.startsWith("6") || s.startsWith("5")) "sh$s" else "sz$s"
            else -> null
        }
    }

    private fun normalizeMarketSymbol(symbol: String): EastMoneyMarketSymbol? {
        val s = normalize(symbol)
        val market = s.substringBefore(".", missingDelimiterValue = "")
        val code = s.substringAfter(".", missingDelimiterValue = "")
        return when {
            (market == "0" || market == "1") &&
                    code.length == 6 &&
                    code.all { it.isDigit() } -> EastMoneyMarketSymbol(market, code)
            market == "116" &&
                    code.length == 5 &&
                    code.all { it.isDigit() } -> EastMoneyMarketSymbol(market, code)
            else -> null
        }
    }

    private fun isIndexSecid(symbol: String, code: String): Boolean {
        return when {
            symbol.startsWith("1.") && code.length == 6 && code.startsWith("000") -> true
            symbol.startsWith("0.") && code.length == 6 && code.startsWith("399") -> true
            else -> false
        }
    }

    private fun EastMoneyMarketSymbol.toTencentPrefix(): String {
        return when (market) {
            "1" -> "sh"
            "0" -> "sz"
            "116" -> "hk"
            else -> ""
        }
    }

    private fun EastMoneyMarketSymbol.toSinaPrefix(): String {
        return when (market) {
            "1" -> "sh"
            "0" -> "sz"
            else -> ""
        }
    }

    private data class EastMoneyMarketSymbol(
        val market: String,
        val code: String
    )
}
