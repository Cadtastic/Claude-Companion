package dev.companion.data.anthropic

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import dev.companion.domain.fake.FakeSecretStore
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.Effort
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Message
import dev.companion.domain.model.Role
import dev.companion.domain.model.StopReason
import dev.companion.domain.model.TokenUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AnthropicLlmGatewayTest {
    private lateinit var server: MockWebServer
    private val secrets = FakeSecretStore("test-key")

    private val gateway by lazy {
        AnthropicLlmGateway(
            secrets = secrets,
            baseUrl = { server.url("/").toString() },
            clients = { key, url -> AnthropicOkHttpClient.builder().apiKey(key).baseUrl(url!!).maxRetries(0).build() },
            ioDispatcher = Dispatchers.Unconfined,
        )
    }

    private val request =
        ChatRequest(
            model = "test-model",
            systemPrompt = "Be brief.",
            messages = listOf(Message.user("hi")),
            maxTokens = 1_000,
            effort = Effort.LOW,
        )

    @BeforeEach
    fun start() {
        server = MockWebServer().apply { start() }
    }

    @AfterEach
    fun stop() {
        server.shutdown()
    }

    @Test
    fun `streams text and completes with usage`() = runTest {
        server.enqueue(sse(textEvents("Hel", "lo"), stopReason = "end_turn"))

        val deltas = gateway.stream(request).toList()

        assertEquals(
            listOf(
                ChatDelta.Text("Hel"),
                ChatDelta.Text("lo"),
                ChatDelta.Completed(StopReason.END_TURN, TokenUsage(inputTokens = 12, outputTokens = 7)),
            ),
            deltas,
        )
    }

    @Test
    fun `sends model, system, effort, key and the refusal fallback`() = runTest {
        server.enqueue(sse(textEvents("ok"), stopReason = "end_turn"))

        gateway.stream(request).toList()

        val recorded = server.takeRequest()
        assertEquals("/v1/messages", recorded.requestUrl!!.encodedPath)
        // The SDK sends the key as x-api-key or as a bearer token depending on its API version.
        val auth = recorded.getHeader("x-api-key") ?: recorded.getHeader("Authorization")?.removePrefix("Bearer ")
        assertEquals("test-key", auth)
        assertTrue(recorded.getHeader("anthropic-beta")!!.contains("server-side-fallback-2026-07-01"))
        val body = Json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertEquals("test-model", body["model"]!!.jsonPrimitive.content)
        assertEquals("Be brief.", body["system"]!!.jsonPrimitive.content)
        assertEquals("default", body["fallbacks"]!!.jsonPrimitive.content)
        assertEquals("low", body["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
        assertEquals(true, body["stream"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `omits the fallback when the mode opts out and maps images`() = runTest {
        server.enqueue(sse(textEvents("a cat"), stopReason = "end_turn"))
        val image = ImageBytes(byteArrayOf(1, 2, 3), "image/png")
        val withImage =
            request.copy(
                refusalFallback = false,
                messages = listOf(
                    Message(Role.USER, listOf(ContentPart.Image(image), ContentPart.Text("what is it?"))),
                ),
            )

        gateway.stream(withImage).toList()

        val recorded = server.takeRequest()
        assertEquals(null, recorded.getHeader("anthropic-beta")?.takeIf { it.contains("fallback") })
        val body = Json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertEquals(null, body["fallbacks"])
        val blocks = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        val source = blocks[0].jsonObject["source"]!!.jsonObject
        assertEquals("base64", source["type"]!!.jsonPrimitive.content)
        assertEquals("image/png", source["media_type"]!!.jsonPrimitive.content)
        assertEquals("AQID", source["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a refusal is reported with its category`() = runTest {
        server.enqueue(
            sse(
                emptyList(),
                stopReason = "refusal",
                stopDetails = """{"type":"refusal","category":"cyber","explanation":null}""",
            ),
        )

        assertEquals(listOf<ChatDelta>(ChatDelta.Refused("cyber")), gateway.stream(request).toList())
    }

    @Test
    fun `http errors map to typed failures`() = runTest {
        val cases =
            listOf(
                401 to LlmError.Unauthorized,
                429 to LlmError.RateLimited,
                529 to LlmError.Overloaded,
            )
        for ((status, expected) in cases) {
            server.enqueue(error(status))
            assertEquals(listOf<ChatDelta>(ChatDelta.Failed(expected)), gateway.stream(request).toList())
        }
    }

    @Test
    fun `a missing key fails without calling the api`() = runTest {
        secrets.clearApiKey()

        assertEquals(listOf<ChatDelta>(ChatDelta.Failed(LlmError.MissingApiKey)), gateway.stream(request).toList())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `an error event inside the stream maps to its type`() = runTest {
        val body =
            event(
                "error",
                """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""",
            )
        server.enqueue(MockResponse().setHeader("content-type", "text/event-stream").setBody(body))

        assertEquals(listOf<ChatDelta>(ChatDelta.Failed(LlmError.Overloaded)), gateway.stream(request).toList())
    }

    @Test
    fun `malformed stream data fails instead of throwing`() = runTest {
        server.enqueue(
            MockResponse()
                .setHeader("content-type", "text/event-stream")
                .setBody(event("message_start", "{ not json")),
        )

        val deltas = gateway.stream(request).toList()

        assertEquals(1, deltas.size)
        assertTrue(deltas.single() is ChatDelta.Failed)
    }

    private fun textEvents(vararg chunks: String): List<String> = chunks.map { chunk ->
        event(
            "content_block_delta",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$chunk"}}""",
        )
    }

    private fun sse(body: List<String>, stopReason: String, stopDetails: String = "null"): MockResponse {
        val events =
            buildList {
                add(
                    event(
                        "message_start",
                        """{"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant",""" +
                            """"model":"test-model","content":[],"stop_reason":null,"stop_sequence":null,""" +
                            """"usage":{"input_tokens":12,"output_tokens":1}}}""",
                    ),
                )
                add(
                    event(
                        "content_block_start",
                        """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                    ),
                )
                addAll(body)
                add(event("content_block_stop", """{"type":"content_block_stop","index":0}"""))
                add(
                    event(
                        "message_delta",
                        """{"type":"message_delta","delta":{"stop_reason":"$stopReason","stop_sequence":null,""" +
                            """"stop_details":$stopDetails},"usage":{"output_tokens":7}}""",
                    ),
                )
                add(event("message_stop", """{"type":"message_stop"}"""))
            }
        return MockResponse()
            .setHeader("content-type", "text/event-stream")
            .setBody(events.joinToString(""))
    }

    private fun event(name: String, data: String) = "event: $name\ndata: $data\n\n"

    private fun error(status: Int) = MockResponse()
        .setResponseCode(status)
        .setHeader("content-type", "application/json")
        .setBody("""{"type":"error","error":{"type":"error","message":"status $status"}}""")
}
