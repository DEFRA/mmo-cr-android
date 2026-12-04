package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.common.design.GdsInsetText
import uk.gov.defra.mmocatchrecord.common.design.SecondaryActionButton
import uk.gov.defra.mmocatchrecord.common.design.Spacing

object NotificationPermissionPromptTestTags {
    const val RATIONALE = "notification_permission_rationale"
    const val ACTION = "notification_permission_action"
}

/**
 * Asks once, in context, for POST_NOTIFICATIONS on API 33+; rationale only when Android requires it.
 * A denial is a no-op (ADR 0030); [sdkInt] and the permission lambdas are injectable for tests.
 */
@Suppress("FunctionNaming")
@Composable
fun NotificationPermissionPrompt(
    modifier: Modifier = Modifier,
    sdkInt: Int = Build.VERSION.SDK_INT,
    isGranted: (Context) -> Boolean = ::permissionGranted,
    shouldShowRationale: (Context) -> Boolean = ::rationaleRequired,
) {
    if (sdkInt < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    var granted by remember { mutableStateOf(isGranted(context)) }
    LifecycleResumeEffect(Unit) {
        granted = isGranted(context)
        onPauseOrDispose {}
    }
    if (granted) return
    var requested by rememberSaveable { mutableStateOf(false) }
    var showRationale by rememberSaveable { mutableStateOf(shouldShowRationale(context)) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { result ->
            showRationale = false
            if (result) granted = true
        }
    LaunchedEffect(Unit) {
        if (!requested && !showRationale) {
            requested = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    if (showRationale) {
        NotificationPermissionPromptContent(
            onTurnOn = { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) },
            modifier = modifier,
        )
    }
}

/** Stateless rationale: GOV.UK inset text plus a secondary "Turn on notifications" button. */
@Suppress("FunctionNaming")
@Composable
fun NotificationPermissionPromptContent(
    onTurnOn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        GdsInsetText(modifier = Modifier.testTag(NotificationPermissionPromptTestTags.RATIONALE)) {
            Text(
                text = stringResource(R.string.notification_permission_rationale),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        SecondaryActionButton(
            text = stringResource(R.string.notification_permission_action),
            onClick = onTurnOn,
            modifier = Modifier.testTag(NotificationPermissionPromptTestTags.ACTION),
        )
    }
}

private fun permissionGranted(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

private fun rationaleRequired(context: Context): Boolean {
    val activity = context.findActivity() ?: return false
    return ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
