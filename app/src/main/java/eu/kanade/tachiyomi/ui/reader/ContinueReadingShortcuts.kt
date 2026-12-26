package eu.kanade.tachiyomi.ui.reader

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.size.Scale
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.dpToPx
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR

/**
 * The app icon's long-press menu offers to go on with the series read last, at the chapter left off, with the
 * series' cover as icon.
 */
object ContinueReadingShortcuts {

    suspend fun push(context: Context, manga: Manga, chapterId: Long) {
        // Back from the reader goes to the series, as when it's opened in the app
        val series = Intent(context, MainActivity::class.java).apply {
            action = Constants.SHORTCUT_MANGA
            putExtra(Constants.MANGA_EXTRA, manga.id)
        }
        // Long extras only: a shortcut's intent is kept in a PersistableBundle
        val reader = Intent(context, ReaderActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra("manga", manga.id)
            putExtra("chapter", chapterId)
        }
        val shortcut = ShortcutInfoCompat.Builder(context, "$ID_PREFIX${manga.id}")
            .setShortLabel(manga.title.take(SHORT_LABEL_LENGTH))
            .setLongLabel(context.stringResource(MR.strings.shortcut_continue_reading, manga.title))
            .setIcon(cover(context, manga) ?: IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntents(arrayOf(series, reader))
            .setRank(0)
            .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
        val older = ShortcutManagerCompat.getDynamicShortcuts(context)
            .filter { it.id.startsWith(ID_PREFIX) }
            .sortedBy { it.rank }
            .drop(MAX_SHORTCUTS)
            .map { it.id }
        if (older.isNotEmpty()) ShortcutManagerCompat.removeDynamicShortcuts(context, older)
    }

    /** Takes the series' shortcut away, such as for an 18+ series while those are hidden. */
    fun remove(context: Context, mangaId: Long) {
        ShortcutManagerCompat.removeDynamicShortcuts(context, listOf("$ID_PREFIX$mangaId"))
    }

    /** The cover cut square to fill an adaptive icon, whose mask shows its middle. */
    private suspend fun cover(context: Context, manga: Manga): IconCompat? {
        val size = ADAPTIVE_ICON_DP.dpToPx
        val request = ImageRequest.Builder(context)
            .data(manga.asMangaCover())
            .size(size, size)
            .scale(Scale.FILL)
            .build()
        val drawable = context.imageLoader.execute(request).image?.asDrawable(context.resources) ?: return null
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val image = drawable.toBitmap()
        val scale = maxOf(size.toFloat() / image.width, size.toFloat() / image.height)
        canvas.translate((size - image.width * scale) / 2, (size - image.height * scale) / 2)
        canvas.scale(scale, scale)
        canvas.drawBitmap(image, 0f, 0f, null)
        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }

    private const val ID_PREFIX = "continue_"

    /** Launchers show only a handful of shortcuts, with the app's own four. */
    private const val MAX_SHORTCUTS = 2

    private const val SHORT_LABEL_LENGTH = 25

    private const val ADAPTIVE_ICON_DP = 108
}
