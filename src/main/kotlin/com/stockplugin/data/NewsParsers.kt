package com.stockplugin.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object NewsParsers {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val timeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val marketZone = ZoneId.of("Asia/Shanghai")

    fun parseTonghuashunNews(body: String, limit: Int): List<NewsItem> {
        return parseTonghuashunNews(body, limit) { _, _, _ -> true }
    }

    fun parseTonghuashunStockNews(body: String, stockCode: String, stockName: String, limit: Int): List<NewsItem> {
        return parseTonghuashunNews(body, limit) { obj, title, summary ->
            matchesStock(obj, title, summary, stockCode, stockName)
        }
    }

    private fun parseTonghuashunNews(
        body: String,
        limit: Int,
        include: (JsonObject, title: String, summary: String) -> Boolean
    ): List<NewsItem> {
        val root = parseJsonObjectOrNull(body) ?: return emptyList()
        val list = root["data"]?.jsonObject?.get("list")?.jsonArray ?: return emptyList()
        return list.asSequence().mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val title = obj.string("title")
                ?.cleanText()
                ?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val summary = (obj.string("digest") ?: obj.string("short") ?: "").cleanText()
            if (!include(obj, title, summary)) return@mapNotNull null
            val url = obj.string("url") ?: obj.string("shareUrl") ?: ""
            NewsItem(
                title = title,
                summary = summary,
                url = url,
                source = "同花顺",
                time = formatEpochSeconds(obj.string("ctime")?.toLongOrNull())
            )
        }.take(limit).toList()
    }

    fun parseSinaFeedNews(body: String, limit: Int): List<NewsItem> {
        val root = parseJsonObjectOrNull(body) ?: return emptyList()
        val list = root["result"]?.jsonObject
            ?.get("data")?.jsonObject
            ?.get("feed")?.jsonObject
            ?.get("list")?.jsonArray ?: return emptyList()
        return list.asSequence().mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val title = obj.string("rich_text")
                ?.cleanText()
                ?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            NewsItem(
                title = title,
                summary = "",
                url = obj.string("docurl") ?: parseDocUrlFromExt(obj.string("ext")) ?: "",
                source = "新浪财经",
                time = obj.string("create_time") ?: obj.string("update_time") ?: ""
            )
        }.take(limit).toList()
    }

    fun parseSinaStockNewsHtml(body: String, limit: Int): List<NewsItem> {
        val pattern = Regex(
            """(\d{4}-\d{2}-\d{2})(?:&nbsp;|\s)+(\d{2}:\d{2}).*?<a[^>]+href=['"]([^'"]+)['"][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        return pattern.findAll(body)
            .mapNotNull { match ->
                val title = match.groupValues[4].cleanText()
                if (title.isBlank()) return@mapNotNull null
                NewsItem(
                    title = title,
                    summary = "",
                    url = match.groupValues[3],
                    source = "新浪财经",
                    time = "${match.groupValues[1]} ${match.groupValues[2]}:00"
                )
            }
            .take(limit)
            .toList()
    }

    fun parseXueqiuNews(body: String, limit: Int): List<NewsItem> {
        val root = parseJsonObjectOrNull(body) ?: return emptyList()
        val list = when {
            root["list"] is JsonArray -> root["list"]!!.jsonArray
            root["statuses"] is JsonArray -> root["statuses"]!!.jsonArray
            root["data"] is JsonArray -> root["data"]!!.jsonArray
            root["data"] is JsonObject && root["data"]!!.jsonObject["list"] is JsonArray ->
                root["data"]!!.jsonObject["list"]!!.jsonArray
            else -> return emptyList()
        }
        return list.asSequence().mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val title = (obj.string("title")
                ?: obj.string("description")
                ?: obj.string("text")
                ?: obj.string("rawTitle"))
                ?.cleanText()
                ?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            NewsItem(
                title = title,
                summary = obj.string("description")?.cleanText()?.takeIf { it != title } ?: "",
                url = obj.string("target") ?: obj.string("url") ?: "",
                source = "雪球",
                time = formatEpochMillis(obj.string("created_at")?.toLongOrNull())
            )
        }.take(limit).toList()
    }

    fun dedupe(items: List<NewsItem>): List<NewsItem> {
        return items.distinctBy(::dedupeKey)
    }

    fun dedupeKey(item: NewsItem): String {
        return item.url.ifBlank { item.title }.lowercase()
    }

    fun sortNewestFirst(items: List<NewsItem>): List<NewsItem> {
        return items.sortedByDescending { epochMillisOrNull(it.time) ?: Long.MIN_VALUE }
    }

    private fun parseJsonObjectOrNull(body: String): JsonObject? {
        return runCatching {
            val cleaned = body.trim().removePrefix("\uFEFF").trim()
            val jsonText = if (cleaned.startsWith("{")) {
                cleaned
            } else {
                val start = cleaned.indexOf('{')
                val end = cleaned.lastIndexOf('}')
                if (start >= 0 && end > start) cleaned.substring(start, end + 1) else return null
            }
            json.parseToJsonElement(jsonText).jsonObject
        }.getOrNull()
    }

    private fun parseDocUrlFromExt(ext: String?): String? {
        if (ext.isNullOrBlank()) return null
        return runCatching {
            json.parseToJsonElement(ext).jsonObject.string("docurl")
        }.getOrNull()
    }

    private fun matchesStock(obj: JsonObject, title: String, summary: String, stockCode: String, stockName: String): Boolean {
        val code = stockCode.trim()
        val name = stockName.trim()
        val text = "$title $summary"
        if (code.isNotBlank() && text.contains(code)) return true
        if (name.length >= 2 && text.contains(name)) return true

        val stockArrays = listOfNotNull(obj["stock"] as? JsonArray, obj["stocks"] as? JsonArray)
        return stockArrays.any { array ->
            array.any { elem ->
                runCatching {
                    val stock = elem.jsonObject
                    val itemCode = stock.string("stockCode")
                        ?: stock.string("code")
                        ?: stock.string("symbol")
                    val itemName = stock.string("name")
                    (code.isNotBlank() && itemCode == code) ||
                            (name.isNotBlank() && itemName == name)
                }.getOrDefault(false)
            }
        }
    }

    private fun JsonObject.string(key: String): String? {
        return runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
    }

    private fun String.cleanText(): String {
        return replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun formatEpochSeconds(value: Long?): String {
        if (value == null || value <= 0) return ""
        return Instant.ofEpochSecond(value)
            .atZone(marketZone)
            .format(timeFormatter)
    }

    private fun formatEpochMillis(value: Long?): String {
        if (value == null || value <= 0) return ""
        return Instant.ofEpochMilli(value)
            .atZone(marketZone)
            .format(timeFormatter)
    }

    private fun epochMillisOrNull(value: String): Long? {
        val time = value.trim()
        if (time.isBlank()) return null
        return runCatching {
            LocalDateTime.parse(time, timeFormatter)
                .atZone(marketZone)
                .toInstant()
                .toEpochMilli()
        }.getOrNull() ?: runCatching {
            LocalDate.parse(time, DateTimeFormatter.ISO_LOCAL_DATE)
                .atStartOfDay(marketZone)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }
}
