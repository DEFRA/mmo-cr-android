package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.core.language.AppLanguageRepository
import uk.gov.defra.mmocatchrecord.core.notification.NotificationChannels
import uk.gov.defra.mmocatchrecord.core.root.MainActivity
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionCount
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotificationCanceller
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotifier
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Generic, PII-free success notification, one fixed tag/id so a new post replaces the old (ADR 0030). */
@Singleton
class AndroidSubmissionNotifier
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val languageRepository: AppLanguageRepository,
    ) : SubmissionNotifier,
        SubmissionNotificationCanceller {
        private val manager get() = NotificationManagerCompat.from(context)

        override fun canNotify(): Boolean = manager.areNotificationsEnabled() && hasPermission() && channelEnabled()

        override fun isSuccessNotificationShowing(): Boolean =
            try {
                manager.activeNotifications.any { it.id == NOTIFICATION_ID && it.tag == NOTIFICATION_TAG }
            } catch (
                @Suppress("TooGenericExceptionCaught") error: RuntimeException,
            ) {
                Timber.w(error, "Could not read active notifications")
                false
            }

        override fun cancelSuccessNotification() {
            manager.cancel(NOTIFICATION_TAG, NOTIFICATION_ID)
        }

        override suspend fun showSubmitted(count: SubmissionCount) {
            try {
                NotificationChannels.ensureCreated(context)
                val localized = languageContext()
                manager.notify(NOTIFICATION_TAG, NOTIFICATION_ID, build(localized, count))
            } catch (error: SecurityException) {
                Timber.w(error, "Notification permission revoked before posting")
            }
        }

        private fun build(
            localized: Context,
            count: SubmissionCount,
        ): android.app.Notification {
            val single = count == SubmissionCount.Single
            val title = localized.getString(if (single) SINGLE_TITLE else MULTIPLE_TITLE)
            val body = localized.getString(if (single) SINGLE_BODY else MULTIPLE_BODY)
            return NotificationCompat
                .Builder(context, NotificationChannels.SUBMISSIONS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_govuk_crown)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(openAppIntent())
                .build()
        }

        private fun openAppIntent(): PendingIntent {
            val intent =
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        private suspend fun languageContext(): Context =
            try {
                localizedContext(languageRepository.language.first())
            } catch (error: IOException) {
                Timber.w(error, "Could not read app language; using default strings")
                context
            }

        private fun localizedContext(language: String): Context {
            val config = Configuration(context.resources.configuration)
            config.setLocale(Locale.forLanguageTag(language))
            return context.createConfigurationContext(config)
        }

        private fun hasPermission(): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

        private fun channelEnabled(): Boolean {
            val channel = manager.getNotificationChannel(NotificationChannels.SUBMISSIONS_CHANNEL_ID)
            return channel == null || channel.importance != NotificationManagerCompat.IMPORTANCE_NONE
        }

        private companion object {
            const val NOTIFICATION_TAG = "catch_record_submission"
            const val NOTIFICATION_ID = 4360
            val SINGLE_TITLE = R.string.submission_notification_single_title
            val SINGLE_BODY = R.string.submission_notification_single_body
            val MULTIPLE_TITLE = R.string.submission_notification_multiple_title
            val MULTIPLE_BODY = R.string.submission_notification_multiple_body
        }
    }
