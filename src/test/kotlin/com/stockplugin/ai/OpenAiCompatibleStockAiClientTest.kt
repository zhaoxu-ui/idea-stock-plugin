package com.stockplugin.ai

import kotlinx.coroutines.runBlocking
import com.stockplugin.data.HttpTransportSettings
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpenAiCompatibleStockAiClientTest {

    @Test
    fun `posts chat completion request to normalized endpoint with bearer key`() = runBlocking {
        val transport = RecordingAiTransport(
            StockAiHttpResponse(
                statusCode = 200,
                body = """{"choices":[{"message":{"content":"AI 解读内容"}}]}"""
            )
        )
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.complete(
            settings = settings(baseUrl = "https://api.example.com/"),
            prompt = StockAiPrompt(system = "系统提示", user = "用户提示")
        )

        assertEquals("AI 解读内容", result.getOrThrow().text)
        assertEquals("https://api.example.com/v1/chat/completions", transport.request.url)
        assertEquals("Bearer sk-test", transport.request.headers["Authorization"])
        assertEquals("application/json", transport.request.headers["Content-Type"])
        assertTrue(transport.request.headers["User-Agent"]?.contains("Mozilla/5.0") == true)
        assertTrue(transport.request.body.contains(""""model":"deepseek-chat""""))
        assertTrue(transport.request.body.contains("系统提示"))
        assertTrue(transport.request.body.contains("用户提示"))
    }

    @Test
    fun `does not duplicate v1 segment when endpoint already contains v1`() = runBlocking {
        val transport = RecordingAiTransport(
            StockAiHttpResponse(200, """{"choices":[{"message":{"content":"ok"}}]}""")
        )
        val client = OpenAiCompatibleStockAiClient(transport)

        client.complete(
            settings = settings(baseUrl = "https://api.example.com/v1/"),
            prompt = StockAiPrompt(system = "系统", user = "用户")
        )

        assertEquals("https://api.example.com/v1/chat/completions", transport.request.url)
    }

    @Test
    fun `lists model ids from normalized endpoint with bearer key`() = runBlocking {
        val transport = RecordingAiTransport(
            getResponse = StockAiHttpResponse(
                200,
                """{"data":[{"id":"gpt-5.4-mini"},{"id":"gpt-image-1"},{"object":"model"}]}"""
            )
        )
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.listModels(settings(baseUrl = "https://api.example.com/v1/"))

        assertEquals(listOf("gpt-5.4-mini", "gpt-image-1"), result.getOrThrow())
        assertEquals("https://api.example.com/v1/models", transport.getRequest.url)
        assertEquals("Bearer sk-test", transport.getRequest.headers["Authorization"])
        assertTrue(transport.getRequest.headers["User-Agent"]?.contains("Mozilla/5.0") == true)
    }

    @Test
    fun `returns failure for non successful response`() = runBlocking {
        val transport = RecordingAiTransport(StockAiHttpResponse(401, """{"error":"bad key"}"""))
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.complete(
            settings = settings(),
            prompt = StockAiPrompt(system = "系统", user = "用户")
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("HTTP 401") == true)
    }

    @Test
    fun `parses openai compatible error body into actionable failure`() = runBlocking {
        val transport = RecordingAiTransport(
            StockAiHttpResponse(
                401,
                """{"error":{"message":"Incorrect API key provided: sk-secret","type":"invalid_request_error"}}"""
            )
        )
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.complete(
            settings = settings(),
            prompt = StockAiPrompt(system = "系统", user = "用户")
        )

        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue(result.isFailure)
        assertTrue(message.contains("HTTP 401"))
        assertTrue(message.contains("Key"))
        assertTrue(message.contains("Incorrect API key provided"))
        assertTrue(message.contains("sk-***"))
        assertTrue(!message.contains("sk-secret"))
    }

    @Test
    fun `parses retry after header for rate limit model list failures`() = runBlocking {
        val transport = RecordingAiTransport(
            getResponse = StockAiHttpResponse(
                statusCode = 429,
                body = """{"error":{"message":"rate limit exceeded"}}""",
                headers = mapOf("Retry-After" to listOf("120"))
            )
        )
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.listModels(settings())

        val error = result.exceptionOrNull()
        val message = error?.message.orEmpty()
        assertTrue(result.isFailure)
        assertTrue(error is StockAiHttpException)
        assertEquals(Duration.ofSeconds(120), (error as StockAiHttpException).retryAfter)
        assertTrue(message.contains("HTTP 429"))
        assertTrue(message.contains("限流"))
        assertTrue(message.contains("120 秒"))
        assertTrue(message.contains("rate limit exceeded"))
    }

    @Test
    fun `redacts non sk credentials from provider error body`() = runBlocking {
        val transport = RecordingAiTransport(
            StockAiHttpResponse(
                401,
                """{"error":{"message":"Authorization Bearer sess-secret-token-123456 and jwt eyJabc.def.ghi failed"}}"""
            )
        )
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.complete(
            settings = settings(),
            prompt = StockAiPrompt(system = "系统", user = "用户")
        )

        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue(result.isFailure)
        assertTrue(message.contains("Bearer ***"))
        assertTrue(message.contains("jwt-***"))
        assertTrue(!message.contains("sess-secret-token-123456"))
        assertTrue(!message.contains("eyJabc.def.ghi"))
    }

    @Test
    fun `returns failure for empty assistant message`() = runBlocking {
        val transport = RecordingAiTransport(StockAiHttpResponse(200, """{"choices":[{"message":{"content":"  "}}]}"""))
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.complete(
            settings = settings(),
            prompt = StockAiPrompt(system = "系统", user = "用户")
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("empty") == true)
    }

    @Test
    fun `rejects remote http endpoint before sending bearer token`() = runBlocking {
        val transport = RecordingAiTransport(
            StockAiHttpResponse(200, """{"choices":[{"message":{"content":"should not call"}}]}""")
        )
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.complete(
            settings = settings(baseUrl = "http://api.example.com"),
            prompt = StockAiPrompt(system = "系统", user = "用户")
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("HTTPS") == true)
        assertEquals(0, transport.calls)
    }

    @Test
    fun `allows local http endpoint for local model services`() = runBlocking {
        val transport = RecordingAiTransport(StockAiHttpResponse(200, """{"choices":[{"message":{"content":"local ok"}}]}"""))
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.complete(
            settings = settings(baseUrl = "http://localhost:11434/v1"),
            prompt = StockAiPrompt(system = "系统", user = "用户")
        )

        assertEquals("local ok", result.getOrThrow().text)
        assertEquals("http://localhost:11434/v1/chat/completions", transport.request.url)
    }

    @Test
    fun `rejects invalid endpoint before transport call`() = runBlocking {
        val transport = RecordingAiTransport(StockAiHttpResponse(200, """{"choices":[{"message":{"content":"bad"}}]}"""))
        val client = OpenAiCompatibleStockAiClient(transport)

        val result = client.complete(
            settings = settings(baseUrl = "not a url"),
            prompt = StockAiPrompt(system = "系统", user = "用户")
        )

        assertTrue(result.isFailure)
        assertEquals(0, transport.calls)
    }

    @Test
    fun `java transport configures proxy from shared transport settings`() {
        val client = JavaStockAiHttpTransport.createHttpClient(
            HttpTransportSettings(
                connectTimeout = Duration.ofSeconds(4),
                requestTimeout = Duration.ofSeconds(4),
                proxyHost = "127.0.0.1",
                proxyPort = 7890
            )
        )

        val selector = client.proxy().orElseThrow()
        val proxy = selector.select(URI.create("https://api.example.com")).single()
        val address = proxy.address() as InetSocketAddress

        assertEquals("127.0.0.1", address.hostString)
        assertEquals(7890, address.port)
    }

    @Test
    fun `java transport does not follow redirects with bearer headers`() {
        val client = JavaStockAiHttpTransport.createHttpClient(
            HttpTransportSettings(
                connectTimeout = Duration.ofSeconds(4),
                requestTimeout = Duration.ofSeconds(4),
                proxyHost = null,
                proxyPort = null
            )
        )

        assertEquals(HttpClient.Redirect.NEVER, client.followRedirects())
    }

    private fun settings(baseUrl: String = "https://api.example.com"): StockAiConnectionSettings {
        return StockAiConnectionSettings(
            enabled = true,
            baseUrl = baseUrl,
            apiKey = "sk-test",
            model = "deepseek-chat",
            timeout = Duration.ofSeconds(4)
        )
    }

    private class RecordingAiTransport(
        private val response: StockAiHttpResponse = StockAiHttpResponse(
            statusCode = 200,
            body = """{"choices":[{"message":{"content":"AI 解读内容"}}]}"""
        ),
        private val getResponse: StockAiHttpResponse = response
    ) : StockAiHttpTransport {
        lateinit var request: StockAiHttpRequest
        lateinit var getRequest: StockAiHttpRequest
        var calls = 0
            private set

        override suspend fun post(request: StockAiHttpRequest): StockAiHttpResponse {
            calls++
            this.request = request
            return response
        }

        override suspend fun get(request: StockAiHttpRequest): StockAiHttpResponse {
            calls++
            this.getRequest = request
            return getResponse
        }
    }
}
