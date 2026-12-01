package social.tbone.ui.tools

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import social.tbone.account.AccountRepository
import social.tbone.db.OutboxAttachmentEntity
import social.tbone.db.OutboxDao
import social.tbone.db.OutboxPostEntity
import social.tbone.db.OutboxStatus
import social.tbone.outbox.OutboxScheduler
import java.io.File
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class OutboxViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val outboxDao: OutboxDao,
    private val outboxScheduler: OutboxScheduler,
    private val accountRepository: AccountRepository,
) : ViewModel() {

    val posts = outboxDao.observeAllPosts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun queuePost(
        content: String,
        contentWarning: String?,
        mediaUris: List<Pair<Uri, String>>,
        requireUnmetered: Boolean,
        expirationHours: Int?,
        notifyOnSent: Boolean,
        onDone: () -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val npub = accountRepository.activeAccount.first()?.pubkey ?: return@launch
            val now = System.currentTimeMillis()
            val expiresAt = expirationHours?.let { now + it * 3600_000L }

            val postId = outboxDao.insertPost(
                OutboxPostEntity(
                    accountNpub = npub,
                    content = content.trim(),
                    contentWarning = contentWarning?.trim()?.takeIf { it.isNotEmpty() },
                    requireUnmetered = requireUnmetered,
                    expiresAtEpochMs = expiresAt,
                    notifyOnSent = notifyOnSent,
                    status = OutboxStatus.WAITING_NETWORK,
                    createdAtEpochMs = now,
                ),
            )

            val mediaDir = File(context.filesDir, "outbox_media").apply { mkdirs() }
            val attachments = mediaUris.mapIndexedNotNull { index, (uri, mime) ->
                val dest = File(mediaDir, "${postId}_${index}_${UUID.randomUUID()}")
                val copied = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                }.isSuccess
                if (copied && dest.exists()) {
                    OutboxAttachmentEntity(
                        postId = postId,
                        localFilePath = dest.absolutePath,
                        mimeType = mime,
                        sizeBytes = dest.length(),
                        sortOrder = index,
                    )
                } else {
                    null
                }
            }
            if (attachments.isNotEmpty()) {
                outboxDao.insertAttachments(attachments)
            }

            outboxScheduler.scheduleSync(requireUnmetered = requireUnmetered)
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    fun sendNow(post: OutboxPostEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            outboxDao.updatePost(post.copy(status = OutboxStatus.WAITING_NETWORK, lastError = null))
            outboxScheduler.triggerImmediate()
        }
    }

    fun deletePost(postId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val attachments = outboxDao.getAttachmentsForPost(postId)
            for (att in attachments) {
                runCatching { File(att.localFilePath).delete() }
            }
            outboxDao.deletePostById(postId)
        }
    }
}
