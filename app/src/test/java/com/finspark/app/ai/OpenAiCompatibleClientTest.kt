package com.finspark.app.ai

import com.finspark.app.ai.client.AiChatMessage
import com.finspark.app.ai.client.AiClientResult
import com.finspark.app.ai.client.AiContentPart
import com.finspark.app.ai.client.AiFailureKind
import com.finspark.app.ai.client.AiModelsListResult
import com.finspark.app.ai.client.AiToolDefinition
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.AiReasoningEffort
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class OpenAiCompatibleClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OpenAiCompatibleClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val testOkHttp = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        client = OpenAiCompatibleClient(testOkHttp, allowInsecureHttpForTesting = true)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun urlNormalization_handlesAllPresetsQueryParamsAndRejectsHttpInProduction() {
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            OpenAiCompatibleClient.resolveChatCompletionsUrl("https://api.openai.com/v1")?.toString(),
        )
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            OpenAiCompatibleClient.resolveChatCompletionsUrl("https://api.deepseek.com")?.toString(),
        )
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            OpenAiCompatibleClient.resolveChatCompletionsUrl("https://api.deepseek.com/")?.toString(),
        )
        // Gemini OpenAI-compatible path MUST NOT duplicate /v1
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
            OpenAiCompatibleClient.resolveChatCompletionsUrl(
                "https://generativelanguage.googleapis.com/v1beta/openai/",
            )?.toString(),
        )
        // Full endpoint preserved along with query params
        assertEquals(
            "https://proxy.example.com/api/v3/chat/completions?api-version=2025-01",
            OpenAiCompatibleClient.resolveChatCompletionsUrl(
                "https://proxy.example.com/api/v3/chat/completions?api-version=2025-01",
            )?.toString(),
        )
        // Production strictly rejects cleartext HTTP
        assertNull(OpenAiCompatibleClient.resolveChatCompletionsUrl("http://api.openai.com/v1", allowInsecureHttp = false))

        // resolveModelsUrl normalizes all official & custom patterns
        assertEquals(
            "https://api.openai.com/v1/models",
            OpenAiCompatibleClient.resolveModelsUrl("https://api.openai.com/v1")?.toString(),
        )
        assertEquals(
            "https://api.deepseek.com/v1/models",
            OpenAiCompatibleClient.resolveModelsUrl("https://api.deepseek.com")?.toString(),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai/models",
            OpenAiCompatibleClient.resolveModelsUrl("https://generativelanguage.googleapis.com/v1beta/openai/")?.toString(),
        )
        assertEquals(
            "https://proxy.example.com/v1/models?key=abc",
            OpenAiCompatibleClient.resolveModelsUrl("https://proxy.example.com/v1/chat/completions?key=abc")?.toString(),
        )
        assertEquals(true, OpenAiCompatibleClient.inferSupportsVision("gpt-5.6-luna"))
        assertEquals(true, OpenAiCompatibleClient.inferSupportsVision("gemini-3.8-flash"))
        assertEquals(true, OpenAiCompatibleClient.inferSupportsVision("deepseek-flash"))
        assertEquals(true, OpenAiCompatibleClient.inferSupportsVision("deepseek-v4-pro"))
        assertEquals(false, OpenAiCompatibleClient.inferSupportsVision("deepseek-chat"))
        assertNull(OpenAiCompatibleClient.inferSupportsVision("my-custom-finetune"))
    }

    @Test
    fun fetchModels_filtersNonChatModelsStripsGeminiPrefixSortsAndRedactsKey() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "data": [
                        {"id": "text-embedding-3-large"},
                        {"id": "whisper-1"},
                        {"id": "models/gemini-3.8-flash"},
                        {"id": "gpt-5.6-luna"},
                        {"id": "deepseek-flash"},
                        {"id": "z-custom-chat"}
                      ]
                    }
                    """.trimIndent(),
                ),
        )
        val res = client.fetchModels(server.url("/v1").toString(), "sk-fetch-key-123")
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/v1/models", req.path)
        assertEquals("Bearer sk-fetch-key-123", req.getHeader("Authorization"))

        assertTrue(res is AiModelsListResult.Success)
        val models = (res as AiModelsListResult.Success).models
        assertFalse(models.contains("text-embedding-3-large"))
        assertFalse(models.contains("whisper-1"))
        assertTrue(models.contains("gemini-3.8-flash"))
        assertEquals(listOf("deepseek-flash", "gemini-3.8-flash", "gpt-5.6-luna", "z-custom-chat"), models)

        // JsonNull "data" falls back to "models" array
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":null,"models":[{"name":"models/gemini-4-neon"}]}"""),
        )
        val fallbackRes = client.fetchModels(server.url("/v1").toString(), "sk-fetch-key-123") as AiModelsListResult.Success
        assertEquals(listOf("gemini-4-neon"), fallbackRes.models)
        server.takeRequest()

        // 401 error redacts key
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad sk-fetch-key-123"}}"""))
        val err = client.fetchModels(server.url("/v1").toString(), "sk-fetch-key-123") as AiModelsListResult.Failure
        assertEquals(AiFailureKind.UNAUTHORIZED, err.kind)
        assertFalse(err.userMessage.contains("sk-fetch-key-123"))
        server.takeRequest()
    }

    @Test
    fun chatCompletion_omitsNullOptionalFieldsPreservesReasoningAndToolCallsAndHandlesVision() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "model": "deepseek-reasoner",
                      "choices": [
                        {
                          "finish_reason": "tool_calls",
                          "message": {
                            "role": "assistant",
                            "content": null,
                            "reasoning_content": "Let me look up period summary first.",
                            "tool_calls": [
                              {
                                "id": "call_1",
                                "type": "function",
                                "function": {
                                  "name": "get_period_summary",
                                  "arguments": "{\"month\":\"2026-12\"}"
                                }
                              }
                            ]
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val profile = AiModelProfile(
            id = "p1",
            name = "DeepSeek Reasoner",
            baseUrl = server.url("/").toString(),
            apiKey = "sk-test-valid-1234",
            modelName = "deepseek-reasoner",
            supportsVision = true,
        )
        val result = client.chatCompletion(
            profile = profile,
            messages = listOf(
                AiChatMessage(
                    role = "user",
                    parts = listOf(
                        AiContentPart.Text("识别这张图"),
                        AiContentPart.ImageUrl("data:image/jpeg;base64,AAAA"),
                    ),
                ),
            ),
            tools = listOf(
                AiToolDefinition(
                    name = "get_period_summary",
                    description = "Read monthly summary",
                    parametersSchema = buildJsonObject { put("type", "object") },
                ),
            ),
        )

        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer sk-test-valid-1234", recorded.getHeader("Authorization"))

        val reqObj = Json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertEquals("false", reqObj["stream"]?.jsonPrimitive?.content)
        assertFalse(reqObj.containsKey("temperature"))
        assertFalse(reqObj.containsKey("max_tokens"))
        assertFalse(reqObj.containsKey("response_format"))
        assertFalse(reqObj.containsKey("reasoning_effort"))

        // Explicit reasoningEffort emits "reasoning_effort"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"model":"gpt-5.6-sol","choices":[{"message":{"role":"assistant","content":"OK"}}]}"""),
        )
        val effortResult = client.chatCompletion(
            profile = profile.copy(modelName = "gpt-5.6-sol", reasoningEffort = AiReasoningEffort.HIGH),
            messages = listOf(AiChatMessage(role = "user", content = "hi")),
        )
        assertTrue(effortResult is AiClientResult.Success)
        val effortReq = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("high", effortReq["reasoning_effort"]?.jsonPrimitive?.content)
        val userMsg = reqObj["messages"]!!.jsonArray[0].jsonObject
        assertFalse(userMsg.containsKey("reasoning_content"))
        assertFalse(userMsg.containsKey("tool_calls"))
        assertEquals("image_url", userMsg["content"]!!.jsonArray[1].jsonObject["type"]!!.jsonPrimitive.content)

        assertTrue(result is AiClientResult.Success)
        val ok = result as AiClientResult.Success
        assertEquals("", ok.content)
        assertEquals("Let me look up period summary first.", ok.reasoningContent)
        assertEquals("tool_calls", ok.finishReason)
        assertEquals(1, ok.toolCalls.size)
        assertEquals("get_period_summary", ok.toolCalls[0].name)
    }

    @Test
    fun client_blocksRedirectsValidatesApiKeyMapsErrorsAndCancelsInFlightCalls() = runTest {
        val baseProfile = AiModelProfile(
            id = "p1",
            name = "Test",
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-valid-key-9999",
            modelName = "gpt-4o-mini",
        )

        // Invalid API key with newline must fail cleanly before network
        val badKeyResult = client.testConnection(baseProfile.copy(apiKey = "sk-bad\nkey"))
        assertTrue(badKeyResult is AiClientResult.Failure)
        assertEquals(AiFailureKind.INVALID_CONFIG, (badKeyResult as AiClientResult.Failure).kind)
        assertEquals(0, server.requestCount)

        // 302 redirect is blocked so Authorization header never leaks
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "https://evil.example.com/v1/chat/completions"))
        val redirectResult = client.testConnection(baseProfile)
        assertTrue(redirectResult is AiClientResult.Failure)
        assertEquals(AiFailureKind.REDIRECT_BLOCKED, (redirectResult as AiClientResult.Failure).kind)
        server.takeRequest()

        // 401 error scrubs any echoed sk-... or non-sk (e.g. Gemini AIza...) token
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"message":"Incorrect API key provided: sk-valid-key-9999"}}"""),
        )
        val unauthResult = client.testConnection(baseProfile)
        assertTrue(unauthResult is AiClientResult.Failure)
        val unauth = unauthResult as AiClientResult.Failure
        assertEquals(AiFailureKind.UNAUTHORIZED, unauth.kind)
        assertFalse(unauth.userMessage.contains("sk-valid-key-9999"))
        server.takeRequest()

        val geminiKeyProfile = baseProfile.copy(apiKey = "AIzaSyExampleKey123456789")
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"error":{"message":"Key AIzaSyExampleKey123456789 rejected"}}"""),
        )
        val geminiErr = client.testConnection(geminiKeyProfile) as AiClientResult.Failure
        assertEquals(AiFailureKind.UNAUTHORIZED, geminiErr.kind)
        assertFalse(geminiErr.userMessage.contains("AIzaSyExampleKey123456789"))
        server.takeRequest()

        // 400 BAD_REQUEST distinguished for M4 non-tool fallback
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"tools not supported"}}"""))
        val badReq = client.testConnection(baseProfile)
        assertEquals(AiFailureKind.BAD_REQUEST, (badReq as AiClientResult.Failure).kind)
        server.takeRequest()

        // Coroutine cancellation cleanly cancels slow call without hanging
        server.enqueue(
            MockResponse()
                .setBodyDelay(3, TimeUnit.SECONDS)
                .setResponseCode(200)
                .setBody("""{"choices":[{"message":{"content":"OK"}}]}"""),
        )
        val job = launch {
            client.testConnection(baseProfile)
        }
        delay(100)
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
    }

    @Test
    fun client_recoversMissingToolCallIdPreservesExtraContentAndParsesLegacyFunctionCall() = runTest {
        val profile = AiModelProfile(
            id = "p1",
            name = "Test",
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-valid-key-9999",
            modelName = "gemini-3.8-flash",
        )

        // 1. Missing/blank tool_call id + extra_content (e.g. thought_signature)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "choices": [{
                        "finish_reason": "tool_calls",
                        "message": {
                          "role": "assistant",
                          "content": null,
                          "tool_calls": [{
                            "id": "",
                            "type": "function",
                            "extra_content": {"google": {"thought_signature": "sig-abc"}},
                            "function": {
                              "name": "propose_ledger_changes",
                              "arguments": "{\"summary\":\"test\",\"operations\":[]}"
                            }
                          }]
                        }
                      }]
                    }
                    """.trimIndent(),
                ),
        )
        val res1 = client.chatCompletion(profile, listOf(AiChatMessage(role = "user", content = "整理"))) as AiClientResult.Success
        server.takeRequest()
        assertEquals(1, res1.toolCalls.size)
        val tc = res1.toolCalls.first()
        assertEquals("call_1", tc.id)
        assertEquals("propose_ledger_changes", tc.name)
        assertEquals("sig-abc", tc.extraContent?.get("google")?.jsonObject?.get("thought_signature")?.jsonPrimitive?.content)

        // Round-trip extra_content back to provider
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"role":"assistant","content":"ok"}}]}"""),
        )
        client.chatCompletion(
            profile,
            listOf(
                AiChatMessage(role = "user", content = "整理"),
                AiChatMessage(role = "assistant", content = null, toolCalls = listOf(tc)),
                AiChatMessage(role = "tool", content = "{}", toolCallId = tc.id),
            ),
        )
        val req2 = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val forwardedTc = req2["messages"]!!.jsonArray[1].jsonObject["tool_calls"]!!.jsonArray[0].jsonObject
        assertEquals("sig-abc", forwardedTc["extra_content"]!!.jsonObject["google"]!!.jsonObject["thought_signature"]!!.jsonPrimitive.content)

        // 2. Legacy function_call fallback
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "choices": [{
                        "message": {
                          "role": "assistant",
                          "function_call": {
                            "name": "search_transactions",
                            "arguments": "{\"start_date\":\"2026-12-01\",\"end_date\":\"2026-12-22\"}"
                          }
                        }
                      }]
                    }
                    """.trimIndent(),
                ),
        )
        val resLegacy = client.chatCompletion(profile, listOf(AiChatMessage(role = "user", content = "查账"))) as AiClientResult.Success
        server.takeRequest()
        assertEquals(1, resLegacy.toolCalls.size)
        assertEquals("call_1", resLegacy.toolCalls[0].id)
        assertEquals("search_transactions", resLegacy.toolCalls[0].name)
    }

    @Test
    fun client_fastFailsOnSseAndRejectsOversizedBody() = runTest {
        val profile = AiModelProfile(
            id = "p1",
            name = "Test",
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-valid-key-9999",
            modelName = "gpt-5",
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream; charset=utf-8")
                .setBody("data: {\"choices\":[]}\n\n"),
        )
        val sseRes = client.chatCompletion(profile, listOf(AiChatMessage(role = "user", content = "hi")))
        assertTrue(sseRes is AiClientResult.Failure)
        assertTrue((sseRes as AiClientResult.Failure).userMessage.contains("SSE"))
        server.takeRequest()

        val oversized = ByteArray(OpenAiCompatibleClient.MAX_RESPONSE_BYTES + 1) { 'x'.code.toByte() }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(okio.Buffer().write(oversized)),
        )
        val bigRes = client.chatCompletion(profile, listOf(AiChatMessage(role = "user", content = "hi")))
        assertTrue(bigRes is AiClientResult.Failure)
        assertTrue((bigRes as AiClientResult.Failure).userMessage.contains("8 MB"))
        server.takeRequest()
    }
}
