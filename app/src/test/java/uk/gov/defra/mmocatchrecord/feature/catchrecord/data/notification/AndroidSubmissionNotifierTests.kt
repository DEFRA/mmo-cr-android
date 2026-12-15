package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.gov.defra.mmocatchrecord.core.language.AppLanguage
import uk.gov.defra.mmocatchrecord.core.language.AppLanguageRepository
import uk.gov.defra.mmocatchrecord.core.language.FakeAppLanguageRepository
import uk.gov.defra.mmocatchrecord.core.notification.NotificationChannels
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionCount
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class AndroidSubmissionNotifierTests {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notifier(language: String = AppLanguage.ENGLISH) =
        AndroidSubmissionNotifier(context, FakeAppLanguageRepository(language))

    private fun grant() = shadowOf(context).grantPermissions("android.permission.POST_NOTIFICATIONS")

    private fun posted(): Notification = shadowOf(manager).allNotifications.single()

    @Test
    fun `single notification has generic text, private visibility and an immutable open-app intent`() =
        runTest {
            grant()
            notifier().showSubmitted(SubmissionCount.Single)

            val notification = posted()
            val extras = notification.extras
            assertEquals("Catch Records - Record Submitted", extras.getString(Notification.EXTRA_TITLE))
            assertEquals("Your catch record has been submitted.", extras.getCharSequence(Notification.EXTRA_TEXT))
            assertEquals(NotificationChannels.SUBMISSIONS_CHANNEL_ID, notification.channelId)
            assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
            assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
            assertEquals(NotificationCompat.CATEGORY_STATUS, notification.category)
            assertNotNull(notification.smallIcon)
            val intent = shadowOf(notification.contentIntent).savedIntent
            assertEquals("uk.gov.defra.mmocatchrecord.core.root.MainActivity", intent.component?.className)
            assertEquals(Intent.ACTION_MAIN, intent.action)
            assertEquals(setOf(Intent.CATEGORY_LAUNCHER), intent.categories)
            assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, intent.flags)
            assertTrue(intent.extras == null || intent.extras!!.isEmpty)
            assertTrue(shadowOf(notification.contentIntent).flags and PendingIntent.FLAG_IMMUTABLE != 0)
        }

    @Test
    fun `cancelling removes our notification`() =
        runTest {
            grant()
            val notifier = notifier()
            notifier.showSubmitted(SubmissionCount.Single)

            notifier.cancelSuccessNotification()

            assertFalse(notifier.isSuccessNotificationShowing())
            assertTrue(shadowOf(manager).allNotifications.isEmpty())
        }

    @Test
    fun `multiple replaces the single notification leaving one active`() =
        runTest {
            grant()
            val notifier = notifier()

            notifier.showSubmitted(SubmissionCount.Single)
            notifier.showSubmitted(SubmissionCount.Multiple)

            val notification = posted()
            assertEquals("Catch Records - Records Submitted", notification.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(
                "Your catch records have been submitted.",
                notification.extras.getCharSequence(Notification.EXTRA_TEXT),
            )
            assertTrue(notifier.isSuccessNotificationShowing())
        }

    @Test
    fun `nothing is showing before the first post`() {
        grant()

        assertFalse(notifier().isSuccessNotificationShowing())
    }

    @Test
    fun `Welsh strings are used when Welsh is selected`() =
        runTest {
            grant()
            notifier(AppLanguage.WELSH).showSubmitted(SubmissionCount.Single)

            assertEquals(
                "Cofnodion Dalfa - Cofnod wedi'i gyflwyno",
                posted().extras.getString(Notification.EXTRA_TITLE),
            )
        }

    @Test
    fun `canNotify is false when the permission is denied`() {
        shadowOf(context).denyPermissions("android.permission.POST_NOTIFICATIONS")

        assertFalse(notifier().canNotify())
    }

    @Test
    fun `canNotify is true when permitted and notifications are on`() {
        grant()

        assertTrue(notifier().canNotify())
    }

    @Test
    fun `canNotify is false when the channel is muted`() {
        grant()
        NotificationChannels.ensureCreated(context)
        manager.getNotificationChannel(NotificationChannels.SUBMISSIONS_CHANNEL_ID).importance =
            NotificationManager.IMPORTANCE_NONE

        assertFalse(notifier().canNotify())
    }

    @Test
    fun `canNotify is false when app notifications are disabled`() {
        grant()
        shadowOf(manager).setNotificationsEnabled(false)

        assertFalse(notifier().canNotify())
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below API 33 no runtime permission is needed`() {
        assertTrue(notifier().canNotify())
    }

    private fun withManager(system: NotificationManager) =
        object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? =
                if (name == Context.NOTIFICATION_SERVICE) system else super.getSystemService(name)
        }

    @Test
    fun `a language read failure falls back to the default strings`() =
        runTest {
            grant()
            val failing =
                object : AppLanguageRepository {
                    override val language: Flow<String> = flow { throw IOException("disk") }

                    override suspend fun setLanguage(language: String) = Unit
                }

            AndroidSubmissionNotifier(context, failing).showSubmitted(SubmissionCount.Single)

            assertEquals("Catch Records - Record Submitted", posted().extras.getString(Notification.EXTRA_TITLE))
        }

    @Test
    fun `a revoked permission at post time is swallowed`() =
        runTest {
            val system =
                mock<NotificationManager> {
                    on { notify(any<String>(), any(), any()) } doThrow
                        SecurityException("revoked")
                }

            AndroidSubmissionNotifier(
                withManager(system),
                FakeAppLanguageRepository(),
            ).showSubmitted(SubmissionCount.Single)

            assertTrue(shadowOf(manager).allNotifications.isEmpty())
        }

    @Test
    fun `a failure reading active notifications reports not showing`() {
        val system = mock<NotificationManager> { on { activeNotifications } doThrow IllegalStateException("boom") }

        assertFalse(
            AndroidSubmissionNotifier(withManager(system), FakeAppLanguageRepository()).isSuccessNotificationShowing(),
        )
    }
}
