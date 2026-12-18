package dev.companion.data.tools

import dev.companion.domain.model.ToolPermission
import dev.companion.domain.model.ToolRoute
import dev.companion.domain.model.ToolServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class McpHeadersAndCodecTest {
    private fun schema(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `finds annotated primitive properties through nested properties`() {
        val params =
            McpHeaders.params(
                schema(
                    """{"type":"object","properties":{"region":{"type":"string","x-mcp-header":"Region"},
                       "opts":{"type":"object","properties":{"dry":{"type":"boolean","x-mcp-header":"Dry"}}}}}""",
                ),
            )

        assertEquals(
            listOf(McpHeaders.Param("Region", listOf("region")), McpHeaders.Param("Dry", listOf("opts", "dry"))),
            params,
        )
        val args = schema("""{"region":"us-west1","opts":{"dry":true}}""")
        assertEquals(
            mapOf("Mcp-Param-Region" to "us-west1", "Mcp-Param-Dry" to "true"),
            McpHeaders.values(params!!, args),
        )
        assertEquals(emptyMap(), McpHeaders.values(params, schema("""{"region":null}""")))
    }

    @Test
    fun `rejects annotations the spec forbids`() {
        val bad =
            listOf(
                """{"properties":{"n":{"type":"number","x-mcp-header":"N"}}}""",
                """{"properties":{"a":{"type":"string","x-mcp-header":"A"},"b":{"type":"string","x-mcp-header":"a"}}}""",
                """{"properties":{"a":{"type":"string","x-mcp-header":"bad header"}}}""",
                """{"properties":{"list":{"type":"array","items":{"type":"string","x-mcp-header":"Item"}}}}""",
                """{"oneOf":[{"properties":{"a":{"type":"string","x-mcp-header":"A"}}}]}""",
            )
        bad.forEach { assertNull(McpHeaders.params(schema(it)), it) }
    }

    @Test
    fun `encodes unsafe header values in the base64 sentinel form`() {
        assertEquals("us-west1", McpHeaders.encode("us-west1"))
        assertEquals("=?base64?SGVsbG8sIOS4lueVjA==?=", McpHeaders.encode("Hello, 世界"))
        assertEquals("=?base64?IHBhZGRlZCA=?=", McpHeaders.encode(" padded "))
        assertEquals("=?base64?bGluZTEKbGluZTI=?=", McpHeaders.encode("line1\nline2"))
        assertEquals("=?base64?PT9iYXNlNjQ/bGl0ZXJhbD89?=", McpHeaders.encode("=?base64?literal?="))
    }

    @Test
    fun `servers survive a round trip and broken entries are dropped`() {
        val servers =
            listOf(
                ToolServer(
                    id = "home",
                    url = "https://home.example/api/mcp",
                    token = "t",
                    permissions = mapOf("light_on" to ToolPermission.ASK, "state" to ToolPermission.AUTO),
                ),
                ToolServer("work", "https://work.example/mcp", route = ToolRoute.CONNECTOR, enabled = false),
            )

        assertEquals(servers, ToolServersCodec.decode(ToolServersCodec.encode(servers)))
        val damaged =
            """{"servers":[{"id":"BAD ID","url":"https://x.example"},{"id":"ok","url":"http://insecure.example"},
               {"id":"fine","url":"https://fine.example","permissions":{"a":"NOPE","b":"OFF"}}]}"""
        val decoded = ToolServersCodec.decode(damaged)
        assertEquals(listOf("fine"), decoded.map { it.id })
        assertEquals(mapOf("b" to ToolPermission.OFF), decoded.single().permissions)
        assertEquals(emptyList(), ToolServersCodec.decode("not json"))
    }
}
