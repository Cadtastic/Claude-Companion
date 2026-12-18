package dev.companion.domain.panic

import dev.companion.domain.model.ActiveAlert
import dev.companion.domain.model.ContactDelivery
import dev.companion.domain.model.DeliveryOutcome
import dev.companion.domain.model.EndResult
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.PanicEvent
import dev.companion.domain.model.PanicMessage
import dev.companion.domain.model.PanicSettings
import dev.companion.domain.model.PanicSetup
import dev.companion.domain.model.PanicState
import dev.companion.domain.model.PinHash
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.PanicFeedback
import dev.companion.domain.port.PanicSender
import dev.companion.domain.port.PanicStore
import dev.companion.domain.port.PinHasher
import dev.companion.domain.port.PowerMonitor
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/** What a press of the trigger did. */
public enum class TriggerResult {
    /** The countdown started. */
    STARTED,

    /** No contacts are set up, so nothing can be sent. The screen should say so. */
    NOT_SET_UP,

    /** A countdown or an alert is already running. */
    ALREADY_RUNNING,

    /** The hardware trigger is switched off in `config/panic.json`. */
    DISABLED,
}

/**
 * The panic and duress button (F17, ADR-0023).
 *
 * The trigger starts a countdown that is easy to cancel, so a mistaken
 * trigger sends nothing. Then the first alert goes to every contact at once
 * (with a location if one comes within a few seconds), followed by location
 * updates until the user ends the alert or [PanicSettings.maxDurationMinutes]
 * passes. The R1 is data-only: nothing here calls or texts anyone, and every
 * message says that no emergency service was contacted.
 *
 * Ending needs the safe PIN when one is set. The duress PIN looks exactly the
 * same on the device but tells contacts the user is being forced, keeps
 * sending updates in secret and can erase the launcher's data.
 *
 * The alert in progress is persisted, so a restarted launcher picks it up
 * again through [resume].
 */
