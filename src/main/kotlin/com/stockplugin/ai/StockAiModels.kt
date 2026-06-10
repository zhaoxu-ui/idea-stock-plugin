package com.stockplugin.ai

import com.stockplugin.smart.SmartAnalysisResult
import com.stockplugin.smart.SmartSignalSnapshot
import java.time.Duration

internal data class StockAiConnectionSettings(
    val enabled: Boolean,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val timeout: Duration
) {
    val isConfigured: Boolean
        get() = enabled && baseUrl.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()
}

internal data class StockAiAnalysisInput(
    val snapshots: List<SmartSignalSnapshot>,
    val analysis: SmartAnalysisResult,
    val reviewLines: List<String>,
    val selectedSymbol: String?
)

internal data class StockAiPrompt(
    val system: String,
    val user: String
)

internal data class StockAiCompletion(
    val text: String
)

internal class StockAiHttpException(
    val statusCode: Int,
    providerMessage: String? = null,
    val retryAfter: Duration? = null
) : RuntimeException(buildMessage(statusCode, providerMessage, retryAfter)) {
    companion object {
        private fun buildMessage(
            statusCode: Int,
            providerMessage: String?,
            retryAfter: Duration?
        ): String {
            return buildString {
                append("AI HTTP ")
                append(statusCode)
                append("：")
                append(guidance(statusCode))
                retryAfter?.seconds?.takeIf { it > 0 }?.let { seconds ->
                    append("，建议等待 ")
                    append(seconds)
                    append(" 秒")
                }
                providerMessage
                    ?.let(::sanitize)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { message ->
                        append("。服务返回：")
                        append(message)
                    }
            }
        }

        private fun guidance(statusCode: Int): String {
            return when (statusCode) {
                401 -> "Key 无效或已过期，请检查 AI Key"
                403 -> "没有访问权限，请检查账号额度、模型权限或站点策略"
                429 -> "请求被限流，请稍后重试"
                in 500..599 -> "模型站点暂时异常，请稍后重试"
                else -> "模型站点请求失败"
            }
        }

        private fun sanitize(value: String): String {
            return value
                .replace(Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]{6,}"""), "Bearer ***")
                .replace(Regex("""sk-[A-Za-z0-9._-]{6,}"""), "sk-***")
                .replace(Regex("""sess-[A-Za-z0-9._-]{6,}"""), "sess-***")
                .replace(Regex("""eyJ[A-Za-z0-9_-]{2,}\.[A-Za-z0-9_-]{2,}\.[A-Za-z0-9_-]{2,}"""), "jwt-***")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(MAX_PROVIDER_ERROR_CHARS)
        }

        private const val MAX_PROVIDER_ERROR_CHARS = 300
    }
}

internal sealed class StockAiAnalysisOutcome {
    data class Skipped(val message: String) : StockAiAnalysisOutcome()
    data class Success(val text: String) : StockAiAnalysisOutcome()
    data class Failed(val message: String) : StockAiAnalysisOutcome()
}

internal interface StockAiClient {
    suspend fun complete(
        settings: StockAiConnectionSettings,
        prompt: StockAiPrompt
    ): Result<StockAiCompletion>
}

internal data class StockAiHttpRequest(
    val url: String,
    val headers: Map<String, String>,
    val body: String = "",
    val timeout: Duration
)

internal data class StockAiHttpResponse(
    val statusCode: Int,
    val body: String,
    val headers: Map<String, List<String>> = emptyMap()
)

internal interface StockAiHttpTransport {
    suspend fun post(request: StockAiHttpRequest): StockAiHttpResponse
    suspend fun get(request: StockAiHttpRequest): StockAiHttpResponse
}
