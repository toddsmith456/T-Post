package social.tbone.account.signer

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import social.tbone.account.AccountRepository
import social.tbone.account.SignerType
import social.tbone.nostr.relay.RelayPool
import social.tbone.settings.AppSettings
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NostrSignerFactory @Inject constructor(
    private val accountRepository: AccountRepository,
    private val amberBridge: AmberSignerBridge,
    private val pool: RelayPool,
    private val signingIndicator: SigningIndicator,
    private val appSettings: AppSettings,
    @ApplicationContext private val context: Context,
) {
    /**
     * Returns a [NostrSigner] for the currently active account,
     * or null if no account is active or the signer can't be constructed.
     */
    suspend fun forActiveAccount(): NostrSigner? {
        val account = accountRepository.activeAccount.first() ?: return null
        return forAccount(account)
    }

    /**
     * Returns a [NostrSigner] for a specific stored account (used by background
     * tools like the Facebook bridge so they sign with their dedicated key even
     * while another account is active in the UI).
     */
    suspend fun forPubkey(pubkey: String): NostrSigner? {
        val account = accountRepository.getAccount(pubkey) ?: return null
        return forAccount(account)
    }

    private suspend fun forAccount(account: social.tbone.account.Account): NostrSigner? {
        val inner = when (account.signerType) {
            SignerType.AMBER ->
                AmberSigner(account.pubkey, amberBridge, context.packageName)

            SignerType.LOCAL_KEY -> {
                val encrypted = accountRepository.getEncryptedPrivkey(account.pubkey).first()
                    ?: return null
                LocalKeySigner(account.pubkey, encrypted)
            }

            SignerType.NSEC_BUNKER -> {
                val config = account.nsecBunkerConfig ?: return null
                // Session key is stored under the user's pubkey
                val encryptedSessionKey = accountRepository.getEncryptedPrivkey(account.pubkey).first()
                    ?: return null
                val sessionSigner = LocalKeySigner(config.sessionPubkey, encryptedSessionKey)
                NsecBunkerSigner(account.pubkey, config, pool, sessionSigner, signingIndicator)
            }
        }
        // Match Amethyst's NIP-89 signer decorator: put the client tag into
        // the template before the underlying signer computes the event id.
        return ClientTaggingSigner(inner) { appSettings.clientTagEnabled.value }
    }
}
