package com.finspark.app.ai.client

import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.AiReasoningEffort
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume

sealed interface AiContentPart {
    data class Text(val text: String) : AiContentPart
    data class ImageUrl(val dataUri: String) : AiContentPart
}

data class AiToolDefinition(
    val name: String,
    val description: String,
    val parametersSchema: JsonObject,
)

data class AiToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
    val extraContent: JsonObject? = null,
)

data class AiChatMessage(
    val role: String, // "system", "user", "assistant", "tool"
    val content: String? = null,
    val parts: List<AiContentPart>? = null,
    val reasoningContent: String? = null,
    val toolCalls: List<AiToolCall>? = null,
    val toolCallId: String? = null,
)

enum class AiFailureKind {
    INVALID_CONFIG,
    UNAUTHORIZED,
    BAD_REQUEST,
    NOT_FOUND,
    RATE_LIMITED,
    SERVER_ERROR,
    REDIRECT_BLOCKED,
    TIMEOUT,
    NETWORK,
    PARSE_ERROR,
    CANCELLED,
}

sealed interface AiClientResult {
    data class Success(
        val content: String,
        val reasoningContent: String? = null,
        val toolCalls: List<AiToolCall> = emptyList(),
        val finishReason: String? = null,
        val model: String? = null,
        val latencyMs: Long = 0L,
    ) : AiClientResult

    data class Failure(
        val kind: AiFailureKind,
        val userMessage: String,
        val httpCode: Int? = null,
    ) : AiClientResult
}

sealed interface AiModelsListResult {
    data class Success(
        val models: List<String>,
        val latencyMs: Long = 0L,
    ) : AiModelsListResult

    data class Failure(
        val kind: AiFailureKind,
        val userMessage: String,
        val httpCode: Int? = null,
    ) : AiModelsListResult
}

/**
 * OpenAI-compatible non-streaming chat/vision/tool client supporting GPT, DeepSeek,
 * Gemini (OpenAI-compatible), and standard HTTPS relays.
 *
 * Security & compatibility contracts:
 * - Strictly enforces HTTPS in production and disables redirects so Authorization headers never leak.
 * - Never sends null optional fields, `temperature`, `max_tokens`, or `response_format` by default.
 * - Preserves `reasoning_content` and `tool_calls` for M4 multi-turn tool calling.
 * - Never writes API keys or Authorization headers to logs or user error messages.
 */
