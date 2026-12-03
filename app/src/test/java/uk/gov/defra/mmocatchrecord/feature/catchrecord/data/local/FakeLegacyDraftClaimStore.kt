package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

/** In-memory [LegacyDraftClaimStore] for tests. */
class FakeLegacyDraftClaimStore(
    var claimed: Boolean = false,
) : LegacyDraftClaimStore {
    override fun isClaimed(): Boolean = claimed

    override fun markClaimed() {
        claimed = true
    }
}
