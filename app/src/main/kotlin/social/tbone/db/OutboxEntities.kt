package social.tbone.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

object OutboxStatus {
    const val WAITING_NETWORK = "WAITING_NETWORK"
    const val UPLOADING = "UPLOADING"
    const val PUBLISHING = "PUBLISHING"
    const val WAITING_UNLOCK = "WAITING_UNLOCK"
    const val FAILED = "FAILED"
    const val SENT = "SENT"
}

@Entity(tableName = "outbox_posts")
data class OutboxPostEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val accountNpub: String,
    val content: String,
    val contentWarning: String? = null,
    val blossomServersJson: String? = null,
    val requireUnmetered: Boolean = false,
    val expiresAtEpochMs: Long? = null,
    val notifyOnSent: Boolean = true,
    val status: String = OutboxStatus.WAITING_NETWORK,
    val lastError: String? = null,
    val retryCount: Int = 0,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val sentAtEpochMs: Long? = null,
)

@Entity(
    tableName = "outbox_attachments",
    foreignKeys = [
        ForeignKey(
            entity = OutboxPostEntity::class,
            parentColumns = ["id"],
            childColumns = ["postId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("postId")],
)
data class OutboxAttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val postId: Long,
    val localFilePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val uploadedUrl: String? = null,
    val uploadedSha256: String? = null,
    val sortOrder: Int = 0,
)

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox_posts ORDER BY createdAtEpochMs DESC")
    fun observeAllPosts(): Flow<List<OutboxPostEntity>>

    @Query("SELECT * FROM outbox_posts WHERE status IN ('WAITING_NETWORK', 'UPLOADING', 'PUBLISHING', 'WAITING_UNLOCK') ORDER BY createdAtEpochMs ASC")
    suspend fun getPendingPosts(): List<OutboxPostEntity>

    @Query("SELECT * FROM outbox_posts WHERE id = :id")
    suspend fun getPostById(id: Long): OutboxPostEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPost(post: OutboxPostEntity): Long

    @Update
    suspend fun updatePost(post: OutboxPostEntity)

    @Query("DELETE FROM outbox_posts WHERE id = :id")
    suspend fun deletePostById(id: Long)

    @Query("SELECT * FROM outbox_attachments WHERE postId = :postId ORDER BY sortOrder ASC")
    suspend fun getAttachmentsForPost(postId: Long): List<OutboxAttachmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttachments(attachments: List<OutboxAttachmentEntity>)

    @Update
    suspend fun updateAttachment(attachment: OutboxAttachmentEntity)
}
