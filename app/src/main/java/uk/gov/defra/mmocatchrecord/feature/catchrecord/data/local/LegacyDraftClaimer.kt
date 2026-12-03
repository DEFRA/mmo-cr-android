package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import android.content.Context
import androidx.core.content.edit
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Remembers, without any identifier, that pre-v14 ownerless drafts were already claimed (ADR 0028). */
interface LegacyDraftClaimStore {
    fun isClaimed(): Boolean

    fun markClaimed()
}

/** [LegacyDraftClaimStore] in app-private preferences; it is deliberately not cleared on sign-out. */
class SharedPreferencesLegacyDraftClaimStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : LegacyDraftClaimStore {
        private val preferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

        override fun isClaimed(): Boolean = preferences.getBoolean(KEY_CLAIMED, false)

        override fun markClaimed() {
            preferences.edit { putBoolean(KEY_CLAIMED, true) }
        }

        private companion object {
            const val FILE_NAME = "legacy_draft_claim"
            const val KEY_CLAIMED = "claimed"
        }
    }

/** Gives pre-v14 ownerless drafts to the first signed-in user, exactly once per install (ADR 0028). */
@Singleton
class LegacyDraftClaimer
    @Inject
    constructor(
        private val draftDao: Lazy<CatchRecordDraftDao>,
        private val store: LegacyDraftClaimStore,
    ) {
        suspend fun claimIfNeeded(ownerKey: String) {
            if (store.isClaimed()) return
            draftDao.get().claimLegacyDrafts(ownerKey)
            store.markClaimed()
        }
    }
