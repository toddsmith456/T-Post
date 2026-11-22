package social.tbone.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Room access for the MEDIA gallery's local Blossom index. */
@Dao
interface BlossomBlobDao {

    /** Every blob of every account — used by the duress wipe and debug tools. */
    @Query("SELECT * FROM blossom_blobs ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<BlossomBlobEntity>>

    /** The gallery's source of truth: one account, newest first. */
    @Query("SELECT * FROM blossom_blobs WHERE accountPubkey = :pubkey ORDER BY createdAt DESC")
    fun observeForAccount(pubkey: String): Flow<List<BlossomBlobEntity>>

    @Query("SELECT * FROM blossom_blobs ORDER BY createdAt DESC")
    suspend fun all(): List<BlossomBlobEntity>

    @Query("SELECT * FROM blossom_blobs WHERE accountPubkey = :pubkey AND url = :url LIMIT 1")
    suspend fun findByUrl(pubkey: String, url: String): BlossomBlobEntity?

    @Insert
    suspend fun insert(blob: BlossomBlobEntity): Long

    @Query("DELETE FROM blossom_blobs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM blossom_blobs")
    suspend fun clear()
}
