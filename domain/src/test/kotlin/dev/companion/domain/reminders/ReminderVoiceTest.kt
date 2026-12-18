package dev.companion.domain.reminders

import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeReminderInterpreter
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSpeechToText
import dev.companion.domain.fake.InMemoryLocationReminderStore
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.InterpretFailure
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.Place
import dev.companion.domain.model.ReminderCommand
import dev.companion.domain.model.ReminderOutcome
import dev.companion.domain.model.ReminderPhase
import dev.companion.domain.model.ReminderSettings
import dev.companion.domain.model.ReminderTrigger
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.port.InterpretResult
import dev.companion.domain.speech.Dictation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ReminderVoiceTest {
    private val stt =
        FakeSpeechToText(
            whileListening = emptyList(),
            afterStop = listOf(SpeechResult.Final("when I get to the office remind me to call Sam")),
        )
    private val store =
        InMemoryLocationReminderStore(
            ReminderBook(
                places =
                listOf(
                    Place("o", "Office", GeoPoint(1.0, 1.0), 150),
                    Place("h", "Here", GeoPoint(2.0, 2.0), 150, transient = true),
                ),
                reminders = listOf(LocationReminder("r", "h", "x", ReminderTrigger.LEAVE, 0L)),
            ),
        )
    private val interpreter =
        FakeReminderInterpreter(
            InterpretResult.Understood(ReminderCommand.Remind("office", "call Sam", ReminderTrigger.ARRIVE)),
        )
    private val settings = FakeSettingsRepository(testSettings().copy(reminders = ReminderSettings(modeId = "deep")))

    private fun TestScope.voice() = ReminderVoice(
        dictation = Dictation(stt),
        interpreter = interpreter,
        handle = HandleReminderCommand(store, FakeLocationSource()),
        store = store,
        settings = settings,
        scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
    )

    @Test
    fun `a spoken request becomes a reminder, sending only saved names`() = runTest {
        val voice = voice()
        voice.pttDown()
        runCurrent()
        assertEquals(ReminderPhase.LISTENING, voice.state.value.phase)
        voice.pttUp()
        advanceUntilIdle()
        val state = voice.state.value
        assertEquals(ReminderPhase.DONE, state.phase)
        assertIs<ReminderOutcome.ReminderSet>(state.outcome)
        val call = interpreter.calls.single()
        assertEquals(listOf("Office"), call.placeNames)
        assertEquals("deep", call.mode.id)
    }

    @Test
    fun `nothing heard and unreadable answers are reported`() = runTest {
        stt.afterStop = emptyList()
        val voice = voice()
        voice.pttDown()
        runCurrent()
        voice.pttUp()
        advanceUntilIdle()
        assertEquals(ReminderOutcome.NothingHeard, voice.state.value.outcome)

        stt.afterStop = listOf(SpeechResult.Final("hmm"))
        interpreter.result = InterpretResult.Failed(InterpretFailure.Unreadable)
        voice.reset()
        voice.pttDown()
        runCurrent()
        voice.pttUp()
        advanceUntilIdle()
        assertEquals(ReminderOutcome.NotRead(InterpretFailure.Unreadable), voice.state.value.outcome)
    }

    @Test
    fun `cancel while held drops the request`() = runTest {
        val voice = voice()
        voice.pttDown()
        runCurrent()
        voice.cancel()
        advanceUntilIdle()
        assertEquals(ReminderPhase.IDLE, voice.state.value.phase)
        assertEquals(0, interpreter.calls.size)
    }
}