class OpenAiCompatibleClient internal constructor(
    private val httpClient: OkHttpClient,
    private val allowInsecureHttpForTesting: Boolean,
) {
    constructor() : this(
        httpClient = defaultOkHttpClient(),
        allowInsecureHttpForTesting = false,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    internal fun isAcceptableBaseUrl(rawBaseUrl: String): Boolean =
        resolveChatCompletionsUrl(rawBaseUrl, allowInsecureHttp = allowInsecureHttpForTesting) != null

    suspend fun chatCompletion(
        profile: AiModelProfile,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>? = null,
    ): AiClientResult {
        val targetUrl = resolveChatCompletionsUrl(profile.baseUrl, allowInsecureHttpForTesting)
            ?: return AiClientResult.Failure(
                kind = AiFailureKind.INVALID_CONFIG,
                userMessage = "模型接口地址无效，必须使用 HTTPS 地址",
            )

        val cleanKey = validateApiKey(profile.apiKey)
            ?: return AiClientResult.Failure(
                kind = AiFailureKind.INVALID_CONFIG,
                userMessage = "API Key 格式无效（不能为空且不能包含换行或非 ASCII 字符）",
            )

        val cleanModel = profile.modelName.trim()
        if (cleanModel.isEmpty()) {
            return AiClientResult.Failure(
                kind = AiFailureKind.INVALID_CONFIG,
                userMessage = "模型名称不能为空",
            )
        }
        if (messages.isEmpty()) {
            return AiClientResult.Failure(
                kind = AiFailureKind.INVALID_CONFIG,
                userMessage = "请求消息不能为空",
            )
        }

        val payloadJson = buildRequestJson(
            modelName = cleanModel,
            messages = messages,
            tools = tools,
            reasoningEffort = profile.reasoningEffort,
        )

        val request = try {
            Request.Builder()
                .url(targetUrl)
                .header("Authorization", "Bearer $cleanKey")
                .header("Accept", "application/json")
                .post(payloadJson.toRequestBody(MEDIA_TYPE_JSON))
                .build()
        } catch (_: IllegalArgumentException) {
            return AiClientResult.Failure(
                kind = AiFailureKind.INVALID_CONFIG,
                userMessage = "请求头或地址包含非法字符，请检查模型配置",
            )
        }

        val startNanos = System.nanoTime()
        return executeCancellable(request, startNanos, cleanKey)
    }

    suspend fun testConnection(profile: AiModelProfile): AiClientResult {
        val pingMessages = listOf(
            AiChatMessage(role = "system", content = "You are a connectivity probe. Reply concisely."),
            AiChatMessage(role = "user", content = "Reply OK"),
        )
        return chatCompletion(profile = profile, messages = pingMessages, tools = null)
    }

    /**
     * Fetches available models from OpenAI-compatible `GET /models` endpoint (supports OpenAI,
     * DeepSeek, Gemini OpenAI-compatible `/v1beta/openai/models`, and standard HTTPS relays).
     */
    suspend fun fetchModels(
        baseUrl: String,
        apiKey: String,
    ): AiModelsListResult {
        val targetUrl = resolveModelsUrl(baseUrl, allowInsecureHttpForTesting)
            ?: return AiModelsListResult.Failure(
                kind = AiFailureKind.INVALID_CONFIG,
                userMessage = "接口地址无效，必须使用 HTTPS 地址",
            )
        val cleanKey = validateApiKey(apiKey)
            ?: return AiModelsListResult.Failure(
                kind = AiFailureKind.INVALID_CONFIG,
                userMessage = "API Key 格式无效（不能为空且不能包含空格、换行或非 ASCII 字符）",
            )

        val request = try {
            Request.Builder()
                .url(targetUrl)
                .header("Authorization", "Bearer $cleanKey")
                .header("Accept", "application/json")
                .get()
                .build()
        } catch (_: IllegalArgumentException) {
            return AiModelsListResult.Failure(
                kind = AiFailureKind.INVALID_CONFIG,
                userMessage = "请求头或地址包含非法字符，请检查模型配置",
            )
        }

        val startNanos = System.nanoTime()
        return suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }

            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (call.isCanceled() || !continuation.isActive) {
                            if (continuation.isActive) {
                                continuation.resume(
                                    AiModelsListResult.Failure(
                                        kind = AiFailureKind.CANCELLED,
                                        userMessage = "已取消拉取模型列表",
                                    ),
                                )
                            }
                            return
                        }
                        val failure = when (e) {
                            is SocketTimeoutException -> AiModelsListResult.Failure(
                                kind = AiFailureKind.TIMEOUT,
                                userMessage = "拉取模型列表超时，请稍后重试",
                            )
                            else -> AiModelsListResult.Failure(
                                kind = AiFailureKind.NETWORK,
                                userMessage = "网络连接失败，无法拉取模型列表",
                            )
                        }
                        if (continuation.isActive) continuation.resume(failure)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val latencyMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
                        val result = response.use { res ->
                            parseModelsHttpResponse(call, res, latencyMs, cleanKey)
                        }
                        if (continuation.isActive) continuation.resume(result)
                    }
                },
            )
        }
    }

    private fun parseModelsHttpResponse(
        call: Call,
        response: Response,
        latencyMs: Long,
        apiKeyForRedaction: String,
    ): AiModelsListResult {
        val code = response.code
        val contentType = response.header("Content-Type").orEmpty()
        if (contentType.contains("text/event-stream", ignoreCase = true)) {
            return AiModelsListResult.Failure(
                kind = AiFailureKind.PARSE_ERROR,
                userMessage = "服务端返回了流式 SSE 响应，请检查接口是否支持非流式请求",
                httpCode = code,
            )
        }
        val bodyText = try {
            readBoundedBody(call, response, MAX_RESPONSE_BYTES)
        } catch (e: CancellationException) {
            throw e
        } catch (_: ResponseTooLargeException) {
            return AiModelsListResult.Failure(
                kind = AiFailureKind.PARSE_ERROR,
                userMessage = "模型列表响应体超过 8 MB 上限",
                httpCode = code,
            )
        } catch (_: SocketTimeoutException) {
            return AiModelsListResult.Failure(
                kind = if (call.isCanceled()) AiFailureKind.CANCELLED else AiFailureKind.TIMEOUT,
                userMessage = if (call.isCanceled()) "已取消拉取模型列表" else "读取模型列表超时",
                httpCode = code,
            )
        } catch (_: IOException) {
            return AiModelsListResult.Failure(
                kind = if (call.isCanceled()) AiFailureKind.CANCELLED else AiFailureKind.NETWORK,
                userMessage = if (call.isCanceled()) "已取消拉取模型列表" else "读取模型列表时网络中断",
                httpCode = code,
            )
        }

        if (code in 300..399) {
            return AiModelsListResult.Failure(
                kind = AiFailureKind.REDIRECT_BLOCKED,
                userMessage = "接口发生重定向（HTTP $code），已拒绝跟随",
                httpCode = code,
            )
        }
        if (code !in 200..299) {
            val apiErrorSummary = extractSafeErrorMessage(bodyText, apiKeyForRedaction)
            val suffix = if (apiErrorSummary.isNotBlank()) "（$apiErrorSummary）" else ""
            val kind = when (code) {
                401, 403 -> AiFailureKind.UNAUTHORIZED
                404 -> AiFailureKind.NOT_FOUND
                429 -> AiFailureKind.RATE_LIMITED
                400, 422 -> AiFailureKind.BAD_REQUEST
                else -> AiFailureKind.SERVER_ERROR
            }
            val msg = when (code) {
                401, 403 -> "鉴权失败（HTTP $code），请检查 API Key$suffix"
                404 -> "该接口不支持自动拉取 /models（HTTP 404），可手动填写模型名称"
                429 -> "请求过于频繁（HTTP 429），请稍后再试$suffix"
                else -> "拉取模型列表失败（HTTP $code）$suffix"
            }
            return AiModelsListResult.Failure(kind = kind, userMessage = msg, httpCode = code)
        }

        return try {
            val root = json.parseToJsonElement(bodyText)
            val rawArray = when (root) {
                is JsonObject -> (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray)
                is JsonArray -> root
                else -> null
            } ?: return AiModelsListResult.Failure(
                kind = AiFailureKind.PARSE_ERROR,
                userMessage = "服务端未返回标准模型列表字段（data）",
                httpCode = code,
            )

            val rawIds = rawArray.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val rawId = (obj["id"] as? JsonPrimitive)?.contentOrNull
                    ?: (obj["name"] as? JsonPrimitive)?.contentOrNull
                    ?: return@mapNotNull null
                rawId.trim().removePrefix("models/").takeIf { it.isNotEmpty() }
            }.distinct()

            if (rawIds.isEmpty()) {
                return AiModelsListResult.Failure(
                    kind = AiFailureKind.PARSE_ERROR,
                    userMessage = "服务端返回的可用模型列表为空",
                    httpCode = code,
                )
            }

            val chatModels = rawIds.filterNot { isNonChatModelId(it) }.ifEmpty { rawIds }
            val sorted = chatModels.sortedWith(
                compareBy<String> { modelPriorityRank(it) }.thenBy { it.lowercase() },
            )
            AiModelsListResult.Success(models = sorted, latencyMs = latencyMs)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            AiModelsListResult.Failure(
                kind = AiFailureKind.PARSE_ERROR,
                userMessage = "模型列表响应解析失败，请手动输入 Model ID",
                httpCode = code,
            )
        }
    }

    private suspend fun executeCancellable(
        request: Request,
        startNanos: Long,
        apiKeyForRedaction: String,
    ): AiClientResult = suspendCancellableCoroutine { continuation ->
        val call = httpClient.newCall(request)
        continuation.invokeOnCancellation {
            call.cancel()
        }

        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (call.isCanceled() || !continuation.isActive) {
                        if (continuation.isActive) {
                            continuation.resume(
                                AiClientResult.Failure(
                                    kind = AiFailureKind.CANCELLED,
                                    userMessage = "已取消 AI 请求",
                                ),
                            )
                        }
                        return
                    }
                    val failure = when (e) {
                        is SocketTimeoutException -> AiClientResult.Failure(
                            kind = AiFailureKind.TIMEOUT,
                            userMessage = "AI 响应超时，请稍后重试或切换响应更快的模型",
                        )
                        else -> AiClientResult.Failure(
                            kind = AiFailureKind.NETWORK,
                            userMessage = "网络连接失败，请检查网络或接口地址是否可达",
                        )
                    }
                    if (continuation.isActive) {
                        continuation.resume(failure)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val latencyMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
                    val result = response.use { res ->
                        parseHttpResponse(call, res, latencyMs, apiKeyForRedaction)
                    }
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                }
            },
        )
    }

    private fun parseHttpResponse(
        call: Call,
        response: Response,
        latencyMs: Long,
        apiKeyForRedaction: String,
    ): AiClientResult {
        val code = response.code
        val contentType = response.header("Content-Type").orEmpty()
        if (contentType.contains("text/event-stream", ignoreCase = true)) {
            return AiClientResult.Failure(
                kind = AiFailureKind.PARSE_ERROR,
                userMessage = "服务端返回了流式 SSE 响应，请检查反代或模型接口是否支持非流式输出",
                httpCode = code,
            )
        }
        val bodyText = try {
            readBoundedBody(call, response, MAX_RESPONSE_BYTES)
        } catch (e: CancellationException) {
            throw e
        } catch (_: ResponseTooLargeException) {
            return AiClientResult.Failure(
                kind = AiFailureKind.PARSE_ERROR,
                userMessage = "AI 响应体超过 8 MB 上限",
                httpCode = code,
            )
        } catch (e: SocketTimeoutException) {
            return if (call.isCanceled()) {
                AiClientResult.Failure(
                    kind = AiFailureKind.CANCELLED,
                    userMessage = "已取消 AI 请求",
                    httpCode = code,
                )
            } else {
                AiClientResult.Failure(
                    kind = AiFailureKind.TIMEOUT,
                    userMessage = "AI 响应体读取超时，请稍后重试",
                    httpCode = code,
                )
            }
        } catch (_: IOException) {
            return if (call.isCanceled()) {
                AiClientResult.Failure(
                    kind = AiFailureKind.CANCELLED,
                    userMessage = "已取消 AI 请求",
                    httpCode = code,
                )
            } else {
                AiClientResult.Failure(
                    kind = AiFailureKind.NETWORK,
                    userMessage = "读取 AI 响应时网络中断，请稍后重试",
                    httpCode = code,
                )
            }
        }

        if (code in 300..399) {
            return AiClientResult.Failure(
                kind = AiFailureKind.REDIRECT_BLOCKED,
                userMessage = "接口发生重定向（HTTP $code），为保护密钥安全已拒绝跟随，请填写最终 HTTPS 接口地址",
                httpCode = code,
            )
        }

        if (code !in 200..299) {
            val apiErrorSummary = extractSafeErrorMessage(bodyText, apiKeyForRedaction)
            val suffix = if (apiErrorSummary.isNotBlank()) "（$apiErrorSummary）" else ""
            return when (code) {
                401, 403 -> AiClientResult.Failure(
                    kind = AiFailureKind.UNAUTHORIZED,
                    userMessage = "鉴权失败（HTTP $code），请检查 API Key 权限或余额$suffix",
                    httpCode = code,
                )
                400, 422 -> AiClientResult.Failure(
                    kind = AiFailureKind.BAD_REQUEST,
                    userMessage = "请求参数不被当前模型接受（HTTP $code）$suffix",
                    httpCode = code,
                )
                404 -> AiClientResult.Failure(
                    kind = AiFailureKind.NOT_FOUND,
                    userMessage = "接口路径或模型名称不存在（HTTP 404），请检查 Base URL 与 Model ID$suffix",
                    httpCode = code,
                )
                429 -> AiClientResult.Failure(
                    kind = AiFailureKind.RATE_LIMITED,
                    userMessage = "请求过于频繁或额度不足（HTTP 429），请稍后再试$suffix",
                    httpCode = code,
                )
                in 500..599 -> AiClientResult.Failure(
                    kind = AiFailureKind.SERVER_ERROR,
                    userMessage = "AI 服务端异常（HTTP $code），请稍后重试$suffix",
                    httpCode = code,
                )
                else -> AiClientResult.Failure(
                    kind = AiFailureKind.SERVER_ERROR,
                    userMessage = "AI 请求失败（HTTP $code）$suffix",
                    httpCode = code,
                )
            }
        }

        return try {
            val root = json.parseToJsonElement(bodyText).jsonObject
            val choices = root["choices"]?.jsonArray
            val firstChoice = choices?.firstOrNull()?.jsonObject
                ?: return AiClientResult.Failure(
                    kind = AiFailureKind.PARSE_ERROR,
                    userMessage = "AI 返回内容缺少有效的 choices 字段",
                    httpCode = code,
                )
            val messageObj = firstChoice["message"]?.jsonObject
                ?: return AiClientResult.Failure(
                    kind = AiFailureKind.PARSE_ERROR,
                    userMessage = "AI 返回内容缺少有效的 message 字段",
                    httpCode = code,
                )

            val contentText = extractContentText(messageObj["content"])
            val reasoning = messageObj["reasoning_content"]?.let { elem ->
                if (elem is JsonPrimitive) elem.contentOrNull else null
            }
            val toolCalls = extractToolCalls(messageObj["tool_calls"]).ifEmpty {
                extractLegacyFunctionCall(messageObj["function_call"])
            }
            val finishReason = firstChoice["finish_reason"]?.let { elem ->
                if (elem is JsonPrimitive) elem.contentOrNull else null
            }
            val model = root["model"]?.let { elem ->
                if (elem is JsonPrimitive) elem.contentOrNull else null
            }

            AiClientResult.Success(
                content = contentText,
                reasoningContent = reasoning,
                toolCalls = toolCalls,
                finishReason = finishReason,
                model = model,
                latencyMs = latencyMs,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            AiClientResult.Failure(
                kind = AiFailureKind.PARSE_ERROR,
                userMessage = "AI 响应不是有效的 OpenAI 兼容 JSON 格式",
                httpCode = code,
            )
        }
    }

    internal fun buildRequestJson(
        modelName: String,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>? = null,
        reasoningEffort: AiReasoningEffort = AiReasoningEffort.DEFAULT,
    ): String {
        val body = buildJsonObject {
            put("model", modelName)
            put("stream", false)
            reasoningEffort.apiValue?.let { effort ->
                put("reasoning_effort", effort)
            }
            put(
                "messages",
                buildJsonArray {
                    messages.forEach { msg ->
                        add(
                            buildJsonObject {
                                put("role", msg.role)
                                when {
                                    !msg.parts.isNullOrEmpty() -> {
                                        put(
                                            "content",
                                            buildJsonArray {
                                                msg.parts.forEach { part ->
                                                    when (part) {
                                                        is AiContentPart.Text -> add(
                                                            buildJsonObject {
                                                                put("type", "text")
                                                                put("text", part.text)
                                                            },
                                                        )
                                                        is AiContentPart.ImageUrl -> add(
                                                            buildJsonObject {
                                                                put("type", "image_url")
                                                                put(
                                                                    "image_url",
                                                                    buildJsonObject {
                                                                        put("url", part.dataUri)
                                                                    },
                                                                )
                                                            },
                                                        )
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    msg.content != null -> put("content", msg.content)
                                    else -> put("content", "")
                                }
                                if (msg.reasoningContent != null) {
                                    put("reasoning_content", msg.reasoningContent)
                                }
                                if (!msg.toolCalls.isNullOrEmpty()) {
                                    put(
                                        "tool_calls",
                                        buildJsonArray {
                                            msg.toolCalls.forEach { tc ->
                                                add(
                                                    buildJsonObject {
                                                        put("id", tc.id)
                                                        put("type", "function")
                                                        put(
                                                            "function",
                                                            buildJsonObject {
                                                                put("name", tc.name)
                                                                put("arguments", tc.argumentsJson)
                                                            },
                                                        )
                                                        tc.extraContent?.let { extra ->
                                                            put("extra_content", extra)
                                                        }
                                                    },
                                                )
                                            }
                                        },
                                    )
                                }
                                if (msg.toolCallId != null) {
                                    put("tool_call_id", msg.toolCallId)
                                }
                            },
                        )
                    }
                },
            )
            if (!tools.isNullOrEmpty()) {
                put(
                    "tools",
                    buildJsonArray {
                        tools.forEach { tool ->
                            add(
                                buildJsonObject {
                                    put("type", "function")
                                    put(
                                        "function",
                                        buildJsonObject {
                                            put("name", tool.name)
                                            put("description", tool.description)
                                            put("parameters", tool.parametersSchema)
                                        },
                                    )
                                },
                            )
                        }
                    },
                )
            }
        }
        return json.encodeToString(JsonObject.serializer(), body)
    }

    private fun extractContentText(element: JsonElement?): String = when (element) {
        null, is JsonNull -> ""
        is JsonPrimitive -> element.contentOrNull.orEmpty()
        is JsonArray -> buildString {
            element.forEach { part ->
                val obj = part as? JsonObject ?: return@forEach
                val text = obj["text"]?.let { (it as? JsonPrimitive)?.contentOrNull }
                if (!text.isNullOrEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append(text)
                }
            }
        }
        else -> ""
    }

    private fun extractToolCalls(element: JsonElement?): List<AiToolCall> {
        val arr = element as? JsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { index, item ->
            val obj = item as? JsonObject ?: return@mapIndexedNotNull null
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: "call_${index + 1}"
            val fnObj = obj["function"] as? JsonObject ?: return@mapIndexedNotNull null
            val name = (fnObj["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapIndexedNotNull null
            val args = extractToolArguments(fnObj["arguments"])
            val extraContent = obj["extra_content"] as? JsonObject
            AiToolCall(
                id = id,
                name = name,
                argumentsJson = args,
                extraContent = extraContent,
            )
        }
    }

    private fun extractLegacyFunctionCall(element: JsonElement?): List<AiToolCall> {
        val fnObj = element as? JsonObject ?: return emptyList()
        val name = (fnObj["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: return emptyList()
        val args = extractToolArguments(fnObj["arguments"])
        return listOf(AiToolCall(id = "call_1", name = name, argumentsJson = args))
    }

    private fun extractToolArguments(rawArgs: JsonElement?): String = when (rawArgs) {
        is JsonPrimitive -> rawArgs.contentOrNull?.trim()?.ifEmpty { "{}" } ?: "{}"
        is JsonObject -> json.encodeToString(JsonObject.serializer(), rawArgs)
        else -> "{}"
    }

    private fun extractSafeErrorMessage(
        bodyText: String,
        apiKeyForRedaction: String,
    ): String {
        if (bodyText.isBlank()) return ""
        return try {
            val root = json.parseToJsonElement(bodyText) as? JsonObject ?: return ""
            val errObj = root["error"]
            val raw = when (errObj) {
                is JsonObject -> (errObj["message"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                is JsonPrimitive -> errObj.contentOrNull.orEmpty()
                else -> (root["message"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            }
            var scrubbed = raw
                .replace(Regex("sk-[A-Za-z0-9_-]{8,}"), "sk-***")
                .replace(Regex("AIza[0-9A-Za-z_-]{12,}"), "AIza***")
                .replace(Regex("Bearer\\s+\\S+", RegexOption.IGNORE_CASE), "Bearer ***")
            if (apiKeyForRedaction.length >= 4) {
                scrubbed = scrubbed.replace(apiKeyForRedaction, "***")
            }
            scrubbed.trim().take(120)
        } catch (_: Exception) {
            ""
        }
    }

    companion object {
        private val MEDIA_TYPE_JSON = "application/json; charset=utf-8".toMediaType()

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(150, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        /**
         * Explicit HttpUrl normalization preserving query params:
         * - Ends with `/chat/completions` -> keep as-is
         * - Empty or `/` path (e.g. `https://api.deepseek.com`) -> append `/v1/chat/completions`
         * - Non-empty path (e.g. `/v1`, `/v1beta/openai`, `/api/v3`, `/compatible-mode/v1`) -> append `/chat/completions`
         */
        fun resolveChatCompletionsUrl(
            rawBaseUrl: String,
            allowInsecureHttp: Boolean = false,
        ): HttpUrl? {
            val trimmed = rawBaseUrl.trim()
            if (trimmed.isEmpty()) return null
            val parsed = trimmed.toHttpUrlOrNull() ?: return null
            if (!allowInsecureHttp && !parsed.isHttps) return null
            if (parsed.scheme != "https" && parsed.scheme != "http") return null

            val nonEmptySegments = parsed.pathSegments.filter { it.isNotEmpty() }
            val builder = parsed.newBuilder().encodedPath("/")

            val finalSegments = when {
                nonEmptySegments.size >= 2 &&
                    nonEmptySegments[nonEmptySegments.size - 2].equals("chat", ignoreCase = true) &&
                    nonEmptySegments.last().equals("completions", ignoreCase = true) -> nonEmptySegments
                nonEmptySegments.isEmpty() -> listOf("v1", "chat", "completions")
                else -> nonEmptySegments + listOf("chat", "completions")
            }
            finalSegments.forEach { builder.addPathSegment(it) }
            return builder.build()
        }

        fun resolveModelsUrl(
            rawBaseUrl: String,
            allowInsecureHttp: Boolean = false,
        ): HttpUrl? {
            val trimmed = rawBaseUrl.trim()
            if (trimmed.isEmpty()) return null
            val parsed = trimmed.toHttpUrlOrNull() ?: return null
            if (!allowInsecureHttp && !parsed.isHttps) return null
            if (parsed.scheme != "https" && parsed.scheme != "http") return null

            val nonEmptySegments = parsed.pathSegments.filter { it.isNotEmpty() }
            val builder = parsed.newBuilder().encodedPath("/")
            val finalSegments = when {
                nonEmptySegments.size >= 2 &&
                    nonEmptySegments[nonEmptySegments.size - 2].equals("chat", ignoreCase = true) &&
                    nonEmptySegments.last().equals("completions", ignoreCase = true) ->
                    nonEmptySegments.dropLast(2) + "models"
                nonEmptySegments.isNotEmpty() &&
                    nonEmptySegments.last().equals("models", ignoreCase = true) ->
                    nonEmptySegments
                nonEmptySegments.isEmpty() -> listOf("v1", "models")
                else -> nonEmptySegments + "models"
            }
            finalSegments.forEach { builder.addPathSegment(it) }
            return builder.build()
        }

        fun isOfficialAutoFetchBaseUrl(rawBaseUrl: String): Boolean {
            val host = rawBaseUrl.trim().toHttpUrlOrNull()?.host?.lowercase() ?: return false
            return host == "api.openai.com" ||
                host == "api.deepseek.com" ||
                host == "generativelanguage.googleapis.com"
        }

        /**
         * Best-effort vision capability inference for common official model families.
         * Returns `null` for unfamiliar custom IDs so user toggle is preserved.
         */
        fun inferSupportsVision(modelId: String): Boolean? {
            val id = modelId.trim().lowercase()
            if (id.isEmpty()) return null
            return when {
                id.startsWith("deepseek-chat") || id.startsWith("deepseek-reasoner") ||
                    id.startsWith("gpt-3.5") -> false
                id.startsWith("gpt-4o") || id.startsWith("gpt-4.1") || id.startsWith("gpt-5") ||
                    id.startsWith("o1") || id.startsWith("o3") || id.startsWith("o4") ||
                    id.startsWith("gemini-") ||
                    id.startsWith("deepseek-flash") || id.startsWith("deepseek-v4") || id.startsWith("deepseek-vl") ||
                    id.startsWith("claude-3") || id.startsWith("claude-4") ||
                    id.startsWith("claude-sonnet-4") || id.startsWith("claude-opus-4") ||
                    id.startsWith("claude-haiku-4") ||
                    id.contains("-vl") || id.contains("vision") || id.startsWith("glm-4v") -> true
                else -> null
            }
        }

        private fun isNonChatModelId(modelId: String): Boolean {
            val id = modelId.lowercase()
            return NON_CHAT_KEYWORDS.any { kw -> id.contains(kw) }
        }

        private fun modelPriorityRank(modelId: String): Int {
            val id = modelId.lowercase()
            return when {
                id == "gpt-5.6-luna" || id == "deepseek-flash" || id == "gemini-3.8-flash" -> 0
                id == "gpt-5.6-terra" || id == "gpt-5.6-sol" || id == "gpt-5.6" ||
                    id == "deepseek-v4-pro" || id == "gemini-4-neon" ||
                    id == "gemini-4-carbon" || id == "gemini-3.5-flash-lite" -> 1
                id.startsWith("gpt-5") || id.startsWith("gemini-4") ||
                    id.startsWith("gemini-3") || id.startsWith("deepseek-v4") ||
                    id.startsWith("deepseek-flash") -> 2
                id.startsWith("gpt-4.1") || id.startsWith("o4") || id.startsWith("gemini-2.5") ||
                    id == "gpt-4o-mini" || id == "gpt-4o" ||
                    id == "deepseek-chat" || id == "deepseek-reasoner" -> 3
                id.startsWith("gpt-4o") || id.startsWith("o3") || id.startsWith("gemini-2.0") ||
                    id.startsWith("deepseek") || id.startsWith("claude") || id.startsWith("qwen") -> 4
                else -> 5
            }
        }

        private val NON_CHAT_KEYWORDS = listOf(
            "embedding", "whisper", "tts", "dall-e", "moderation",
            "babbage", "davinci", "curie", "ada", "sora", "imagen",
            "veo", "aqa", "realtime", "transcribe", "audio-preview",
        )

        fun isValidHttpsBaseUrl(rawBaseUrl: String): Boolean =
            resolveChatCompletionsUrl(rawBaseUrl, allowInsecureHttp = false) != null

        /**
         * Validates trimmed API key contains only printable non-whitespace ASCII characters
         * so OkHttp Authorization headers never throw IllegalArgumentException.
         */
        fun validateApiKey(rawKey: String): String? {
            val trimmed = rawKey.trim()
            if (trimmed.isEmpty()) return null
            for (ch in trimmed) {
                if (ch.code !in 0x21..0x7E) return null
            }
            return trimmed
        }

        const val MAX_RESPONSE_BYTES: Int = 8 * 1024 * 1024 // 8 MiB

        private class ResponseTooLargeException : IOException("AI response exceeded max size")

        private fun readBoundedBody(call: Call, response: Response, maxBytes: Int): String {
            val body = response.body ?: return ""
            val declaredLen = body.contentLength()
            if (declaredLen > maxBytes) {
                throw ResponseTooLargeException()
            }
            val stream = body.byteStream()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                if (call.isCanceled()) throw IOException("canceled")
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                total += read
                if (total > maxBytes) {
                    throw ResponseTooLargeException()
                }
                out.write(buffer, 0, read)
            }
            val charset = body.contentType()?.charset(StandardCharsets.UTF_8) ?: StandardCharsets.UTF_8
            val decoded = out.toString(charset.name())
            return if (charset == StandardCharsets.UTF_8 && decoded.startsWith('\uFEFF')) {
                decoded.substring(1)
            } else {
                decoded
            }
        }
    }
}
