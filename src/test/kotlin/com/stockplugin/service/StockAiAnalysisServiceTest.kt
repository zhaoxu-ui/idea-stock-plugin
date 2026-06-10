package com.stockplugin.service

import com.stockplugin.ai.StockAiAnalysisInput
import com.stockplugin.ai.StockAiAnalysisOutcome
import com.stockplugin.ai.StockAiClient
import com.stockplugin.ai.StockAiCompletion
import com.stockplugin.ai.StockAiConnectionSettings
import com.stockplugin.ai.StockAiHttpException
import com.stockplugin.ai.StockAiPrompt
import com.stockplugin.data.StockQuote
import com.stockplugin.smart.SmartAnalysisResult
import com.stockplugin.smart.SmartScorecard
import com.stockplugin.smart.SmartSignalSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StockAiAnalysisServiceTest {

    @Test
    fun `skips ai request when disabled`() = runBlocking {
        val client = FakeAiClient()
        val service = StockAiAnalysisService(
            settingsProvider = { settings(enabled = false) },
            client = client
        )

        val outcome = service.analyze(input())

        assertTrue(outcome is StockAiAnalysisOutcome.Skipped)
        assertEquals(0, client.calls)
    }

    @Test
    fun `skips ai request when enabled but configuration is incomplete`() = runBlocking {
        val client = FakeAiClient()
        val service = StockAiAnalysisService(
            settingsProvider = { settings(baseUrl = "") },
            client = client
        )

        val outcome = service.analyze(input())

        assertTrue(outcome is StockAiAnalysisOutcome.Skipped)
        assertTrue(outcome.message.contains("站点"))
        assertEquals(0, client.calls)
    }

    @Test
    fun `skips ai request when configured endpoint is insecure remote http`() = runBlocking {
        val client = FakeAiClient()
        val service = StockAiAnalysisService(
            settingsProvider = { settings(baseUrl = "http://api.example.com/v1") },
            client = client
        )

        val outcome = service.analyze(input())

        assertTrue(outcome is StockAiAnalysisOutcome.Skipped)
        assertTrue(outcome.message.contains("HTTPS"))
        assertEquals(0, client.calls)
    }

    @Test
    fun `caches successful completion for the same compact input and model`() = runBlocking {
        val client = FakeAiClient("第一次 AI 解读")
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client
        )

        val first = service.analyze(input())
        client.nextText = "第二次 AI 解读"
        val second = service.analyze(input())

        assertEquals("第一次 AI 解读", (first as StockAiAnalysisOutcome.Success).text)
        assertEquals("第一次 AI 解读", (second as StockAiAnalysisOutcome.Success).text)
        assertEquals(1, client.calls)
    }

    @Test
    fun `force refresh bypasses cached completion`() = runBlocking {
        val client = FakeAiClient("第一次 AI 解读")
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client
        )

        service.analyze(input())
        client.nextText = "第二次 AI 解读"
        val refreshed = service.analyze(input(), forceRefresh = true)

        assertEquals("第二次 AI 解读", (refreshed as StockAiAnalysisOutcome.Success).text)
        assertEquals(2, client.calls)
    }

    @Test
    fun `api key change does not reuse cached completion`() = runBlocking {
        var apiKey = "sk-first"
        val client = FakeAiClient("第一次 AI 解读")
        val service = StockAiAnalysisService(
            settingsProvider = { settings(apiKey = apiKey) },
            client = client
        )

        service.analyze(input())
        apiKey = "sk-second"
        client.nextText = "第二次 AI 解读"
        val second = service.analyze(input())

        assertEquals("第二次 AI 解读", (second as StockAiAnalysisOutcome.Success).text)
        assertEquals(2, client.calls)
    }

    @Test
    fun `quote timestamp only change reuses cached completion`() = runBlocking {
        val client = FakeAiClient("第一次 AI 解读")
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client
        )

        val first = service.analyze(input(updatedAt = "2026-06-09 10:00:00"))
        client.nextText = "第二次 AI 解读"
        val second = service.analyze(input(updatedAt = "2026-06-09 10:00:05"))

        assertEquals("第一次 AI 解读", (first as StockAiAnalysisOutcome.Success).text)
        assertEquals("第一次 AI 解读", (second as StockAiAnalysisOutcome.Success).text)
        assertEquals(1, client.calls)
    }

    @Test
    fun `quote freshness minute change does not reuse cached completion`() = runBlocking {
        val client = FakeAiClient("上午 AI 解读")
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client
        )

        service.analyze(input(updatedAt = "2026-06-09 10:00:00"))
        client.nextText = "下午 AI 解读"
        val second = service.analyze(input(updatedAt = "2026-06-09 13:01:00"))

        assertEquals("下午 AI 解读", (second as StockAiAnalysisOutcome.Success).text)
        assertEquals(2, client.calls)
    }

    @Test
    fun `unformatted tiny quote change reuses cached completion`() = runBlocking {
        val client = FakeAiClient("第一次 AI 解读")
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client
        )

        service.analyze(input(price = 9.121, changePercent = 3.641))
        client.nextText = "第二次 AI 解读"
        val second = service.analyze(input(price = 9.124, changePercent = 3.644))

        assertEquals("第一次 AI 解读", (second as StockAiAnalysisOutcome.Success).text)
        assertEquals(1, client.calls)
    }

    @Test
    fun `visible quote change does not reuse cached completion`() = runBlocking {
        val client = FakeAiClient("第一次 AI 解读")
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client
        )

        service.analyze(input(price = 9.12, changePercent = 3.64))
        client.nextText = "第二次 AI 解读"
        val second = service.analyze(input(price = 9.13, changePercent = 3.74))

        assertEquals("第二次 AI 解读", (second as StockAiAnalysisOutcome.Success).text)
        assertEquals(2, client.calls)
    }

    @Test
    fun `coalesces concurrent identical cloud ai requests`() = runBlocking {
        val client = BlockingAiClient()
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client
        )

        val first = async { service.analyze(input()) }
        withTimeout(1_000) { client.awaitStarted() }
        val second = async { service.analyze(input()) }

        val duplicateCall = withTimeoutOrNull(250) {
            client.awaitCalls(2)
        }

        assertNull(duplicateCall)
        assertEquals(1, client.calls.get())

        client.complete("共享 AI 解读")

        assertEquals("共享 AI 解读", (first.await() as StockAiAnalysisOutcome.Success).text)
        assertEquals("共享 AI 解读", (second.await() as StockAiAnalysisOutcome.Success).text)
        assertEquals(1, client.calls.get())
    }

    @Test
    fun `older ordinary completion does not overwrite newer forced completion cache`() = runBlocking {
        val client = OrderedBlockingAiClient()
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client
        )

        val ordinary = async { service.analyze(input()) }
        withTimeout(1_000) { client.awaitFirstStarted() }
        val forced = async { service.analyze(input(), forceRefresh = true) }
        withTimeout(1_000) { client.awaitSecondStarted() }

        client.completeSecond("强制刷新 AI 解读")
        assertEquals("强制刷新 AI 解读", (forced.await() as StockAiAnalysisOutcome.Success).text)

        client.completeFirst("旧 AI 解读")
        assertEquals("旧 AI 解读", (ordinary.await() as StockAiAnalysisOutcome.Success).text)

        val cached = service.analyze(input())

        assertEquals("强制刷新 AI 解读", (cached as StockAiAnalysisOutcome.Success).text)
        assertEquals(2, client.calls.get())
    }

    @Test
    fun `ordinary ai request is cooled down briefly after a transient failure`() = runBlocking {
        var now = Instant.parse("2026-06-09T10:00:00Z")
        val client = FakeAiClient(error = IllegalStateException("Service temporarily unavailable"))
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client,
            failureCooldown = Duration.ofSeconds(30),
            now = { now }
        )

        val failed = service.analyze(input())
        val cooledDown = service.analyze(input(price = 9.13, changePercent = 3.74))

        assertTrue(failed is StockAiAnalysisOutcome.Failed)
        assertTrue(cooledDown is StockAiAnalysisOutcome.Failed)
        assertTrue(cooledDown.message.contains("稍后"))
        assertEquals(1, client.calls)

        now = Instant.parse("2026-06-09T10:00:31Z")
        client.error = null
        client.nextText = "冷却后 AI 解读"

        val recovered = service.analyze(input(price = 9.14, changePercent = 3.84))

        assertEquals("冷却后 AI 解读", (recovered as StockAiAnalysisOutcome.Success).text)
        assertEquals(2, client.calls)
    }

    @Test
    fun `force refresh bypasses ai failure cooldown`() = runBlocking {
        val client = FakeAiClient(error = IllegalStateException("Service temporarily unavailable"))
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client,
            failureCooldown = Duration.ofSeconds(30),
            now = { Instant.parse("2026-06-09T10:00:00Z") }
        )

        service.analyze(input())
        client.error = null
        client.nextText = "强刷恢复 AI 解读"

        val forced = service.analyze(input(), forceRefresh = true)

        assertEquals("强刷恢复 AI 解读", (forced as StockAiAnalysisOutcome.Success).text)
        assertEquals(2, client.calls)
    }

    @Test
    fun `ai failure cooldown honors provider retry after when available`() = runBlocking {
        var now = Instant.parse("2026-06-09T10:00:00Z")
        val client = FakeAiClient(
            error = StockAiHttpException(
                statusCode = 429,
                providerMessage = "rate limit exceeded",
                retryAfter = Duration.ofSeconds(120)
            )
        )
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client,
            failureCooldown = Duration.ofSeconds(30),
            now = { now }
        )

        service.analyze(input())
        now = Instant.parse("2026-06-09T10:01:00Z")
        val stillCooledDown = service.analyze(input(price = 9.13, changePercent = 3.74))

        assertTrue(stillCooledDown is StockAiAnalysisOutcome.Failed)
        assertTrue(stillCooledDown.message.contains("60 秒"))
        assertEquals(1, client.calls)

        now = Instant.parse("2026-06-09T10:02:01Z")
        client.error = null
        client.nextText = "限流恢复 AI 解读"

        val recovered = service.analyze(input(price = 9.14, changePercent = 3.84))

        assertEquals("限流恢复 AI 解读", (recovered as StockAiAnalysisOutcome.Success).text)
        assertEquals(2, client.calls)
    }

    @Test
    fun `returns failure outcome when client fails`() = runBlocking {
        val client = FakeAiClient(error = IllegalStateException("quota exceeded"))
        val service = StockAiAnalysisService(
            settingsProvider = { settings() },
            client = client
        )

        val outcome = service.analyze(input())

        assertTrue(outcome is StockAiAnalysisOutcome.Failed)
        assertTrue(outcome.message.contains("quota exceeded"))
    }

    @Test
    fun `propagates cancellation failure from ai client result`() {
        runBlocking {
            val service = StockAiAnalysisService(
                settingsProvider = { settings() },
                client = FakeAiClient(error = CancellationException("cancelled"))
            )

            assertFailsWith<CancellationException> {
                service.analyze(input())
            }
        }
    }

    private fun settings(
        enabled: Boolean = true,
        baseUrl: String = "https://api.example.com",
        apiKey: String = "sk-test"
    ): StockAiConnectionSettings {
        return StockAiConnectionSettings(
            enabled = enabled,
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = "deepseek-chat",
            timeout = Duration.ofSeconds(4)
        )
    }

    private fun input(
        symbol: String = "600004",
        price: Double = 9.12,
        changePercent: Double = 3.64,
        updatedAt: String = "2026-06-09 10:00:00"
    ): StockAiAnalysisInput {
        val quote = StockQuote(
            symbol = symbol,
            name = "白云机场",
            price = price,
            change = 0.32,
            changePercent = changePercent,
            open = 8.8,
            high = 9.2,
            low = 8.7,
            previousClose = 8.8,
            volume = 12_000L,
            amount = 109_440.0,
            updatedAt = updatedAt
        )
        return StockAiAnalysisInput(
            snapshots = listOf(SmartSignalSnapshot(symbol = symbol, name = "白云机场", quote = quote)),
            analysis = SmartAnalysisResult(
                events = emptyList(),
                scorecards = listOf(
                    SmartScorecard(
                        symbol = symbol,
                        name = "白云机场",
                        trendScore = 74,
                        volumeScore = 68,
                        newsScore = 63,
                        riskScore = 12,
                        attentionScore = 88,
                        explanations = listOf("涨跌幅 +3.64%"),
                        riskNotes = emptyList(),
                        missingData = emptyList(),
                        eventCount = 0
                    )
                )
            ),
            reviewLines = listOf("重点关注：$symbol"),
            selectedSymbol = symbol
        )
    }

    private class FakeAiClient(
        var nextText: String = "AI 解读",
        var error: Exception? = null
    ) : StockAiClient {
        var calls = 0
            private set

        override suspend fun complete(
            settings: StockAiConnectionSettings,
            prompt: StockAiPrompt
        ): Result<StockAiCompletion> {
            calls++
            return error?.let { Result.failure(it) } ?: Result.success(StockAiCompletion(nextText))
        }
    }

    private class BlockingAiClient : StockAiClient {
        private val started = CompletableDeferred<Unit>()
        private val text = CompletableDeferred<String>()
        val calls = AtomicInteger(0)

        suspend fun awaitStarted() {
            started.await()
        }

        suspend fun awaitCalls(expected: Int) {
            while (calls.get() < expected) {
                delay(10)
            }
        }

        fun complete(value: String) {
            text.complete(value)
        }

        override suspend fun complete(
            settings: StockAiConnectionSettings,
            prompt: StockAiPrompt
        ): Result<StockAiCompletion> {
            calls.incrementAndGet()
            started.complete(Unit)
            return Result.success(StockAiCompletion(text.await()))
        }
    }

    private class OrderedBlockingAiClient : StockAiClient {
        private val firstStarted = CompletableDeferred<Unit>()
        private val secondStarted = CompletableDeferred<Unit>()
        private val firstText = CompletableDeferred<String>()
        private val secondText = CompletableDeferred<String>()
        val calls = AtomicInteger(0)

        suspend fun awaitFirstStarted() {
            firstStarted.await()
        }

        suspend fun awaitSecondStarted() {
            secondStarted.await()
        }

        fun completeFirst(value: String) {
            firstText.complete(value)
        }

        fun completeSecond(value: String) {
            secondText.complete(value)
        }

        override suspend fun complete(
            settings: StockAiConnectionSettings,
            prompt: StockAiPrompt
        ): Result<StockAiCompletion> {
            return when (calls.incrementAndGet()) {
                1 -> {
                    firstStarted.complete(Unit)
                    Result.success(StockAiCompletion(firstText.await()))
                }
                2 -> {
                    secondStarted.complete(Unit)
                    Result.success(StockAiCompletion(secondText.await()))
                }
                else -> error("Unexpected AI call")
            }
        }
    }
}
