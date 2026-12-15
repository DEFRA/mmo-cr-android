package uk.gov.defra.mmocatchrecord.core.notification

import android.content.Context
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import uk.gov.defra.mmocatchrecord.R

/** Creates the app's notification channels; repeat calls only refresh name/description (ADR 0030). */
object NotificationChannels {
    const val SUBMISSIONS_CHANNEL_ID = "catch_record_submissions"

    fun ensureCreated(context: Context) {
        val channel =
            NotificationChannelCompat
                .Builder(SUBMISSIONS_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.notification_channel_submissions_name))
                .setDescription(context.getString(R.string.notification_channel_submissions_description))
                .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
    }
}
