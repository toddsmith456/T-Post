package social.tbone.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One file that lives on a Blossom server, as recorded by this device.
 *
 * T-Post never posts notes, so the Blossom upload is the artifact: this row is
 * what the MEDIA gallery shows, sorts and lets the user copy a link from. It is
 * a **local index**, not a mirror of the server — the bytes stay on the server,
 * only the metadata (URL, hash, size, name, MIME) is kept here.
 *
 * [accountPubkey] scopes every row to the identity that signed the upload, so
 * switching accounts shows that account's gallery and nothing else.
 */
@Entity(
    tableName = "blossom_blobs",
    indices = [
        Index("accountPubkey"),
        Index("sha256"),
    ],
)
data class BlossomBlobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** The identity that signed the upload (hex pubkey). */
    val accountPubkey: String,
    /** Public blob URL — `<server>/<sha256>[.ext]`. This is what gets copied. */
    val url: String,
    /** Base URL of the server that accepted the blob. */
    val server: String,
    /** Lower-case hex SHA-256 of the uploaded bytes (BUD-01 `x`). */
    val sha256: String,
    /** Display name: the original file name where the picker gave us one. */
    val name: String,
    /** Exact MIME type of the bytes as uploaded. */
    val mime: String,
    /** Byte length as uploaded (post-compression). */
    val size: Long,
    /** Bare extension used in the blob URL, or "". */
    val extension: String,
    /** Upload time, epoch millis — "date added" in the gallery. */
    val createdAt: Long,
    /**
     * Folder this index row is filed under ([MediaFolderEntity.id]), or null
     * for "not filed" (shows under *all files*, in no folder). Moving a file
     * updates this; copying inserts a second row pointing at the target
     * folder — the bytes on the Blossom server never move.
     */
    val folderId: Long? = null,
)
