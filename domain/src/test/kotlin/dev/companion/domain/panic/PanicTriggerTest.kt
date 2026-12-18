package dev.companion.domain.panic

import dev.companion.domain.model.HardwareEvent
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PanicTriggerTest {
    /** Plays [steps]: a number is a PTT down at that time (ms), anything else is emitted as is. */
    private suspend fun fires(vararg steps: Any, presses: Int = 5, windowMs: Long = 3_000): Int {
        var clock = 0L
        val events =
            flow {
                for (step in steps) {
                    if (step is Long) {
                        clock = step
                        emit(HardwareEvent.PttDown)
                        emit(HardwareEvent.PttUp)
                    } else {
                        emit(step as HardwareEvent)
                    }
                }
            }
        return events.panicPresses({ presses }, { windowMs }, { clock }).toList().size
    }

    @Test
    fun `five quick presses fire once`() = runTest {
        assertEquals(1, fires(0L, 300L, 600L, 900L, 1_200L))
    }

    @Test
    fun `four presses do not fire`() = runTest {
        assertEquals(0, fires(0L, 300L, 600L, 900L))
    }

    @Test
    fun `presses spread past the window do not fire`() = runTest {
        assertEquals(0, fires(0L, 1_000L, 2_000L, 3_000L, 4_000L))
    }

    @Test
    fun `old presses fall out of the window`() = runTest {
        assertEquals(1, fires(0L, 5_000L, 5_300L, 5_600L, 5_900L, 6_200L))
    }

    @Test
    fun `the count restarts after firing`() = runTest {
        assertEquals(1, fires(0L, 100L, 200L, 300L, 400L, 500L, 600L))
        assertEquals(2, fires(0L, 100L, 200L, 300L, 400L, 500L, 600L, 700L, 800L, 900L))
    }

    @Test
    fun `touching the wheel resets the count`() = runTest {
        assertEquals(0, fires(0L, 100L, 200L, HardwareEvent.WheelPress, 300L, 400L))
    }
}
