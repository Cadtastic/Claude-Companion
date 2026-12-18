package dev.companion.domain.tools

import dev.companion.domain.model.ToolArgument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ToolArgumentsTest {
    @Test
    fun `nested values are listed by path so nothing hides behind a long field`() {
        val long = "x".repeat(1_000)
        val args = ToolArguments.flatten("""{"note":"$long","target":{"entity_id":"lock.front"},"ids":[1,true,null]}""")

        assertEquals(
            listOf("note", "target.entity_id", "ids[0]", "ids[1]", "ids[2]"),
            args.map { it.name },
        )
        assertEquals("lock.front", args[1].value)
        assertEquals(ToolArguments.MAX_VALUE_CHARS, args[0].value.length)
        assertTrue(args[0].value.contains('…'))
    }

    @Test
    fun `input that is not an object is shown whole`() {
        assertEquals(listOf(ToolArgument("input", "not json")), ToolArguments.flatten("not json"))
        assertEquals(listOf(ToolArgument("input", "3")), ToolArguments.flatten("3"))
        assertEquals(emptyList(), ToolArguments.flatten("{}"))
    }

    @Test
    fun `very many values end with a count of the rest`() {
        val body = (1..40).joinToString(",") { "\"k$it\":$it" }
        val args = ToolArguments.flatten("{$body}")

        assertEquals(ToolArguments.MAX_ENTRIES, args.size)
        assertEquals(ToolArgument("…", "9 more values"), args.last())
    }

    @Test
    fun `the spoken summary names the first values`() {
        val args = listOf(ToolArgument("target.entity_id", "lock.front"), ToolArgument("code", "1234"))
        assertEquals("entity id lock.front, code 1234", ToolArguments.spoken(args))
    }
}
