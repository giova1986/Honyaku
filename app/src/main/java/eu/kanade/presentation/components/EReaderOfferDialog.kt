package eu.kanade.presentation.components

import android.app.Activity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import eu.kanade.domain.ui.EReaderMode
import mihon.app.di.appGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** Offers the e-reader mode once on a device known to have an e-ink screen. */
@Composable
fun EReaderOfferDialog() {
    if (!EReaderMode.isEInkDevice) return
    val context = LocalContext.current
    val graph = remember { context.appGraph }
    val offered by graph.uiPreferences.eReaderModeOffered.collectAsState()
    if (offered) return

    AlertDialog(
        onDismissRequest = { graph.uiPreferences.eReaderModeOffered.set(true) },
        title = { Text(stringResource(MR.strings.ereader_offer_title)) },
        text = { Text(stringResource(MR.strings.ereader_offer_text)) },
        confirmButton = {
            TextButton(
                onClick = {
                    EReaderMode.set(
                        enabled = true,
                        ui = graph.uiPreferences,
                        reader = graph.readerPreferences,
                        library = graph.libraryPreferences,
                        download = graph.downloadPreferences,
                    )
                    // The theme is read when an activity starts
                    (context as? Activity)?.let { ActivityCompat.recreate(it) }
                },
            ) {
                Text(stringResource(MR.strings.ereader_offer_enable))
            }
        },
        dismissButton = {
            TextButton(onClick = { graph.uiPreferences.eReaderModeOffered.set(true) }) {
                Text(stringResource(MR.strings.action_not_now))
            }
        },
    )
}
