package dev.companion.data.roomcheck

import java.io.ByteArrayOutputStream

/** What one mDNS response said, reduced to what a room check needs. */
public data class MdnsAnswer(
    /** Service types (`_rtsp._tcp`) the responder offers, without `.local`. */
    val serviceTypes: Set<String>,
    /** Instance names (the first label of a PTR target), host names from SRV records. */
    val names: List<String>,
    /** `ci` values from TXT records of HomeKit (`_hap._tcp`) instances only. */
    val homeKitCategories: Set<String> = emptySet(),
)

/**
 * Minimal DNS wire format for multicast DNS (RFC 6762, RFC 6763): builds PTR
 * queries and reads PTR, SRV and TXT records out of responses. Everything
 * received is untrusted, so parsing is bounded and returns `null` for
 * anything malformed instead of throwing.
 */
public object MdnsCodec {
    public const val GROUP: String = "224.0.0.251"
    public const val PORT: Int = 5353

    /** Asks for the list of service types on the network (RFC 6763 §9). */
    public const val SERVICE_ENUMERATION: String = "_services._dns-sd._udp"

    private const val HOMEKIT_SERVICE = "_hap._tcp"
    private const val TYPE_PTR = 12
    private const val TYPE_TXT = 16
    private const val TYPE_SRV = 33
    private const val CLASS_IN = 1
    private const val HEADER_BYTES = 12
    private const val MAX_RECORDS = 64
    private const val MAX_POINTER_JUMPS = 16
    private const val MAX_NAME_CHARS = 255
    private const val MAX_TXT_ENTRIES = 32
    private const val MAX_FIELD_CHARS = 128
    private const val RESPONSE_FLAG = 0x8000
    private const val POINTER_MASK = 0xC0
    private const val SRV_FIXED_BYTES = 6

    /** One query packet with a PTR question per service type (for example `_rtsp._tcp`). */
    public fun query(serviceTypes: List<String>): ByteArray {
        require(serviceTypes.isNotEmpty()) { "at least one service type is needed" }
        val out = ByteArrayOutputStream()
        out.writeShort(0) // id: 0 for multicast DNS
        out.writeShort(0) // flags: standard query
        out.writeShort(serviceTypes.size)
        out.writeShort(0)
        out.writeShort(0)
        out.writeShort(0)
        serviceTypes.forEach { type ->
            "$type.local".split('.').filter { it.isNotEmpty() }.forEach { label ->
                val bytes = label.toByteArray(Charsets.UTF_8)
                require(bytes.size in 1..63) { "DNS labels are 1 to 63 bytes" }
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0)
            out.writeShort(TYPE_PTR)
            out.writeShort(CLASS_IN)
        }
        return out.toByteArray()
    }

