package social.tbone.ui.search

import social.tbone.nostr.ProfileContent

/**
 * A profile that matched an `@mention` query while writing a post.
 *
 * T-Post has no people-search screen: mentions are resolved from the local
 * profile cache and from the relays the composer already talks to, so the
 * match only needs the pubkey and whatever profile metadata is cached.
 */
data class ProfileMatch(val pubkey: String, val profile: ProfileContent?)
