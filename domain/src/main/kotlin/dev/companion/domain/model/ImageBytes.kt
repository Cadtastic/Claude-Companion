package dev.companion.domain.model

/** Encoded image data plus its MIME type (for example `image/jpeg`). */
public class ImageBytes(public val bytes: ByteArray, public val mediaType: String) {
    init {
        require(mediaType in SUPPORTED_MEDIA_TYPES) { "Unsupported media type: $mediaType" }
    }

    override fun equals(other: Any?): Boolean =
        other is ImageBytes && other.mediaType == mediaType && other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + mediaType.hashCode()

    override fun toString(): String = "ImageBytes($mediaType, ${bytes.size} bytes)"

    public companion object {
        public val SUPPORTED_MEDIA_TYPES: Set<String> = setOf("image/jpeg", "image/png", "image/gif", "image/webp")
    }
}
