package com.stockplugin.data

internal object StockSymbolResolver {
    fun normalize(symbol: String): String = symbol.trim().uppercase()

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
        val s = normalize(symbol)
        return when {
            s.length == 6 && s.all { it.isDigit() } ->
                if (s.startsWith("6") || s.startsWith("5")) "sh$s" else "sz$s"
            s.length == 5 && s.all { it.isDigit() } -> "hk$s"
            else -> null
        }
    }

    fun toSinaSymbol(symbol: String): String? {
        val s = normalize(symbol)
        return when {
            s.length == 6 && s.all { it.isDigit() } ->
                if (s.startsWith("6") || s.startsWith("5")) "sh$s" else "sz$s"
            else -> null
        }
    }
}
