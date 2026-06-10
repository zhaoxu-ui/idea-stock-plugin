package com.stockplugin.service

import com.intellij.openapi.application.ApplicationManager
import com.stockplugin.ai.OpenAiCompatibleStockAiClient
import com.stockplugin.ai.StockAiAnalysisInput
import com.stockplugin.ai.StockAiAnalysisOutcome
import com.stockplugin.ai.StockAiClient
import com.stockplugin.ai.StockAiCompletion
import com.stockplugin.ai.StockAiConnectionSettings
import com.stockplugin.ai.StockAiHttpException
import com.stockplugin.ai.StockAiPrompt
import com.stockplugin.ai.StockAiPromptBuilder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant

class StockAiAnalysisService internal constructor(
    private val settingsProvider: () -> StockAiConnectionSettings = { currentSettings() },
    private val client: StockAiClient = OpenAiCompatibleStockAiClient(),
    private val promptBuilder: (StockAiAnalysisInput) -> StockAiPrompt = StockAiPromptBuilder::build,
    private val cache: ExpiringMemoryCache<String, StockAiCompletion> =
        ExpiringMemoryCache(Duration.ofMinutes(3)),
    private val failureCooldown: Duration = Duration.ofSeconds(30),
    private val now: () -> Instant = { Instant.now() }
) {
    private val inFlightLock = Any()
    private val inFlightRequests = mutableMapOf<String, CompletableDeferred<StockAiAnalysisOutcome>>()
    private val cacheGenerations = mutableMapOf<String, Long>()
    private val failureCooldowns = mutableMapOf<String, AiFailureCooldown>()

    internal suspend fun analyze(
        input: StockAiAnalysisInput,
        forceRefresh: Boolean = false
    ): StockAiAnalysisOutcome {
        val settings = settingsProvider()
        if (!settings.enabled) {
            return StockAiAnalysisOutcome.Skipped("AI 解读未启用")
        }
        if (!settings.isConfigured) {
            return StockAiAnalysisOutcome.Skipped("AI 解读未配置：请在设置中填写站点、Key 和模型")
        }
        if (!StockSettingsService.isAllowedAiBaseUrl(settings.baseUrl)) {
            return StockAiAnalysisOutcome.Skipped("AI 站点必须使用 HTTPS；本机 localhost/127.0.0.1 可使用 HTTP。")
        }

        val connectionKey = connectionKey(settings)
        if (!forceRefresh) {
            activeFailureCooldown(connectionKey)?.let { return StockAiAnalysisOutcome.Failed(it.toMessage(now())) }
        }

        val prompt = promptBuilder(input)
        val key = cacheKey(settings, prompt)
        if (!forceRefresh) {
            cache.get(key)?.let { return StockAiAnalysisOutcome.Success(it.text) }
        }
        val cacheGeneration = cacheGenerationFor(key, forceRefresh)

        val inFlight = if (forceRefresh) null else {
            acquireInFlightRequest(key)
        }
        if (inFlight?.owner == false) return inFlight.request.await()
        return try {
            if (!forceRefresh) {
                cache.get(key)?.let { return StockAiAnalysisOutcome.Success(it.text) }
            }
            requestCompletion(settings, prompt, key, cacheGeneration, connectionKey)
                .also { inFlight?.request?.complete(it) }
        } catch (e: Throwable) {
            inFlight?.request?.completeExceptionally(e)
            throw e
        } finally {
            if (inFlight != null) finishInFlightRequest(key, inFlight.request)
        }
    }

    fun clearCache() {
        cache.clear()
        synchronized(inFlightLock) {
            failureCooldowns.clear()
            cacheGenerations.clear()
        }
    }

    private suspend fun requestCompletion(
        settings: StockAiConnectionSettings,
        prompt: StockAiPrompt,
        key: String,
        cacheGeneration: Long,
        connectionKey: String
    ): StockAiAnalysisOutcome {
        return client.complete(settings, prompt).fold(
            onSuccess = { completion ->
                clearFailureCooldown(connectionKey)
                cacheIfCurrent(key, cacheGeneration, completion)
                StockAiAnalysisOutcome.Success(completion.text)
            },
            onFailure = { error ->
                if (error is CancellationException) throw error
                recordFailureCooldown(connectionKey, error)
                StockAiAnalysisOutcome.Failed("AI 解读失败：${error.message ?: error::class.java.simpleName}")
            }
        )
    }

    private fun acquireInFlightRequest(key: String): InFlightAiRequest {
        return synchronized(inFlightLock) {
            inFlightRequests[key]?.let { InFlightAiRequest(it, owner = false) }
                ?: CompletableDeferred<StockAiAnalysisOutcome>()
                    .also { inFlightRequests[key] = it }
                    .let { InFlightAiRequest(it, owner = true) }
        }
    }

    private fun cacheGenerationFor(key: String, forceRefresh: Boolean): Long {
        return synchronized(inFlightLock) {
            val current = cacheGenerations[key] ?: 0L
            if (!forceRefresh) {
                current
            } else {
                (current + 1L).also { cacheGenerations[key] = it }
            }
        }
    }

    private fun cacheIfCurrent(
        key: String,
        cacheGeneration: Long,
        completion: StockAiCompletion
    ) {
        val current = synchronized(inFlightLock) { cacheGenerations[key] ?: 0L }
        if (current == cacheGeneration) {
            cache.put(key, completion)
        }
    }

    private fun activeFailureCooldown(connectionKey: String): AiFailureCooldown? {
        val currentTime = now()
        return synchronized(inFlightLock) {
            val cooldown = failureCooldowns[connectionKey] ?: return@synchronized null
            if (currentTime.isBefore(cooldown.retryAt)) {
                cooldown
            } else {
                failureCooldowns.remove(connectionKey)
                null
            }
        }
    }

    private fun recordFailureCooldown(connectionKey: String, error: Throwable) {
        val cooldownDuration = failureCooldownFor(error)
        if (cooldownDuration <= Duration.ZERO) return
        val message = error.message ?: error::class.java.simpleName
        val cooldown = AiFailureCooldown(
            message = message,
            retryAt = now().plus(cooldownDuration)
        )
        synchronized(inFlightLock) {
            failureCooldowns[connectionKey] = cooldown
        }
    }

    private fun failureCooldownFor(error: Throwable): Duration {
        val retryAfter = (error as? StockAiHttpException)?.retryAfter ?: Duration.ZERO
        return listOf(failureCooldown, retryAfter).maxOrNull() ?: failureCooldown
    }

    private fun clearFailureCooldown(connectionKey: String) {
        synchronized(inFlightLock) {
            failureCooldowns.remove(connectionKey)
        }
    }

    private fun finishInFlightRequest(
        key: String,
        request: CompletableDeferred<StockAiAnalysisOutcome>
    ) {
        synchronized(inFlightLock) {
            if (inFlightRequests[key] === request) {
                inFlightRequests.remove(key)
            }
        }
    }

    private data class InFlightAiRequest(
        val request: CompletableDeferred<StockAiAnalysisOutcome>,
        val owner: Boolean
    )

    private data class AiFailureCooldown(
        val message: String,
        val retryAt: Instant
    ) {
        fun toMessage(currentTime: Instant): String {
            val seconds = Duration.between(currentTime, retryAt).seconds.coerceAtLeast(1)
            return "AI 解读暂时冷却中：上次失败 $message，请稍后重试（约 ${seconds} 秒）。"
        }
    }

    companion object {
        fun getInstance(): StockAiAnalysisService =
            ApplicationManager.getApplication().getService(StockAiAnalysisService::class.java)

        private fun currentSettings(): StockAiConnectionSettings {
            val settings = StockSettingsService.getInstance()
            return StockAiConnectionSettings(
                enabled = settings.aiAnalysisEnabled,
                baseUrl = settings.aiBaseUrl,
                apiKey = settings.aiApiKey,
                model = settings.aiModel,
                timeout = Duration.ofSeconds(maxOf(settings.requestTimeoutSeconds, MIN_AI_TIMEOUT_SECONDS).toLong())
            )
        }

        private fun cacheKey(settings: StockAiConnectionSettings, prompt: StockAiPrompt): String {
            val raw = listOf(
                settings.baseUrl.trim(),
                settings.model.trim(),
                sha256(settings.apiKey.trim()),
                prompt.system,
                cacheStableUserPrompt(prompt.user)
            ).joinToString(separator = "\u001F")
            return sha256(raw)
        }

        private fun connectionKey(settings: StockAiConnectionSettings): String {
            val raw = listOf(
                settings.baseUrl.trim(),
                settings.model.trim(),
                sha256(settings.apiKey.trim())
            ).joinToString(separator = "\u001F")
            return sha256(raw)
        }

        private fun cacheStableUserPrompt(userPrompt: String): String {
            return userPrompt.replace(Regex("，更新时间 ([^。\\n]+)")) { match ->
                "，更新时间 ${cacheStableQuoteFreshness(match.groupValues[1])}"
            }
        }

        private fun cacheStableQuoteFreshness(value: String): String {
            val normalized = value.trim()
            return if (normalized.length >= 16) normalized.substring(0, 16) else normalized
        }

        private fun sha256(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private const val MIN_AI_TIMEOUT_SECONDS = 8
    }
}
