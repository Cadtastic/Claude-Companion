package dev.companion.feature.panic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.companion.domain.model.ContactDelivery
import dev.companion.domain.model.ContactKind
import dev.companion.domain.model.EndResult
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.PanicContact
import dev.companion.domain.model.PanicSettings
import dev.companion.domain.model.PanicSetup
import dev.companion.domain.model.PanicState
import dev.companion.domain.panic.PanicButton
import dev.companion.domain.panic.TriggerResult
import dev.companion.domain.port.LocationSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * The panic alert screen and its setup (F17, ADR-0023). Plain constructor
 * injection: the app's composition root builds this, so the feature module
 * has no DI framework dependency.
 *
 * A wheel press cancelling the countdown is handled by [PanicButton.watch], so it works on every screen.
 */
class PanicViewModel(
    private val button: PanicButton,
    private val location: LocationSource,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
    val state: StateFlow<PanicState> = button.state
    val setup: StateFlow<PanicSetup> = button.setup

    /**
     * True while a countdown or an alert the user may see runs. Never true for
     * a duress alert, so nothing on screen differs from after a safe end.
     */
    val visible: StateFlow<Boolean> = button.visible

    val settings: PanicSettings get() = button.currentSettings

    private val mutableMessage = MutableStateFlow<String?>(null)

    /** A short result line for the last action, or null. */
    val message: StateFlow<String?> = mutableMessage.asStateFlow()

    private val mutableTest = MutableStateFlow<List<ContactDelivery>?>(null)

    /** Results of the last test message, per contact. */
    val testResults: StateFlow<List<ContactDelivery>?> = mutableTest.asStateFlow()

    private val mutableBusy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = mutableBusy.asStateFlow()

    private val mutableLocation = MutableStateFlow(location.status())
    val locationStatus: StateFlow<LocationStatus> = mutableLocation.asStateFlow()

    fun refreshLocationStatus() {
        mutableLocation.value = location.status()
    }

    fun dismissMessage() {
        mutableMessage.value = null
    }

    fun cancelCountdown() {
        viewModelScope.launch { button.cancelCountdown() }
    }

    /** Starts the countdown from the setup screen. */
    fun startAlert() {
        viewModelScope.launch {
            mutableMessage.value =
                when (button.trigger()) {
                    TriggerResult.STARTED -> null
                    TriggerResult.NOT_SET_UP -> "Add a contact first."
                    TriggerResult.ALREADY_RUNNING -> "An alert is already running."
                    TriggerResult.DISABLED -> null
                }
        }
    }

    /**
     * "I'm safe". The reply is the same for the safe and the duress PIN, so
     * nobody watching can tell which was entered.
     */
    fun end(pin: String?) {
        viewModelScope.launch {
            mutableBusy.value = true
            try {
                mutableMessage.value =
                    when (button.end(pin?.trim())) {
                        EndResult.ENDED -> "Alert ended."
                        EndResult.WRONG_PIN -> "Wrong PIN."
                        // Same words as ENDED: a hidden duress alert must not be told apart from no alert.
                        EndResult.NOTHING_TO_END -> "Alert ended."
                    }
            } finally {
                mutableBusy.value = false
            }
        }
    }

    fun sendTest() {
        viewModelScope.launch {
            mutableBusy.value = true
            mutableTest.value = null
            try {
                mutableTest.value = button.sendTest()
            } finally {
                mutableBusy.value = false
            }
        }
    }

    /** Adds a contact, or shows why it can't be added. */
    fun addContact(label: String, kind: ContactKind, url: String, token: String) {
        val current = setup.value
        if (current.contacts.size >= settings.maxContacts) {
            mutableMessage.value = "You can add up to ${settings.maxContacts} contacts."
            return
        }
        val error = validateContact(label, url, token)
        if (error != null) {
            mutableMessage.value = error
            return
        }
        val contact = PanicContact(newId(), label.trim(), kind, url.trim(), token.trim().ifEmpty { null })
        save(current.copy(contacts = current.contacts + contact), "Contact added. Send a test to check it.")
    }

    fun removeContact(id: String) {
        val current = setup.value
        save(current.copy(contacts = current.contacts.filterNot { it.id == id }), "Contact removed.")
    }

    fun saveMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.length > PanicSetup.MAX_MESSAGE_CHARS) {
            mutableMessage.value = "Keep the message under ${PanicSetup.MAX_MESSAGE_CHARS} characters."
            return
        }
        save(setup.value.copy(message = trimmed), "Message saved.")
    }

    /** Sets or changes the safe PIN. [confirm] must match. */
    fun setSafePin(pin: String, confirm: String) {
        val error = validatePin(pin, confirm)
        if (error != null) {
            mutableMessage.value = error
            return
        }
        viewModelScope.launch {
            val hash = button.hashPin(pin)
            save(setup.value.copy(safePin = hash), "Safe PIN set.")
        }
    }

    /** Sets the duress PIN; it must differ from the safe PIN. */
    fun setDuressPin(pin: String, confirm: String) {
        val current = setup.value
        val safe = current.safePin
        if (safe == null) {
            mutableMessage.value = "Set a safe PIN first."
            return
        }
        val error = validatePin(pin, confirm)
        if (error != null) {
            mutableMessage.value = error
            return
        }
        viewModelScope.launch {
            if (button.pinMatchesSafe(pin, current)) {
                mutableMessage.value = "The duress PIN must differ from the safe PIN."
                return@launch
            }
            save(setup.value.copy(duressPin = button.hashPin(pin)), "Duress PIN set.")
        }
    }

    /** Removing the safe PIN also removes the duress PIN and wipe, which depend on it. */
    fun clearPins() {
        save(setup.value.copy(safePin = null, duressPin = null, wipeOnDuress = false), "PINs removed.")
    }

    fun clearDuressPin() {
        save(setup.value.copy(duressPin = null, wipeOnDuress = false), "Duress PIN removed.")
    }

    fun setWipeOnDuress(enabled: Boolean) {
        val current = setup.value
        if (enabled && current.duressPin == null) {
            mutableMessage.value = "Set a duress PIN first."
            return
        }
        save(current.copy(wipeOnDuress = enabled), if (enabled) "Wipe on duress on." else "Wipe on duress off.")
    }

    private fun save(next: PanicSetup, done: String) {
        viewModelScope.launch {
            mutableMessage.value =
                if (button.saveSetup(next)) done else "Setup can't change while an alert runs."
        }
    }

    companion object {
        fun validateContact(label: String, url: String, token: String): String? = when {
            label.isBlank() -> "Give the contact a name."
            !PanicContact.isHttpsUrl(url.trim()) -> "The address must start with https://"
            token.isNotBlank() &&
                !PanicContact.isValidToken(
                    token.trim(),
                ) -> "The token must be plain text on one line."
            else -> null
        }

        fun validatePin(pin: String, confirm: String): String? = when {
            !PanicSetup.isValidPin(pin) ->
                "Use ${PanicSetup.MIN_PIN_DIGITS} to ${PanicSetup.MAX_PIN_DIGITS} digits."
            pin != confirm -> "The PINs don't match."
            else -> null
        }
    }
}

private suspend fun PanicButton.pinMatchesSafe(pin: String, setup: PanicSetup): Boolean {
    val safe = setup.safePin ?: return false
    return matchesPin(pin, safe)
}
