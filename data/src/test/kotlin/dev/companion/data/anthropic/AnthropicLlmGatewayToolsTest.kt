package dev.companion.data.anthropic

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import dev.companion.domain.fake.FakeSecretStore
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.Message
import dev.companion.domain.model.RemoteToolServer
import dev.companion.domain.model.Role
import dev.companion.domain.model.StopReason
import dev.companion.domain.model.ToolCall
import dev.companion.domain.model.ToolResult
import dev.companion.domain.model.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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

class AnthropicLlmGatewayToolsTest {
    private lateinit var server: MockWebServer

    private val gateway by lazy {
        AnthropicLlmGateway(
            secrets = FakeSecretStore("test-key"),
            baseUrl = { server.url("/").toString() },
            clients = { key, url -> AnthropicOkHttpClient.builder().apiKey(key).baseUrl(url!!).maxRetries(0).build() },
            ioDispatcher = Dispatchers.Unconfined,
        )
    }

    private val schema = """{"type":"object","properties":{"room":{"type":"string"}},"required":["room"]}"""
    private val request =
        ChatRequest(
            model = "test-model",
            systemPrompt = null,
            messages = listOf(Message.user("light on")),
            maxTokens = 1_000,
            refusalFallback = false,
            tools = listOf(ToolSpec("home__light_on", "[home] Turns on a light.", schema)),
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
    fun `sends device tools with their schema`() = runTest {
        server.enqueue(toolUseStream())

        gateway.stream(request).toList()

        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val tool = body["tools"]!!.jsonArray.single().jsonObject
        assertEquals("home__light_on", tool["name"]!!.jsonPrimitive.content)
        assertEquals("[home] Turns on a light.", tool["description"]!!.jsonPrimitive.content)
        assertEquals(Json.parseToJsonElement(schema), tool["input_schema"])
        assertEquals(null, body["mcp_servers"])
    }

    @Test
    fun `a tool stop returns the calls and a turn that replays unchanged`() = runTest {
        server.enqueue(toolUseStream())
        server.enqueue(textStream("It is on."))

        val deltas = gateway.stream(request).toList()

        assertEquals(ChatDelta.Text("Turning it on."), deltas.first())
        val end = deltas.last() as ChatDelta.Completed
        assertEquals(StopReason.TOOL_USE, end.stopReason)
        assertEquals(listOf(ToolCall("toolu_1", "home__light_on", """{"room":"kitchen"}""")), end.toolCalls)
        assertEquals(3, end.turn.size)
        server.takeRequest()

        // Send the turn and a result back, as AskClaude does.
        val next =
            request.copy(
                messages =
                request.messages +
                    Message(Role.ASSISTANT, end.turn) +
                    Message(Role.USER, listOf(ContentPart.ToolOutput("toolu_1", ToolResult("done", isError = true)))),
            )
        gateway.stream(next).toList()

        val messages = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["messages"]!!.jsonArray
        val assistant = messages[1].jsonObject["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("thinking", "text", "tool_use"), assistant.map { it["type"]!!.jsonPrimitive.content })
        assertEquals("sig-1", assistant[0]["signature"]!!.jsonPrimitive.content)
        assertEquals("toolu_1", assistant[2]["id"]!!.jsonPrimitive.content)
        assertEquals("kitchen", assistant[2]["input"]!!.jsonObject["room"]!!.jsonPrimitive.content)
        val result = messages[2].jsonObject["content"]!!.jsonArray.single().jsonObject
        assertEquals("tool_result", result["type"]!!.jsonPrimitive.content)
        assertEquals("toolu_1", result["tool_use_id"]!!.jsonPrimitive.content)
        assertEquals(true, result["is_error"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `connector servers go out as mcp servers with an allowlisted toolset`() = runTest {
        server.enqueue(textStream("ok"))
        val remote =
            RemoteToolServer(
                name = "work",
                url = "https://work.example/mcp",
                token = "secret-token",
                defaultEnabled = false,
                toolEnabled = mapOf("search" to true, "send" to false),
            )

        gateway.stream(request.copy(tools = emptyList(), remoteToolServers = listOf(remote))).toList()

        val recorded = server.takeRequest()
        assertTrue(recorded.getHeader("anthropic-beta")!!.contains("mcp-client-2025-11-20"))
        val body = Json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        val mcp = body["mcp_servers"]!!.jsonArray.single().jsonObject
        assertEquals("url", mcp["type"]!!.jsonPrimitive.content)
        assertEquals("work", mcp["name"]!!.jsonPrimitive.content)
        assertEquals("secret-token", mcp["authorization_token"]!!.jsonPrimitive.content)
        val toolset = body["tools"]!!.jsonArray.single().jsonObject
        assertEquals("mcp_toolset", toolset["type"]!!.jsonPrimitive.content)
        assertEquals("work", toolset["mcp_server_name"]!!.jsonPrimitive.content)
        assertEquals(false, toolset["default_config"]!!.jsonObject["enabled"]!!.jsonPrimitive.content.toBoolean())
        val configs = toolset["configs"] as JsonObject
        assertEquals(true, configs["search"]!!.jsonObject["enabled"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(false, configs["send"]!!.jsonObject["enabled"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `connector servers with nothing enabled are not sent`() = runTest {
        server.enqueue(textStream("ok"))
        val idle =
            RemoteToolServer("work", "https://work.example/mcp", null, defaultEnabled = false, toolEnabled = emptyMap())

        gateway.stream(request.copy(tools = emptyList(), remoteToolServers = listOf(idle))).toList()

        val recorded = server.takeRequest()
        assertEquals(null, recorded.getHeader("anthropic-beta")?.takeIf { it.contains("mcp") })
        assertEquals(null, Json.parseToJsonElement(recorded.body.readUtf8()).jsonObject["mcp_servers"])
    }

    private fun toolUseStream(): MockResponse = stream(
        event(
            "content_block_start",
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}""",
        ),
        event(
            "content_block_delta",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig-1"}}""",
        ),
        event("content_block_stop", """{"type":"content_block_stop","index":0}"""),
        event(
            "content_block_start",
            """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
        ),
        event(
            "content_block_delta",
            """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Turning it on."}}""",
        ),
        event("content_block_stop", """{"type":"content_block_stop","index":1}"""),
        event(
            "content_block_start",
            """{"type":"content_block_start","index":2,"content_block":""" +
                """{"type":"tool_use","id":"toolu_1","name":"home__light_on","input":{}}}""",
        ),
        event(
            "content_block_delta",
            """{"type":"content_block_delta","index":2,"delta":""" +
                """{"type":"input_json_delta","partial_json":"{\"room\": \"kit"}}""",
        ),
        event(
            "content_block_delta",
            """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"chen\"}"}}""",
        ),
        event("content_block_stop", """{"type":"content_block_stop","index":2}"""),
        stopReason = "tool_use",
    )

    private fun textStream(text: String): MockResponse = stream(
        event(
            "content_block_start",
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
        ),
        event(
            "content_block_delta",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$text"}}""",
        ),
        event("content_block_stop", """{"type":"content_block_stop","index":0}"""),
        stopReason = "end_turn",
    )

    private fun stream(vararg blocks: String, stopReason: String): MockResponse {
        val events =
            listOf(
                event(
                    "message_start",
                    """{"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant",""" +
                        """"model":"test-model","content":[],"stop_reason":null,"stop_sequence":null,""" +
                        """"usage":{"input_tokens":12,"output_tokens":1}}}""",
                ),
            ) + blocks +
                event(
                    "message_delta",
                    """{"type":"message_delta","delta":{"stop_reason":"$stopReason","stop_sequence":null,""" +
                        """"stop_details":null},"usage":{"output_tokens":7}}""",
                ) +
                event("message_stop", """{"type":"message_stop"}""")
        return MockResponse().setHeader("content-type", "text/event-stream").setBody(events.joinToString(""))
    }

    private fun event(name: String, data: String) = "event: $name\ndata: $data\n\n"
}
