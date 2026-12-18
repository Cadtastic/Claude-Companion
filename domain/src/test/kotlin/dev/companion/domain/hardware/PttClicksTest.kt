package dev.companion.domain.hardware

import app.cash.turbine.test
import dev.companion.domain.model.HardwareEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class PttClicksTest {
    private val window = 350L

    @Test
    fun `single press is reported after the double-press window`() = runTest {
        val events = MutableSharedFlow<HardwareEvent>()
        events.toPttClicks { window }.test {
            runCurrent()
            events.emit(HardwareEvent.PttDown)
            events.emit(HardwareEvent.PttUp)
            advanceTimeBy(window - 1)
            expectNoEvents()
            advanceTimeBy(2)
            assertEquals(PttClick.SINGLE, awaitItem())
        }
    }

    @Test
    fun `double press yields only a double`() = runTest {
        val events = MutableSharedFlow<HardwareEvent>()
        events.toPttClicks { window }.test {
            runCurrent()
            events.emit(HardwareEvent.PttDown)
            events.emit(HardwareEvent.PttUp)
            advanceTimeBy(100)
            events.emit(HardwareEvent.PttDown)
            events.emit(HardwareEvent.DoublePtt)
            assertEquals(PttClick.DOUBLE, awaitItem())
            events.emit(HardwareEvent.PttUp)
            advanceTimeBy(window * 2)
            expectNoEvents()
        }
    }

    @Test
    fun `long press yields only a long`() = runTest {
        val events = MutableSharedFlow<HardwareEvent>()
        events.toPttClicks { window }.test {
            runCurrent()
            events.emit(HardwareEvent.PttDown)
            events.emit(HardwareEvent.PttLongPress)
            assertEquals(PttClick.LONG, awaitItem())
            events.emit(HardwareEvent.PttUp)
            advanceTimeBy(window * 2)
            expectNoEvents()
        }
    }

    @Test
    fun `double and hold stays a double`() = runTest {
        val events = MutableSharedFlow<HardwareEvent>()
        events.toPttClicks { window }.test {
            runCurrent()
            events.emit(HardwareEvent.PttDown)
            events.emit(HardwareEvent.PttUp)
            events.emit(HardwareEvent.PttDown)
            events.emit(HardwareEvent.DoublePtt)
            assertEquals(PttClick.DOUBLE, awaitItem())
            events.emit(HardwareEvent.PttLongPress)
            events.emit(HardwareEvent.PttUp)
            advanceTimeBy(window * 2)
            expectNoEvents()
        }
    }

    @Test
    fun `wheel events are ignored`() = runTest {
        val events = MutableSharedFlow<HardwareEvent>()
        events.toPttClicks { window }.test {
            runCurrent()
            events.emit(HardwareEvent.WheelUp)
            events.emit(HardwareEvent.WheelPress)
            advanceTimeBy(window * 2)
            expectNoEvents()
        }
    }
}
