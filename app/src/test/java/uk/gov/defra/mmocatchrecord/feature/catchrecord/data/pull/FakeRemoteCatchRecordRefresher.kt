package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull

/** Test double for [RemoteCatchRecordRefresher] returning a settable [result] and counting calls. */
class FakeRemoteCatchRecordRefresher(
    var result: PullResult = PullResult.Success,
    override var isEnabled: Boolean = true,
) : RemoteCatchRecordRefresher {
    var callCount = 0
        private set
    var clearCount = 0
        private set

    override suspend fun refresh(): PullResult {
        callCount++
        return result
    }

    override suspend fun clearDownloaded() {
        clearCount++
    }
}
