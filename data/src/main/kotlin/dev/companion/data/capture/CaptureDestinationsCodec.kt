package dev.companion.data.capture

import dev.companion.domain.model.CaptureDestinations
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** JSON form of [CaptureDestinations], sealed as one value by the on-device secret store. */
public object CaptureDestinationsCodec {
    private val json = Json { ignoreUnknownKeys = true }

    public fun encode(destinations: CaptureDestinations): String = json.encodeToString(
        Stored.serializer(),
        Stored(destinations.webhookUrl, destinations.webhookToken, destinations.emailTo),
    )

    /** Decodes [text]; anything unreadable or no longer valid becomes "nothing set". */
    public fun decode(text: String): CaptureDestinations = try {
        val stored = json.decodeFromString(Stored.serializer(), text)
        CaptureDestinations(stored.webhookUrl, stored.webhookToken, stored.emailTo)
    } catch (_: SerializationException) {
        CaptureDestinations()
    } catch (_: IllegalArgumentException) {
        CaptureDestinations()
    }

    @Serializable
    private data class Stored(
        val webhookUrl: String? = null,
        val webhookToken: String? = null,
        val emailTo: String? = null,
    )
}
