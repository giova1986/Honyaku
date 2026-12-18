package eu.kanade.tachiyomi.data.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

// App state keys: a backup restored on another phone must not carry this phone's link to Drive
@Inject
@SingleIn(AppScope::class)
class SyncPreferences(
    preferenceStore: PreferenceStore,
) {

    val enabled: Preference<Boolean> = preferenceStore.getBoolean(Preference.appStateKey("drive_sync_enabled"), false)

    val lastSync: Preference<Long> = preferenceStore.getLong(Preference.appStateKey("drive_sync_last"), 0L)

    val lastError: Preference<String> = preferenceStore.getString(Preference.appStateKey("drive_sync_error"), "")

    /** Drive's modifiedTime of the library file as this phone last uploaded or restored it. */
    val lastRemoteModified: Preference<String> = preferenceStore.getString(
        Preference.appStateKey("drive_sync_remote_modified"),
        "",
    )

    /** Library entries as of the last sync, to tell which ones were removed here since. */
    val syncedLibrary: Preference<Set<String>> = preferenceStore.getStringSet(
        Preference.appStateKey("drive_sync_library"),
        emptySet(),
    )
}
