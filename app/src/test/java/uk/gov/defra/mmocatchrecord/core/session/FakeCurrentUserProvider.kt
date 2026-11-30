package uk.gov.defra.mmocatchrecord.core.session

/** Test double for [CurrentUserProvider]: a settable owner key, hashing server owner ids like production. */
class FakeCurrentUserProvider(
    var ownerKey: String? = TEST_OWNER_KEY,
) : CurrentUserProvider {
    override suspend fun currentOwnerKey(): String? = ownerKey

    companion object {
        const val TEST_OWNER_KEY = "owner-a"
    }
}
