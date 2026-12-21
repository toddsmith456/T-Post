package social.tbone.media

/**
 * The file types the MEDIA tab can push to Blossom.
 *
 * T-Post publishes nothing but blobs, so "what am I uploading" is the only
 * choice the user has to make. Images, video and audio go through
 * [MediaProcessor] (EXIF stripping, optional compression); [FILE] is the
 * escape hatch — any bytes at all, uploaded verbatim.
 */
enum class UploadKind(
    /** Stable id, also used for the ViewModel's in-flight label. */
    val id: String,
    /** Short mono-caps label used on the upload panel. */
    val label: String,
    /** One-line explanation under the label. */
    val hint: String,
) {
    IMAGE("image", "IMAGE", "photos · screenshots · memes"),
    VIDEO("video", "VIDEO", "clips · recordings"),
    AUDIO("audio", "AUDIO", "music · voice notes · podcasts"),
    FILE("file", "ANY FILE", "documents · archives · anything"),

    ;

    /** MIME filter handed to the system file picker. */
    val pickerMimes: Array<String>
        get() = when (this) {
            IMAGE -> arrayOf("image/*", "image/heic", "image/heif")
            VIDEO -> arrayOf("video/*")
            AUDIO -> arrayOf("audio/*")
            FILE -> arrayOf("*/*")
        }

    companion object {
        fun fromId(id: String?): UploadKind = entries.firstOrNull { it.id == id } ?: FILE
    }
}
