package com.stockplugin.ai

import com.stockplugin.data.HttpTransportSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpRequest as JavaHttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.time.Duration
import java.util.concurrent.CompletionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class OpenAiCompatibleStockAiClient(
    private val transport: StockAiHttpTransport = JavaStockAiHttpTransport()
) : StockAiClient {
    suspend fun listModels(settings: StockAiConnectionSettings): Result<List<String>> {
        return try {
            val response = transport.get(
                StockAiHttpRequest(
                    url = v1Url(settings.baseUrl, "models"),
                    headers = bearerHeaders(settings.apiKey),
                    timeout = settings.timeout
                )
            )
            if (response.statusCode !in 200..299) {
                return Result.failure(response.toHttpException())
            }
            val decoded = json.decodeFromString(ModelListResponse.serializer(), response.body)
            Result.success(
                decoded.data
                    .mapNotNull { it.id?.trim()?.takeIf(String::isNotBlank) }
                    .distinct()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun complete(
        settings: StockAiConnectionSettings,
        prompt: StockAiPrompt
    ): Result<StockAiCompletion> {
        return try {
            val requestBody = json.encodeToString(
                ChatCompletionRequest.serializer(),
                ChatCompletionRequest(
                    model = settings.model,
                    messages = listOf(
                        ChatMessage(role = "system", content = prompt.system),
                        ChatMessage(role = "user", content = prompt.user)
                    )
                )
            )
            val response = transport.post(
                StockAiHttpRequest(
                    url = v1Url(settings.baseUrl, "chat/completions"),
                    headers = bearerHeaders(settings.apiKey) + ("Content-Type" to "application/json"),
                    body = requestBody,
                    timeout = settings.timeout
                )
            )
            if (response.statusCode !in 200..299) {
                return Result.failure(response.toHttpException())
            }
            val decoded = json.decodeFromString(ChatCompletionResponse.serializer(), response.body)
            val content = decoded.choices
                .firstOrNull()
                ?.message
                ?.content
                ?.trim()
                .orEmpty()
            if (content.isBlank()) {
                Result.failure(RuntimeException("AI response empty"))
            } else {
                Result.success(StockAiCompletion(content))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun v1Url(baseUrl: String, path: String): String {
        val normalized = baseUrl.trim().trimEnd('/')
        val uri = try {
            URI.create(normalized)
        } catch (e: IllegalArgumentException) {
            throw RuntimeException("AI endpoint URL is invalid")
        }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme == null || host == null) {
            throw RuntimeException("AI endpoint URL is invalid")
        }
        if (scheme != "https" && !(scheme == "http" && isLocalHost(host))) {
            throw RuntimeException("AI endpoint must use HTTPS unless it is a localhost model service")
        }
        val root = if (normalized.endsWith("/v1")) {
            normalized
        } else {
            "$normalized/v1"
        }
        return "$root/${path.trimStart('/')}"
    }

    private fun isLocalHost(host: String): Boolean {
        return host == "localhost" || host == "127.0.0.1" || host == "::1"
    }

    private fun bearerHeaders(apiKey: String): Map<String, String> {
        return mapOf(
            "Authorization" to "Bearer $apiKey",
            "User-Agent" to AI_REQUEST_USER_AGENT,
            "Accept" to "application/json"
        )
    }

    private fun StockAiHttpResponse.toHttpException(): StockAiHttpException {
        return StockAiHttpException(
            statusCode = statusCode,
            providerMessage = parseProviderErrorMessage(body),
            retryAfter = parseRetryAfter(headers)
        )
    }

    private fun parseProviderErrorMessage(body: String): String? {
        val trimmed = body.trim()
        if (trimmed.isBlank()) return null
        val decoded = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: return trimmed
        val error = decoded["error"]
        if (error is JsonPrimitive) {
            return error.contentOrNull
        }
        if (error is JsonObject) {
            error["message"]?.jsonPrimitive?.contentOrNull?.let { return it }
            error["type"]?.jsonPrimitive?.contentOrNull?.let { return it }
        }
        return decoded["message"]?.jsonPrimitive?.contentOrNull ?: trimmed
    }

    private fun parseRetryAfter(headers: Map<String, List<String>>): Duration? {
        val raw = headers.entries
            .firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            ?.trim()
            ?: return null
        return raw.toLongOrNull()
            ?.takeIf { it > 0L }
            ?.let(Duration::ofSeconds)
    }

    private companion object {
        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
        private const val AI_REQUEST_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/125.0 Safari/537.36 StockQuoteViewer/1.0"
    }
}

internal class JavaStockAiHttpTransport(
    private val settingsProvider: () -> HttpTransportSettings = HttpTransportSettings::currentOrDefault
) : StockAiHttpTransport {
    @Volatile private var cachedClient: ClientCache? = null

    override suspend fun post(request: StockAiHttpRequest): StockAiHttpResponse {
        val transportSettings = settingsProvider()
        val client = clientFor(transportSettings)
        val builder = JavaHttpRequest.newBuilder(URI.create(request.url))
            .timeout(request.timeout)
            .POST(BodyPublishers.ofString(request.body))
        request.headers.forEach { (name, value) -> builder.header(name, value) }

        val response = client.sendCancellable(builder.build())
        return StockAiHttpResponse(response.statusCode(), response.body(), response.headers().map())
    }

    override suspend fun get(request: StockAiHttpRequest): StockAiHttpResponse {
        val transportSettings = settingsProvider()
        val client = clientFor(transportSettings)
        val builder = JavaHttpRequest.newBuilder(URI.create(request.url))
            .timeout(request.timeout)
            .GET()
        request.headers.forEach { (name, value) -> builder.header(name, value) }

        val response = client.sendCancellable(builder.build())
        return StockAiHttpResponse(response.statusCode(), response.body(), response.headers().map())
    }

    private suspend fun HttpClient.sendCancellable(
        request: JavaHttpRequest
    ): java.net.http.HttpResponse<String> {
        return suspendCancellableCoroutine { continuation ->
            val future = sendAsync(request, BodyHandlers.ofString())
            continuation.invokeOnCancellation { future.cancel(true) }
            future.whenComplete { response, error ->
                if (!continuation.isActive) return@whenComplete
                if (error == null) {
                    continuation.resume(response)
                } else {
                    val cause = if (error is CompletionException && error.cause != null) error.cause!! else error
                    if (cause is java.util.concurrent.CancellationException) {
                        continuation.resumeWithException(CancellationException("AI request cancelled"))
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

        val next = ClientCache(settings, createHttpClient(settings))
        cachedClient = next
        return next.client
    }

    private data class ClientCache(
        val settings: HttpTransportSettings,
        val client: HttpClient
    )

    companion object {
        internal fun createHttpClient(settings: HttpTransportSettings): HttpClient {
            val builder = HttpClient.newBuilder()
                .connectTimeout(settings.connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
            if (settings.proxyHost != null && settings.proxyPort != null) {
                builder.proxy(ProxySelector.of(InetSocketAddress(settings.proxyHost, settings.proxyPort)))
            }
            return builder.build()
        }
    }
}

@Serializable
private data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double = 0.2,
    @SerialName("max_tokens")
    val maxTokens: Int = 500
)

@Serializable
private data class ChatMessage(
    val role: String = "",
    val content: String
)

@Serializable
private data class ChatCompletionResponse(
    val choices: List<ChatChoice> = emptyList()
)

@Serializable
private data class ChatChoice(
    val message: ChatMessage? = null
)

@Serializable
private data class ModelListResponse(
    val data: List<ModelInfo> = emptyList()
)

@Serializable
private data class ModelInfo(
    val id: String? = null
)
