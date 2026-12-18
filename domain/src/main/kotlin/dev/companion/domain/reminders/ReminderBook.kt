package dev.companion.domain.reminders

import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.Place
import dev.companion.domain.model.Presence

/**
 * Every saved place, its reminders and where the device last was relative to
 * each place (F11, ADR-0017). Immutable: each change returns a new book, and
 * the store persists it whole.
 *
 * Invariants: ids are unique, names are unique ignoring case, every reminder
 * points at a saved place, a transient place always has a reminder, and
 * presence is only kept for places that have reminders, so a place that
 * stops being watched starts again from [Presence.UNKNOWN].
 */
public data class ReminderBook(
    val places: List<Place> = emptyList(),
    val reminders: List<LocationReminder> = emptyList(),
    val presence: Map<String, Presence> = emptyMap(),
) {
    init {
        require(places.map { it.id }.toSet().size == places.size) { "place ids must be unique" }
        require(places.map { nameKey(it.name) }.toSet().size == places.size) { "place names must be unique" }
        require(reminders.map { it.id }.toSet().size == reminders.size) { "reminder ids must be unique" }
        val placeIds = places.map { it.id }.toSet()
        require(reminders.all { it.placeId in placeIds }) { "every reminder needs a saved place" }
    }

    /** True when at least one reminder is waiting, so the watcher must run. */
    public val isWatching: Boolean get() = reminders.isNotEmpty()

    /** Places with at least one reminder, which are the only ones the watcher checks. */
    public val watchedPlaces: List<Place>
        get() {
            val ids = reminders.map { it.placeId }.toSet()
            return places.filter { it.id in ids }
        }

    public fun presenceOf(placeId: String): Presence = presence[placeId] ?: Presence.UNKNOWN

    /** The saved place called [name], ignoring case, spacing and a leading "the" or "my". */
    public fun findPlace(name: String): Place? {
        val key = nameKey(name)
        return places.firstOrNull { nameKey(it.name) == key }
    }

    public fun remindersAt(placeId: String): List<LocationReminder> = reminders.filter { it.placeId == placeId }

    /** Adds [place], or replaces the saved place with the same name (keeping its reminders). */
    public fun savePlace(place: Place): ReminderBook {
        val existing = findPlace(place.name)
        val saved = if (existing == null) place else place.copy(id = existing.id)
        // A moved place starts again from UNKNOWN, so its old presence can't fire a reminder.
        return copy(
            places = places.filterNot {
                it.id == saved.id
            } + saved,
            presence = presence - saved.id,
        ).normalized(pruneTransient = false)
    }

    public fun addReminder(reminder: LocationReminder): ReminderBook =
        copy(reminders = reminders + reminder).normalized(pruneTransient = false)

    /** Removes [placeId] and its reminders. */
    public fun removePlace(placeId: String): ReminderBook = copy(
        places = places.filterNot { it.id == placeId },
        reminders = reminders.filterNot { it.placeId == placeId },
    ).normalized()

    public fun removeReminders(ids: Set<String>): ReminderBook =
        copy(reminders = reminders.filterNot { it.id in ids }).normalized()

    /** Records presence; ids of places without reminders are ignored, and UNKNOWN clears an entry. */
    public fun withPresence(updates: Map<String, Presence>): ReminderBook {
        val next = presence.toMutableMap()
        updates.forEach { (id, value) -> if (value == Presence.UNKNOWN) next.remove(id) else next[id] = value }
        return copy(presence = next).normalized(pruneTransient = false)
    }

    /**
     * Drops presence for places nobody watches and, after a removal
     * ([pruneTransient]), transient places left without reminders. A new
     * transient place is saved just before its reminder, so adding never prunes.
     */
    private fun normalized(pruneTransient: Boolean = true): ReminderBook {
        val referenced = reminders.map { it.placeId }.toSet()
        val keptPlaces = places.filter { !pruneTransient || !it.transient || it.id in referenced }
        // Presence of a place nobody watches would go stale and could fire a new reminder wrongly.
        val keptPresence = presence.filterKeys { it in referenced }
        return if (keptPlaces.size == places.size && keptPresence.size == presence.size) {
            this
        } else {
            ReminderBook(keptPlaces, reminders, keptPresence)
        }
    }

    public companion object {
        private val LEADING_ARTICLE = Regex("^(the|my|our)\\s+")
        private val SPACES = Regex("\\s+")

        /** Normalises a spoken place name for matching: "The  Office" and "office" are the same place. */
        public fun nameKey(name: String): String =
            name.trim().lowercase().replace(SPACES, " ").replace(LEADING_ARTICLE, "").trim()
    }
}