public class PanicButton(
    private val store: PanicStore,
    private val sender: PanicSender,
    private val hasher: PinHasher,
    private val location: LocationSource,
    private val power: PowerMonitor,
    settings: SettingsRepository,
    private val feedback: PanicFeedback,
    private val wipe: DuressWipe,
    private val scope: CoroutineScope,
    /** Wall-clock milliseconds; alerts carry real times. */
    private val now: () -> Long,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val hashContext: CoroutineContext = Dispatchers.Default,
    private val onError: (Exception) -> Unit = {},
) {
    private val lock = Mutex()
    private val panicSettings: StateFlow<PanicSettings> =
        settings.settings.map { it.panic }.stateIn(scope, SharingStarted.Eagerly, PanicSettings())
    private val latestSetup = MutableStateFlow(PanicSetup())
    private val _state = MutableStateFlow<PanicState>(PanicState.NotSetUp)

    private var countdown: Job? = null
    private var session: Session? = null
    private var wrongPins = 0
    private var lockedUntilMillis = 0L

    /** What the panic screen shows. A duress alert shows as [PanicState.Idle] while it keeps sending. */
    public val state: StateFlow<PanicState> = _state.asStateFlow()

    private val _running = MutableStateFlow(false)

    /**
     * True while a countdown or an alert runs, including a duress alert the
     * screen hides. The app keeps a foreground service up while this is true.
     */
    public val running: StateFlow<Boolean> = _running.asStateFlow()

    /** The panic settings in force now. */
    public val currentSettings: PanicSettings get() = panicSettings.value

    /** The setup as last loaded, for the setup screen. */
    public val setup: StateFlow<PanicSetup> = latestSetup.asStateFlow()

    init {
        scope.launch {
            store.setup
                .catch { e -> if (e is Exception) onError(e) else throw e }
                .collect { setup ->
                    lock.withLock {
                        latestSetup.value = setup
                        publish()
                    }
                }
        }
    }

    /**
     * Fires [trigger] on the configured number of rapid PTT presses, and
     * cancels a countdown on a wheel press, whatever screen is showing.
     * Runs until cancelled.
     */
    public suspend fun watch(events: Flow<HardwareEvent>, monotonicNow: () -> Long, onResult: (TriggerResult) -> Unit) {
        coroutineScope {
            launch {
                events.collect { event ->
                    if (event == HardwareEvent.WheelPress && _state.value is PanicState.CountingDown) cancelCountdown()
                }
            }
            events
                .panicPresses(
                    presses = { panicSettings.value.triggerPresses },
                    windowMs = { panicSettings.value.triggerWindowMs },
                    now = monotonicNow,
                ).collect {
                    val result = if (panicSettings.value.enabled) trigger() else TriggerResult.DISABLED
                    onResult(result)
                }
        }
    }

    /** Starts the countdown, from the hardware trigger or the on-screen button. */
    public suspend fun trigger(): TriggerResult = lock.withLock {
        if (!currentSetup().isReady) return@withLock TriggerResult.NOT_SET_UP
        if (countdown?.isActive == true || session != null) return@withLock TriggerResult.ALREADY_RUNNING
        val settings = panicSettings.value
        _state.value = PanicState.CountingDown(settings.countdownSeconds, settings.discreet)
        countdown = scope.launch { runCountdown(settings) }
        publish()
        TriggerResult.STARTED
    }

    /** Cancels a countdown before anything is sent. Returns false when there was none. */
    public suspend fun cancelCountdown(): Boolean = lock.withLock {
        val job = countdown?.takeIf { it.isActive } ?: return@withLock false
        job.cancel()
        countdown = null
        publish()
        if (!panicSettings.value.discreet) feedback.stopped()
        true
    }

    /**
     * Ends the alert in progress. With a safe PIN set, [pin] must match it or
     * the duress PIN; both return [EndResult.ENDED], so someone watching
     * cannot tell them apart. Too many wrong PINs lock the check for a while.
     */
    public suspend fun end(pin: String?): EndResult {
        val current = lock.withLock { session } ?: return EndResult.NOTHING_TO_END
        val setup = current.setup
        if (now() < lock.withLock { lockedUntilMillis }) return EndResult.WRONG_PIN
        val event =
            when {
                setup.safePin == null -> PanicEvent.SAFE
                pin == null -> null
                matchesPin(pin, setup.safePin) -> PanicEvent.SAFE
                setup.duressPin != null && matchesPin(pin, setup.duressPin) -> PanicEvent.DURESS
                else -> null
            }
        var runWipe = false
        val result =
            lock.withLock {
                if (event == null) {
                    wrongPins++
                    if (wrongPins >= MAX_WRONG_PINS) {
                        wrongPins = 0
                        lockedUntilMillis = now() + LOCKOUT_MS
                    }
                    return@withLock EndResult.WRONG_PIN
                }
                wrongPins = 0
                // Ended some other way while the PIN was being checked.
                if (session !== current) return@withLock EndResult.ENDED
                if (event == PanicEvent.SAFE) {
                    finish(current, PanicEvent.SAFE)
                } else if (!current.alert.duress) {
                    current.alert = current.alert.copy(duress = true)
                    persist(current.alert)
                    current.delivery.offer(nextMessage(current, PanicEvent.DURESS, current.lastFix))
                    runWipe = setup.wipeOnDuress
                    publish()
                }
                EndResult.ENDED
            }
        if (result == EndResult.ENDED && !current.settings.discreet) feedback.stopped()
        if (runWipe) scope.launch { wipe() }
        return result
    }

    /** Picks up an alert that was running when the launcher stopped. Call once at startup. */
    public suspend fun resume() {
        lock.withLock {
            if (session != null) return
            val alert =
                try {
                    store.activeAlert()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e)
                    null
                } ?: return
            val settings = panicSettings.value
            val setup = currentSetup()
            if (!setup.isReady || now() >= alert.startedAtMillis + settings.maxDurationMs) {
                persist(null)
                return
            }
            open(alert, setup, settings, if (alert.alertDelivered) PanicEvent.UPDATE else PanicEvent.ALERT)
        }
    }

    /** Sends one test message to every contact, without retries, and reports each result. */
    public suspend fun sendTest(): List<ContactDelivery> {
        val setup = currentSetup()
        val settings = panicSettings.value
        val fix = location.currentFix(settings.fixTimeoutMs)
        val message =
            PanicMessages.build(
                alertId = "test-${newId()}",
                event = PanicEvent.TEST,
                sequence = 1,
                sentAtMillis = now(),
                userText = setup.message,
                fix = fix,
                batteryPercent = batteryPercent(),
                settings = settings,
            )
        return coroutineScope {
            setup.contacts
                .map { contact ->
                    async {
                        val outcome =
                            try {
                                sender.send(contact, message)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                onError(e)
                                DeliveryOutcome.Retry(e.javaClass.simpleName)
                            }
                        val status =
                            when (outcome) {
                                DeliveryOutcome.Delivered -> ContactDelivery.Status.DELIVERED
                                is DeliveryOutcome.Rejected -> ContactDelivery.Status.REJECTED
                                is DeliveryOutcome.Retry -> ContactDelivery.Status.RETRYING
                            }
                        ContactDelivery(contact.id, contact.label, status)
                    }
                }.awaitAll()
        }
    }

    /** Saves a new setup. Refused (false) while an alert or countdown runs, so contacts never change mid-alert. */
    public suspend fun saveSetup(setup: PanicSetup): Boolean = lock.withLock {
        if (countdown?.isActive == true || session != null) return@withLock false
        store.saveSetup(setup)
        latestSetup.value = setup
        publish()
        true
    }

    /** Hashes a PIN off the main thread for the setup screen. */
    public suspend fun hashPin(pin: String): PinHash = withContext(hashContext) { hasher.hash(pin) }

    private suspend fun runCountdown(settings: PanicSettings) {
        for (left in settings.countdownSeconds downTo 1) {
            lock.withLock { _state.value = PanicState.CountingDown(left, settings.discreet) }
            if (!settings.discreet) feedback.countdownTick()
            delay(TICK_MS)
        }
        lock.withLock {
            countdown = null
            val setup = currentSetup()
            if (!setup.isReady) {
                publish()
                return@withLock
            }
            val alert = ActiveAlert(id = newId(), startedAtMillis = now())
            persist(alert)
            open(alert, setup, settings, PanicEvent.ALERT)
        }
    }

    /** Call with [lock] held. */
    private fun open(alert: ActiveAlert, setup: PanicSetup, settings: PanicSettings, first: PanicEvent) {
        val sessionScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        val holder = arrayOfNulls<Session>(1)
        val delivery =
            PanicDelivery(
                contacts = setup.contacts,
                sender = sender,
                scope = sessionScope,
                retryDelayMs = settings.retryDelayMs,
                maxRetryDelayMs = settings.maxRetryDelayMs,
                onDelivered = { message -> holder[0]?.let { onDelivered(it, message) } },
                onError = onError,
            )
        val created = Session(alert, setup, settings, delivery, sessionScope)
        holder[0] = created
        session = created
        sessionScope.launch { delivery.deliveries.collect { lock.withLock { if (session === created) publish() } } }
        created.loop = sessionScope.launch { runAlert(created, first) }
        publish()
    }

    private suspend fun runAlert(session: Session, first: PanicEvent) {
        val settings = session.settings
        // The first alert must not wait for a satellite fix; a quick network fix is welcome if there is one.
        var fix = fix(minOf(FIRST_FIX_WAIT_MS, settings.fixTimeoutMs))
        lock.withLock { send(session, first, fix) }
        var nextUpdateAt = if (fix == null) now() else now() + settings.updateIntervalMs
        val endAt = session.alert.startedAtMillis + settings.maxDurationMs
        while (true) {
            val wait = minOf(nextUpdateAt, endAt) - now()
            if (wait > 0) delay(wait)
            if (now() >= endAt) {
                lock.withLock { if (this.session === session) finish(session, PanicEvent.EXPIRED) }
                return
            }
            fix = fix(settings.fixTimeoutMs) ?: session.lastFix
            lock.withLock { send(session, PanicEvent.UPDATE, fix) }
            nextUpdateAt = now() + settings.updateIntervalMs
        }
    }

    /** Call with [lock] held. */
    private suspend fun send(session: Session, event: PanicEvent, fix: LocationFix?) {
        if (this.session !== session) return
        if (fix != null) session.lastFix = fix
        session.located = fix != null
        session.delivery.offer(nextMessage(session, event, fix))
        publish()
    }

    /** Call with [lock] held. Advances and persists the sequence. */
    private suspend fun nextMessage(session: Session, event: PanicEvent, fix: LocationFix?): PanicMessage {
        val at = now()
        session.alert = session.alert.copy(sequence = session.alert.sequence + 1, lastUpdateAtMillis = at)
        persist(session.alert)
        return PanicMessages.build(
            alertId = session.alert.id,
            event = event,
            sequence = session.alert.sequence,
            sentAtMillis = at,
            userText = session.setup.message,
            fix = fix.takeIf { event != PanicEvent.SAFE },
            batteryPercent = batteryPercent(),
            settings = session.settings,
        )
    }

    /** Call with [lock] held. Sends the closing message, then lets the lanes drain in the background. */
    private suspend fun finish(session: Session, event: PanicEvent) {
        session.delivery.offer(nextMessage(session, event, session.lastFix))
        this.session = null
        persist(null)
        publish()
        scope.launch {
            session.delivery.drainAndClose(FINAL_DRAIN_MS)
            session.scope.cancel()
        }
        // Last: the loop may be the caller, and nothing above may run in a cancelled coroutine.
        session.loop?.cancel()
    }

    private fun onDelivered(session: Session, message: PanicMessage) {
        if (message.event != PanicEvent.ALERT) return
        scope.launch {
            lock.withLock {
                if (session.alert.alertDelivered) return@withLock
                session.alert = session.alert.copy(alertDelivered = true)
                if (this@PanicButton.session === session) persist(session.alert)
                if (!session.settings.discreet && !session.alert.duress) feedback.sent()
            }
        }
    }

    /** Call with [lock] held. */
    private fun publish() {
        val current = session
        _running.value = current != null || countdown?.isActive == true
        _state.value =
            when {
                countdown?.isActive == true -> _state.value.takeIf { it is PanicState.CountingDown } ?: PanicState.Idle
                current != null && !current.alert.duress ->
                    PanicState.Active(
                        alert = current.alert,
                        deliveries = current.delivery.deliveries.value,
                        discreet = current.settings.discreet,
                        hasSafePin = current.setup.safePin != null,
                        located = current.located,
                    )
                !latestSetup.value.isReady -> PanicState.NotSetUp
                else -> PanicState.Idle
            }
    }

    private suspend fun currentSetup(): PanicSetup = try {
        store.setup.first().also { latestSetup.value = it }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e)
        latestSetup.value
    }

    /** Storage problems never stop an alert: it keeps running in memory. */
    private suspend fun persist(alert: ActiveAlert?) {
        try {
            store.saveActiveAlert(alert)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
        }
    }

    /** Checks a PIN against a stored hash off the main thread, for the setup screen. */
    public suspend fun matchesPin(pin: String, hash: PinHash): Boolean =
        withContext(hashContext) { hasher.matches(pin, hash) }

    private suspend fun fix(timeoutMs: Long): LocationFix? = try {
        location.currentFix(timeoutMs)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e)
        null
    }

    private suspend fun batteryPercent(): Int? = try {
        withTimeoutOrNull(BATTERY_WAIT_MS) { power.status.first().batteryPercent }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e)
        null
    }

    private class Session(
        var alert: ActiveAlert,
        val setup: PanicSetup,
        val settings: PanicSettings,
        val delivery: PanicDelivery,
        val scope: CoroutineScope,
    ) {
        var loop: Job? = null
        var lastFix: LocationFix? = null
        var located: Boolean = false
    }

    public companion object {
        public const val TICK_MS: Long = 1_000
        public const val FIRST_FIX_WAIT_MS: Long = 3_000
        public const val MAX_WRONG_PINS: Int = 5
        public const val LOCKOUT_MS: Long = 30_000

        /** How long a closing message (safe, expired) keeps retrying after the alert ends. */
        public const val FINAL_DRAIN_MS: Long = 15 * 60_000L
        private const val BATTERY_WAIT_MS = 1_000L
    }
}

private val PanicSettings.updateIntervalMs: Long get() = updateIntervalSeconds * 1_000L
private val PanicSettings.maxDurationMs: Long get() = maxDurationMinutes * 60_000L
