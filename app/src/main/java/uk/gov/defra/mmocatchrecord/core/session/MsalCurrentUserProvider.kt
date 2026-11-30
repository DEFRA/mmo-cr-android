package uk.gov.defra.mmocatchrecord.core.session

import uk.gov.defra.mmocatchrecord.feature.signin.data.NativeAuthClient
import javax.inject.Inject

/** Owner key from MSAL's cached account id; `null` when no account is cached (ADR 0028). */
internal class MsalCurrentUserProvider
    @Inject
    constructor(
        private val nativeAuthClient: NativeAuthClient,
    ) : CurrentUserProvider {
        override suspend fun currentOwnerKey(): String? =
            nativeAuthClient.currentAccountUserId()?.takeIf { it.isNotBlank() }?.let(::hashOwnerId)
    }
