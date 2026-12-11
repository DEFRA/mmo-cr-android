package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification

/** Test double that counts dispatch calls. */
class FakeSubmissionSuccessNotificationDispatcher : SubmissionSuccessNotificationDispatcher {
    var calls = 0
        private set

    override suspend fun dispatchPending() {
        calls++
    }
}

/** Test double recording every notification shown. */
class FakeSubmissionNotifier(
    var canNotifyResult: Boolean = true,
    var showing: Boolean = false,
) : SubmissionNotifier {
    val shown = mutableListOf<SubmissionCount>()

    override fun canNotify(): Boolean = canNotifyResult

    override fun isSuccessNotificationShowing(): Boolean = showing

    override suspend fun showSubmitted(count: SubmissionCount) {
        shown += count
    }
}