    /** Reads a response; returns `null` for queries and anything that does not parse. */
    public fun parse(packet: ByteArray, length: Int = packet.size): MdnsAnswer? {
        val reader = Reader(packet, minOf(length, packet.size))
        return try {
            if (reader.limit < HEADER_BYTES) return null
            reader.u16()
            val flags = reader.u16()
            if (flags and RESPONSE_FLAG == 0) return null
            val questions = reader.u16()
            val records = reader.u16() + reader.u16() + reader.u16()
            repeat(questions) {
                reader.name()
                reader.skip(4)
            }
            val types = linkedSetOf<String>()
            val names = mutableListOf<String>()
            val homeKit = linkedSetOf<String>()
            repeat(minOf(records, MAX_RECORDS)) {
                val owner = reader.name()
                val type = reader.u16()
                reader.skip(6) // class and TTL
                val length = reader.u16()
                val start = reader.position
                if (start + length > reader.limit) return null
                when (type) {
                    TYPE_PTR -> {
                        val target = reader.name()
                        val ownerType = serviceType(owner)
                        if (ownerType == SERVICE_ENUMERATION) {
                            serviceType(target)?.let(types::add)
                        } else if (ownerType != null) {
                            types += ownerType
                            target.substringBefore("._").takeIf { it.isNotBlank() }?.let(names::add)
                        }
                    }
                    TYPE_SRV -> {
                        if (length > SRV_FIXED_BYTES) {
                            reader.skip(SRV_FIXED_BYTES)
                            names += reader.name().removeSuffix(".local")
                        }
                    }
                    TYPE_TXT ->
                        if (serviceType(owner) == HOMEKIT_SERVICE) {
                            readTxt(reader, start + length)["ci"]?.takeIf { it.isNotBlank() }?.let(homeKit::add)
                        }
                    else -> Unit
                }
                reader.position = start + length
            }
            MdnsAnswer(types, names.map { it.take(MAX_FIELD_CHARS) }.distinct(), homeKit)
        } catch (_: IndexOutOfBoundsException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
    }

    /** `Cam._rtsp._tcp.local` or `_rtsp._tcp.local` to `_rtsp._tcp`; `null` when there is no service type. */
    internal fun serviceType(name: String): String? {
        val labels = name.removeSuffix(".").lowercase().split('.')
        val protocol = labels.indexOfLast { it == "_tcp" || it == "_udp" }
        if (protocol < 1 || !labels[protocol - 1].startsWith("_")) return null
        val isEnumeration = labels[protocol - 1] == "_dns-sd" && labels.getOrNull(protocol - 2) == "_services"
        return if (isEnumeration) SERVICE_ENUMERATION else labels[protocol - 1] + "." + labels[protocol]
    }

    private fun readTxt(reader: Reader, end: Int): Map<String, String> {
        val into = linkedMapOf<String, String>()
        while (reader.position < end && into.size < MAX_TXT_ENTRIES) {
            val size = reader.u8()
            if (reader.position + size > end) return into
            val entry = String(reader.bytes(size), Charsets.UTF_8)
            val key = entry.substringBefore('=').trim().lowercase()
            if (key.isNotEmpty()) {
                into.putIfAbsent(
                    key.take(MAX_FIELD_CHARS),
                    entry.substringAfter('=', "").take(MAX_FIELD_CHARS),
                )
            }
        }
        return into
    }

    private fun ByteArrayOutputStream.writeShort(value: Int) {
        write(value shr 8 and 0xFF)
        write(value and 0xFF)
    }

    private class Reader(val data: ByteArray, val limit: Int) {
        var position = 0

        fun u8(): Int {
            if (position >= limit) throw IndexOutOfBoundsException()
            return data[position++].toInt() and 0xFF
        }

        fun u16(): Int = (u8() shl 8) or u8()

        fun skip(count: Int) {
            if (position + count > limit) throw IndexOutOfBoundsException()
            position += count
        }

        fun bytes(count: Int): ByteArray {
            if (position + count > limit) throw IndexOutOfBoundsException()
            return data.copyOfRange(position, position + count).also { position += count }
        }

        /** A possibly compressed name; follows at most [MAX_POINTER_JUMPS] pointers to stop loops. */
        fun name(): String {
            val labels = mutableListOf<String>()
            var cursor = position
            var jumped = false
            var jumps = 0
            var chars = 0
            while (true) {
                if (cursor >= limit) throw IndexOutOfBoundsException()
                val size = data[cursor].toInt() and 0xFF
                when {
                    size == 0 -> {
                        if (!jumped) position = cursor + 1
                        return labels.joinToString(".")
                    }
                    size and POINTER_MASK == POINTER_MASK -> {
                        if (cursor + 1 >= limit) throw IndexOutOfBoundsException()
                        check(++jumps <= MAX_POINTER_JUMPS) { "pointer loop" }
                        val target = ((size and 0x3F) shl 8) or (data[cursor + 1].toInt() and 0xFF)
                        if (!jumped) position = cursor + 2
                        jumped = true
                        cursor = target
                    }
                    size and POINTER_MASK != 0 -> error("reserved label type")
                    else -> {
                        if (cursor + 1 + size > limit) throw IndexOutOfBoundsException()
                        val label = String(data, cursor + 1, size, Charsets.UTF_8)
                        chars += size + 1
                        check(chars <= MAX_NAME_CHARS) { "name too long" }
                        labels += label
                        cursor += 1 + size
                    }
                }
            }
        }
    }
}
