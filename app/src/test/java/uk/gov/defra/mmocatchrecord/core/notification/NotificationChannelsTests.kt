package uk.gov.defra.mmocatchrecord.core.notification

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NotificationChannelsTests {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Test
    fun `creates the submissions channel with default importance and localised text`() {
        NotificationChannels.ensureCreated(context)

        val channel = manager.getNotificationChannel(NotificationChannels.SUBMISSIONS_CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertEquals("Catch record submissions", channel.name.toString())
        assertEquals("Tells you when a catch record saved on this device has been sent.", channel.description)
    }

    @Test
    fun `creating the channel twice is harmless`() {
        NotificationChannels.ensureCreated(context)
        NotificationChannels.ensureCreated(context)

        assertEquals(
            1,
            manager.notificationChannels.count { it.id == NotificationChannels.SUBMISSIONS_CHANNEL_ID },
        )
    }
}
