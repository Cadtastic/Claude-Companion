package dev.companion.domain.fake

import dev.companion.domain.model.AccelerationSample
import dev.companion.domain.port.Accelerometer
import dev.companion.domain.port.BatterySaver
import dev.companion.domain.port.NotificationSilencer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart

/**
 * Accelerometer driven by tests. [listeners] counts active registrations, so a
 * test can check that nothing is registered while gestures are off.
 */
class FakeAccelerometer(override val available: Boolean = true) : Accelerometer {
    private val flow = MutableSharedFlow<AccelerationSample>(extraBufferCapacity = 256)
    val listeners = MutableStateFlow(0)
    var lastSamplingPeriodMs: Long? = null
        private set

    override fun samples(samplingPeriodMs: Long, maxReportLatencyMs: Long): Flow<AccelerationSample> = flow
        .onStart {
            lastSamplingPeriodMs = samplingPeriodMs
            listeners.value++
        }.onCompletion { listeners.value-- }

    fun emit(sample: AccelerationSample) {
        check(flow.tryEmit(sample)) { "sample buffer full" }
    }
}

/** Records Do Not Disturb changes. [access] decides whether [silence] succeeds. */
class FakeNotificationSilencer(var access: Boolean = true) : NotificationSilencer {
    var silenced: Boolean = false
        private set
    var silenceCalls: Int = 0
        private set
    var restoreCalls: Int = 0
        private set
    var accessRequests: Int = 0
        private set

    override fun hasAccess(): Boolean = access

    override fun requestAccess() {
        accessRequests++
    }

    override suspend fun silence(): Boolean {
        silenceCalls++
        if (access) silenced = true
        return access
    }

    override suspend fun restore() {
        restoreCalls++
        silenced = false
    }
}

class FakeBatterySaver(initial: Boolean = false) : BatterySaver {
    override val active: MutableStateFlow<Boolean> = MutableStateFlow(initial)
}
