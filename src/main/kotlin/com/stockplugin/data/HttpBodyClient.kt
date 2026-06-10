package com.stockplugin.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.Charset
import java.util.concurrent.CompletionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal interface HttpBodyClient {
    suspend fun getBody(urls: List<String>, symbol: String): String
}

internal class JavaHttpBodyClient : HttpBodyClient {
    @Volatile private var cachedClient: ClientCache? = null

    override suspend fun getBody(urls: List<String>, symbol: String): String {
        val transportSettings = HttpTransportSettings.currentOrDefault()
        val client = clientFor(transportSettings)
        var lastError: Exception? = null

        urls.forEach { url ->
            currentCoroutineContext().ensureActive()
            try {
                val uri = URI.create(url)
                val request = HttpRequest.newBuilder(uri)
                    .timeout(transportSettings.requestTimeout)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json,text/html,application/xhtml+xml,text/plain,*/*")
                    .header("Referer", refererFor(uri.host))
                    .GET()
                    .build()
                val response = client.sendCancellable(request)
                currentCoroutineContext().ensureActive()
                if (response.statusCode() !in 200..299) {
                    lastError = RuntimeException("HTTP ${response.statusCode()}")
                    return@forEach
                }
                val body = decodeBody(response, url)
                if (body.isNotBlank()) return body
                lastError = RuntimeException("empty response")
            } catch (e: CancellationException) {
                throw e
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw CancellationException("HTTP request interrupted")
            } catch (e: Exception) {
                lastError = e
            }
        }

        throw RuntimeException("接口无响应或响应不完整: $symbol", lastError)
    }

    private fun decodeBody(response: HttpResponse<ByteArray>, url: String): String {
        val contentType = response.headers().firstValue("Content-Type").orElse("")
        val charsetName = Regex("charset=([^;]+)", RegexOption.IGNORE_CASE)
            .find(contentType)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            ?.trim('"')
        val charset = runCatching {
            when {
                charsetName != null -> Charset.forName(charsetName)
                url.contains("vip.stock.finance.sina.com.cn/corp/go.php/vCB_AllNewsStock") -> Charset.forName("GB18030")
                else -> Charsets.UTF_8
            }
        }.getOrDefault(Charsets.UTF_8)
        return String(response.body(), charset)
    }

    private suspend fun HttpClient.sendCancellable(request: HttpRequest): HttpResponse<ByteArray> {
        return suspendCancellableCoroutine { continuation ->
            val future = sendAsync(request, HttpResponse.BodyHandlers.ofByteArray())
            continuation.invokeOnCancellation { future.cancel(true) }
            future.whenComplete { response, error ->
                if (!continuation.isActive) return@whenComplete
                if (error == null) {
                    continuation.resume(response)
                } else {
                    val cause = if (error is CompletionException && error.cause != null) error.cause!! else error
                    if (cause is java.util.concurrent.CancellationException) {
                        continuation.resumeWithException(CancellationException("HTTP request cancelled"))
                    } else {
                        continuation.resumeWithException(cause)
                    }
                }
            }
        }
    }

    @Synchronized
    private fun clientFor(settings: HttpTransportSettings): HttpClient {
        val cached = cachedClient
        if (cached?.settings == settings) return cached.client

        val builder = HttpClient.newBuilder()
            .connectTimeout(settings.connectTimeout)
            .followRedirects(HttpClient.Redirect.NORMAL)
        if (settings.proxyHost != null && settings.proxyPort != null) {
            builder.proxy(ProxySelector.of(InetSocketAddress(settings.proxyHost, settings.proxyPort)))
        }

        val next = ClientCache(settings, builder.build())
        cachedClient = next
        return next.client
    }

    private fun refererFor(host: String?): String {
        return when {
            host?.contains("10jqka.com.cn") == true -> "https://news.10jqka.com.cn/"
            host?.contains("sina.com.cn") == true || host?.contains("sina.cn") == true -> "https://finance.sina.com.cn/"
            host?.contains("xueqiu.com") == true -> "https://xueqiu.com/"
            else -> "https://finance.sina.com.cn/"
        }
    }

    private companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/126.0 Safari/537.36"
    }

    private data class ClientCache(
        val settings: HttpTransportSettings,
        val client: HttpClient
    )
}
