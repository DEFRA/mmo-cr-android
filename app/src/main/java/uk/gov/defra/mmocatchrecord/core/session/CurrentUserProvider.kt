package uk.gov.defra.mmocatchrecord.core.session

import java.security.MessageDigest

private const val STUB_USER_ID = "stub-user"

/**
 * Identifies the signed-in user for local data scoping (ADR 0028). Only a SHA-256 hash is exposed; the raw
 * account id and the hash are never logged.
 */
interface CurrentUserProvider {
    /** The signed-in user's owner key, or `null` when nobody is signed in or the id is unavailable. */
    suspend fun currentOwnerKey(): String?

    /** Hashes a server-side `ownerUserId` the same way, so it can be compared with [currentOwnerKey]. */
    fun ownerKeyFor(serverOwnerUserId: String): String = hashOwnerId(serverOwnerUserId)
}

/** SHA-256 hex digest of [rawId]; the one-way owner key stored in Room instead of the raw account id. */
internal fun hashOwnerId(rawId: String): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(rawId.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/** Stub/fake-sign-in identity (ADR 0028): a fixed user, so offline and UI work keeps seeing its own drafts. */
class StubCurrentUserProvider : CurrentUserProvider {
    override suspend fun currentOwnerKey(): String = hashOwnerId(STUB_USER_ID)
}
