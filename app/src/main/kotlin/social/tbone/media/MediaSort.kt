package social.tbone.media

import social.tbone.db.BlossomBlobEntity

/** The sort keys a file manager is expected to offer. */
enum class MediaSort(val id: String, val label: String) {
    DATE("date", "date added"),
    NAME("name", "name"),
    SIZE("size", "size"),
    TYPE("type", "type"),
    SERVER("server", "server"),

    ;

    /** Sensible first direction when the user picks this key. */
    val defaultDescending: Boolean
        get() = this == DATE || this == SIZE

    companion object {
        fun fromId(id: String?): MediaSort = entries.firstOrNull { it.id == id } ?: DATE
    }
}

/** How the gallery draws the files. */
enum class MediaLayout(val id: String, val label: String) {
    GRID("grid", "grid"),
    LIST("list", "list"),

    ;

    companion object {
        fun fromId(id: String?): MediaLayout = entries.firstOrNull { it.id == id } ?: GRID
    }
}

/**
 * Pure sorting for the MEDIA gallery, kept out of the ViewModel so the exact
 * ordering rules are unit-tested on the JVM.
 *
 * Ties always fall back to name (then id) so the order is stable and a file
 * never jumps around between recompositions.
 */
object MediaSorter {

    fun apply(
        items: List<BlossomBlobEntity>,
        sort: MediaSort,
        descending: Boolean,
    ): List<BlossomBlobEntity> {
        // Direction applies to the primary key only; ties stay name-ascending so
        // the list never looks scrambled inside a group of equal keys.
        val primary: Comparator<BlossomBlobEntity> = when (sort) {
            MediaSort.DATE -> compareBy { it.createdAt }
            MediaSort.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            MediaSort.SIZE -> compareBy { it.size }
            // Enum order groups like a file manager does: images, video, audio,
            // then documents/archives, then everything else.
            MediaSort.TYPE -> compareBy { FileKinds.categoryOf(it.mime, it.name).ordinal }
            MediaSort.SERVER -> compareBy { it.server.substringAfter("://").substringBefore('/') }
        }
        val directed = if (descending) primary.reversed() else primary
        return items.sortedWith(
            directed
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.id },
        )
    }
}
