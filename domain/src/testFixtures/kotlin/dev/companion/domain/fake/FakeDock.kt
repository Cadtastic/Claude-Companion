package dev.companion.domain.fake

import dev.companion.domain.model.CalendarAccount
import dev.companion.domain.model.CalendarResult
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.port.CalendarAccountStore
import dev.companion.domain.port.CalendarSource
import dev.companion.domain.port.PowerMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant

class FakePowerMonitor(initial: PowerStatus = PowerStatus(charging = true, batteryPercent = 80)) : PowerMonitor {
    override val status: MutableStateFlow<PowerStatus> = MutableStateFlow(initial)
}

/** Returns [result] and records each requested window. */
class FakeCalendarSource(var result: CalendarResult = CalendarResult.Events(emptyList())) : CalendarSource {
    val requests: MutableList<Pair<Instant, Instant>> = mutableListOf()

    override suspend fun upcoming(from: Instant, until: Instant): CalendarResult {
        requests += from to until
        return result
    }
}

class FakeCalendarAccountStore(var account: CalendarAccount? = null) : CalendarAccountStore {
    override suspend fun get(): CalendarAccount? = account

    override suspend fun set(account: CalendarAccount) {
        this.account = account
    }

    override suspend fun clear() {
        account = null
    }
}
