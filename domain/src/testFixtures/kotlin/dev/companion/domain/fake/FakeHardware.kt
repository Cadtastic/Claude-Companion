package dev.companion.domain.fake

import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Posture
import dev.companion.domain.port.CameraPort
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.MotionSensor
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

/** Returns a fixed image and counts captures. */
class FakeCameraPort(private val image: ImageBytes = ImageBytes(byteArrayOf(1, 2, 3), "image/jpeg")) : CameraPort {
    var captures: Int = 0
        private set

    override suspend fun capture(): ImageBytes {
        captures++
        return image
    }
}
