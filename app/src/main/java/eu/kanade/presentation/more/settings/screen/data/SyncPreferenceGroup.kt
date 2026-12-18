package eu.kanade.presentation.more.settings.screen.data

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.Identity
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.tachiyomi.data.sync.GoogleDrive
import eu.kanade.tachiyomi.data.sync.SyncWorker
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import logcat.LogPriority
import mihon.app.di.appGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

@Composable
fun syncPreferenceGroup(): Preference.PreferenceGroup {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val preferences = remember { context.appGraph.syncPreferences }
    val enabled by preferences.enabled.collectAsState()
    val lastSync by preferences.lastSync.collectAsState()
    val lastError by preferences.lastError.collectAsState()
    val running by remember { SyncWorker.isRunningFlow(context) }.collectAsState(false)

    val onLinked = {
        preferences.enabled.set(true)
        preferences.lastError.set("")
        SyncWorker.startNow(context)
    }
    val onFailed = { e: Exception ->
        logcat(LogPriority.ERROR, e)
        context.toast(context.stringResource(MR.strings.pref_sync_link_failed, e.message.orEmpty()))
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        try {
            Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(it.data)
            onLinked()
        } catch (e: Exception) {
            onFailed(e)
        }
    }
    val link: () -> Unit = {
        scope.launch {
            try {
                val result = Identity.getAuthorizationClient(context).authorize(GoogleDrive.request).await()
                val intent = result.pendingIntent
                if (result.hasResolution() && intent != null) {
                    consent.launch(IntentSenderRequest.Builder(intent.intentSender).build())
                } else {
                    onLinked()
                }
            } catch (e: Exception) {
                onFailed(e)
            }
        }
    }

    val needsConsent = lastError == SyncWorker.NEEDS_CONSENT
    val status = when {
        running -> stringResource(MR.strings.pref_sync_running)
        needsConsent -> stringResource(MR.strings.pref_sync_needs_consent)
        lastError.isNotEmpty() -> stringResource(MR.strings.pref_sync_error, lastError)
        else -> stringResource(MR.strings.pref_sync_last, relativeTimeSpanString(lastSync))
    }

    return Preference.PreferenceGroup(
        title = stringResource(MR.strings.pref_sync_group),
        preferenceItems = listOf(
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.pref_sync_link),
                subtitle = stringResource(MR.strings.pref_sync_link_summary),
                visible = !enabled,
                onClick = link,
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.pref_sync_now),
                subtitle = status,
                visible = enabled,
                onClick = { if (needsConsent) link() else SyncWorker.startNow(context) },
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.pref_sync_unlink),
                subtitle = stringResource(MR.strings.pref_sync_unlink_summary),
                visible = enabled,
                onClick = {
                    preferences.enabled.set(false)
                    preferences.lastError.delete()
                    // Linked again later, this phone takes in everything on Drive afresh
                    preferences.lastRemoteModified.delete()
                    preferences.syncedLibrary.delete()
                },
            ),
            Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.pref_sync_info)),
        ),
    )
}
