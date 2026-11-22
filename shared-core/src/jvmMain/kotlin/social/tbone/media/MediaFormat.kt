package social.tbone.media

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Human formatting for the MEDIA gallery — sizes, dates and short host names,
 * done the way a file manager does them.
 *
 * Pure Kotlin so the strings are unit-tested ("1.4 MB", "3 h ago", …).
 */
object MediaFormat {

    /** "912 B", "48.2 KB", "1.4 MB", "2.31 GB" — binary units, 3 digits max. */
    fun bytes(size: Long): String {
        if (size < 0) return "—"
        if (size < 1024) return "$size B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = size.toDouble() / 1024.0
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex += 1
        }
        val pattern = if (value >= 100) "%.0f" else if (value >= 10) "%.1f" else "%.2f"
        // "1.00 KB" is noise in a file list; "1 KB" is what a file manager shows.
        val trimmed = String.format(Locale.US, pattern, value).trimEnd('0').trimEnd('.')
        return "$trimmed ${units[unitIndex]}"
    }

    /**
     * Compact age ("now", "12 m ago", "5 h ago", "3 d ago") then a plain date
     * once it is older than a month — exactly what a file list column wants.
     */
    fun age(createdAtMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        val delta = nowMillis - createdAtMillis
        if (delta < 0) return "just now"
        val minutes = TimeUnit.MILLISECONDS.toMinutes(delta)
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes m ago"
            minutes < 60 * 24 -> "${minutes / 60} h ago"
            minutes < 60 * 24 * 30 -> "${minutes / (60 * 24)} d ago"
            else -> date(createdAtMillis)
        }
    }

    /** "2026-11-04" — the sortable, locale-independent form used in the UI. */
    fun date(createdAtMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(createdAtMillis))

    /** "2026-11-04 05:12" — for the file detail line. */
    fun timestamp(createdAtMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(createdAtMillis))

    /** `https://cdn.example.com` → `cdn.example.com`. */
    fun host(server: String): String {
        val withoutScheme = server.substringAfter("://", server)
        return withoutScheme.substringBefore('/').lowercase()
    }

    /** File name without its extension, for compact list rows. */
    fun baseName(name: String): String {
        if (!name.contains('.')) return name
        return name.substringBeforeLast('.')
    }
}
