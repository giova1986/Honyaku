package eu.kanade.domain.ui

import android.os.Build
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.domain.ui.model.setAppCompatDelegateThemeMode
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences

/**
 * Settings that suit an e-ink screen, switched together: a black and white theme, no animations, paged reading turned
 * with taps on either half or the keys, a full refresh every few pages and grey pages. Turning it off brings back
 * colour and animations; how pages turn and when the library updates stay as they were set.
 */
object EReaderMode {

    private val EINK_BRANDS = listOf("onyx", "boox", "bigme", "meebook", "boyue", "likebook", "pocketbook")

    private const val REFRESH_EVERY_PAGES = 5
    private const val DOWNLOAD_AHEAD_CHAPTERS = 3

    val isEInkDevice: Boolean by lazy {
        val names = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        EINK_BRANDS.any { it in names }
    }

    fun set(
        enabled: Boolean,
        ui: UiPreferences,
        reader: ReaderPreferences,
        library: LibraryPreferences,
        download: DownloadPreferences,
    ) {
        ui.eReaderMode.set(enabled)
        ui.eReaderModeOffered.set(true)
        reader.pageTransitions.set(!enabled)
        reader.grayscale.set(enabled)
        reader.flashOnPageChange.set(enabled)
        if (!enabled) {
            ui.appTheme.set(AppTheme.DEFAULT)
            ui.themeMode.set(ThemeMode.SYSTEM)
            setAppCompatDelegateThemeMode(ThemeMode.SYSTEM)
            return
        }

        ui.appTheme.set(AppTheme.MONOCHROME)
        ui.themeMode.set(ThemeMode.LIGHT)
        ui.themeDarkAmoled.set(false)
        setAppCompatDelegateThemeMode(ThemeMode.LIGHT)

        reader.flashPageInterval.set(REFRESH_EVERY_PAGES)
        if (!ReadingMode.isPagerType(reader.defaultReadingMode.get())) {
            reader.defaultReadingMode.set(ReadingMode.RIGHT_TO_LEFT.flagValue)
        }
        reader.navigationModePager.set(ReaderPreferences.NavigationMode.RIGHT_AND_LEFT.value)
        reader.readWithVolumeKeys.set(true)

        library.autoUpdateDeviceRestrictions.set(
            setOf(LibraryPreferences.DEVICE_ONLY_ON_WIFI, LibraryPreferences.DEVICE_CHARGING),
        )
        if (download.autoDownloadWhileReading.get() == 0) {
            download.autoDownloadWhileReading.set(DOWNLOAD_AHEAD_CHAPTERS)
        }
    }
}
