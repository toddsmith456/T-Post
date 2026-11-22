package social.tbone.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Shared local storage for both:
 *  - [MODE_SCHEDULED]: notes scheduled to publish at a fixed timestamp ([scheduledAtMillis])
 *  - [MODE_DEAD_MAN_SWITCH]: armed notes published automatically if the user fails to
 *    unlock the app before the Dead Man's Switch countdown expires.
 */
@Entity(
    tableName = "scheduled_notes",
    indices = [
        Index(value = ["mode", "status", "scheduledAtMillis"]),
        Index(value = ["accountPubkey"]),
    ],
)
data class ScheduledNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** `"SCHEDULED"` or `"DEAD_MAN_SWITCH"`. */
    val mode: String = MODE_SCHEDULED,
    /** Hex pubkey of the account that will sign and publish this note. */
    val accountPubkey: String,
    /** Final note content (text + uploaded Blossom URLs / hashtags). */
    val content: String,
    /** Serialized JSON array of Nostr tags (`[["t","nostr"], ...]`). */
    val tagsJson: String = "[]",
    /** Nostr event kind: `1` (text note) or `1068` (NIP-88 poll). */
    val eventKind: Int = 1,
    /** Optional Blossom server override saved with the draft. */
    val blossomServer: String? = null,
    /** Target publish epoch ms for `SCHEDULED` notes (`0` for `DEAD_MAN_SWITCH`). */
    val scheduledAtMillis: Long = 0L,
    /** `"PENDING"`, `"PUBLISHING"`, `"PUBLISHED"`, or `"FAILED"`. */
    val status: String = STATUS_PENDING,
    /** Published Nostr event ID once sent. */
    val publishedEventId: String? = null,
    /** Epoch ms when the note was published. */
    val publishedAtMillis: Long? = null,
    /** Last publish error (if [status] == `"FAILED"`). */
    val lastError: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
) {
    companion object {
        const val MODE_SCHEDULED = "SCHEDULED"
        const val MODE_DEAD_MAN_SWITCH = "DEAD_MAN_SWITCH"

        const val STATUS_PENDING = "PENDING"
        const val STATUS_PUBLISHING = "PUBLISHING"
        const val STATUS_PUBLISHED = "PUBLISHED"
        const val STATUS_FAILED = "FAILED"
    }
}

@Dao
interface ScheduledNoteDao {

    @Query("SELECT * FROM scheduled_notes WHERE mode = :mode ORDER BY CASE WHEN status = 'PENDING' THEN 0 WHEN status = 'PUBLISHING' THEN 1 WHEN status = 'FAILED' THEN 2 ELSE 3 END, scheduledAtMillis ASC, updatedAtMillis DESC")
    fun observeByMode(mode: String): Flow<List<ScheduledNoteEntity>>

    @Query("SELECT * FROM scheduled_notes WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ScheduledNoteEntity?

    @Query("SELECT * FROM scheduled_notes WHERE mode = :mode AND status = 'PENDING' ORDER BY scheduledAtMillis ASC")
    suspend fun getPendingByMode(mode: String): List<ScheduledNoteEntity>

    @Query("SELECT * FROM scheduled_notes WHERE mode = 'SCHEDULED' AND status = 'PENDING' AND scheduledAtMillis <= :nowMillis ORDER BY scheduledAtMillis ASC")
    suspend fun getDueScheduled(nowMillis: Long): List<ScheduledNoteEntity>

    @Query("SELECT * FROM scheduled_notes ORDER BY id ASC")
    suspend fun getAll(): List<ScheduledNoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(note: ScheduledNoteEntity): Long

    @Update
    suspend fun update(note: ScheduledNoteEntity)

    @Query("DELETE FROM scheduled_notes WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM scheduled_notes")
    suspend fun clearAll()
}
