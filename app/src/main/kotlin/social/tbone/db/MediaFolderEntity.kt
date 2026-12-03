package social.tbone.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * A user-created folder in the MEDIA gallery.
 *
 * Folders are a purely local organising layer on top of the Blossom index —
 * they never move bytes on any server. A blob belongs to at most one folder
 * ([BlossomBlobEntity.folderId]); `NULL` means "not filed", i.e. it shows up
 * under *all files* and in no folder. Copying a file into another folder
 * inserts a second index row for the same URL, so the same blob can appear in
 * several folders without touching the server.
 *
 * Scoped per account like [BlossomBlobEntity], so switching identities shows
 * that identity's folders only.
 */
@Entity(
    tableName = "media_folders",
    indices = [
        Index(value = ["accountPubkey", "name"], unique = true),
    ],
)
data class MediaFolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** The identity this folder belongs to (hex pubkey). */
    val accountPubkey: String,
    /** Folder name; unique per account (case-insensitive uniqueness enforced in the library). */
    val name: String,
    /** Creation time, epoch millis. */
    val createdAt: Long,
)

/** Room access for the MEDIA gallery's local folders. */
@Dao
interface MediaFolderDao {

    @Query("SELECT * FROM media_folders WHERE accountPubkey = :pubkey ORDER BY name COLLATE NOCASE ASC")
    fun observeForAccount(pubkey: String): Flow<List<MediaFolderEntity>>

    @Query("SELECT * FROM media_folders WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): MediaFolderEntity?

    @Query("SELECT * FROM media_folders WHERE accountPubkey = :pubkey ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllForAccount(pubkey: String): List<MediaFolderEntity>

    @Insert
    suspend fun insert(folder: MediaFolderEntity): Long

    @Query("UPDATE media_folders SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM media_folders WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT COUNT(*) FROM media_folders WHERE accountPubkey = :pubkey")
    suspend fun countForAccount(pubkey: String): Int
}