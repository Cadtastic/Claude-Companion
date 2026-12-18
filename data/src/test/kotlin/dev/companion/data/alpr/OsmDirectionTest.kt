package dev.companion.data.alpr

import kotlin.test.Test
import kotlin.test.assertEquals

class OsmDirectionTest {
    @Test
    fun `degrees, compass points, ranges and lists`() {
        assertEquals(listOf(270.0), OsmDirection.parse("270"))
        assertEquals(listOf(45.0), OsmDirection.parse("ne"))
        assertEquals(listOf(247.5), OsmDirection.parse("WSW"))
        assertEquals(listOf(90.0), OsmDirection.parse("45-135"))
        // A range across north goes clockwise.
        assertEquals(listOf(0.0), OsmDirection.parse("315-45"))
        assertEquals(listOf(0.0, 180.0), OsmDirection.parse("0;180"))
        assertEquals(listOf(350.0), OsmDirection.parse("-10"))
        assertEquals(listOf(0.0), OsmDirection.parse("360"))
    }

    @Test
    fun `junk is skipped`() {
        assertEquals(emptyList(), OsmDirection.parse(null))
        assertEquals(emptyList(), OsmDirection.parse(" "))
        assertEquals(emptyList(), OsmDirection.parse("forward"))
        assertEquals(listOf(90.0), OsmDirection.parse("up;90;NaN"))
        assertEquals(8, OsmDirection.parse((0 until 20).joinToString(";") { (it * 10).toString() }).size)
    }
}
