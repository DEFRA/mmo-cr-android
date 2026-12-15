package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission

import android.app.Activity
import android.app.Application
import android.content.ContextWrapper
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class NotificationPermissionHelpersTests {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `permissionGranted reflects the runtime permission`() {
        shadowOf(app).denyPermissions("android.permission.POST_NOTIFICATIONS")
        assertFalse(permissionGranted(app))

        shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS")
        assertTrue(permissionGranted(app))
    }

    @Test
    fun `findActivity unwraps context wrappers and returns null without an activity`() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()

        assertSame(activity, ContextWrapper(activity).findActivity())
        assertNull(app.findActivity())
    }

    @Test
    fun `rationale is not required without an activity or before a denial`() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()

        assertFalse(rationaleRequired(app))
        assertFalse(rationaleRequired(activity))
    }
}
