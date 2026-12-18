package dev.companion.domain.fake

import dev.companion.domain.model.CameraException
import dev.companion.domain.model.CameraPosition
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Posture
import dev.companion.domain.port.CameraMotor
import dev.companion.domain.port.CameraPort
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.MotionSensor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow

/** Hardware input driven by tests: call [emit] to simulate a press. */
class FakeHardwareInput : HardwareInput {
    private val flow = MutableSharedFlow<HardwareEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<HardwareEvent> = flow

    fun emit(event: HardwareEvent) {
        check(flow.tryEmit(event)) { "event buffer full" }
    }
}

class FakeMotionSensor(initial: Posture = Posture.STILL) : MotionSensor {
    override val posture: MutableStateFlow<Posture> = MutableStateFlow(initial)
}

/**
 * Returns a fixed image, or throws [failure] when set, and counts calls.
 * Set [gate] to hold captures until the test completes it.
 */
class FakeCameraPort(private val image: ImageBytes = ImageBytes(byteArrayOf(1, 2, 3), "image/jpeg")) : CameraPort {
    var captures: Int = 0
        private set
    var prepares: Int = 0
        private set
    var releases: Int = 0
        private set
    var failure: CameraException? = null
    var prepareFailure: CameraException? = null
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun capture(): ImageBytes {
        captures++
        gate?.await()
        failure?.let { throw it }
        return image
    }

    override suspend fun prepare() {
        prepares++
        prepareFailure?.let { throw it }
    }

    override fun release() {
        releases++
    }
}

/** Records every move; [available] decides what [move] reports. */
class FakeCameraMotor(var available: Boolean = true) : CameraMotor {
    val moves = mutableListOf<CameraPosition>()

    override suspend fun move(position: CameraPosition): Boolean {
        moves += position
        return available
    }
}
