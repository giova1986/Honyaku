package eu.kanade.tachiyomi.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Scale
import coil3.transform.RoundedCornersTransformation
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.dpToPx
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import logcat.LogPriority
import mihon.app.di.appGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.i18n.MR
import tachiyomi.presentation.widget.components.LockedWidget

/**
 * Home screen widget with the series read last, as many as fit, each opening its reader at the chapter left off. In
 * the wallpaper's colours (Material You) from Android 12.
 */
class ContinueReadingWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Exact

    private class Item(val history: HistoryWithRelations, val cover: Bitmap?)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val graph = context.appGraph
        val locked = graph.securityPreferences.useAuthenticator.get()
        val items = if (locked) emptyList() else recent(context)
        provideContent {
            GlanceTheme {
                val modifier = GlanceModifier
                    .fillMaxSize()
                    .background(GlanceTheme.colors.widgetBackground)
                    .appWidgetBackground()
                    .cornerRadius(BACKGROUND_RADIUS)
                    .padding(12.dp)
                when {
                    locked -> LockedWidget(foreground = GlanceTheme.colors.onSurface, modifier = modifier)
                    items.isEmpty() -> Box(modifier = modifier, contentAlignment = Alignment.Center) {
                        Text(
                            text = context.stringResource(MR.strings.information_no_recent_manga),
                            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant),
                        )
                    }
                    else -> Column(modifier = modifier) {
                        Text(
                            text = context.stringResource(MR.strings.continue_reading_widget_title),
                            style = TextStyle(
                                color = GlanceTheme.colors.primary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                        )
                        val rows = ((LocalSize.current.height.value - HEADER_HEIGHT) / ROW_HEIGHT)
                            .toInt()
                            .coerceIn(1, MAX_ROWS)
                        items.take(rows).forEach { SeriesRow(it) }
                    }
                }
            }
        }
    }

    @Composable
    private fun SeriesRow(item: Item) {
        val context = LocalContext.current
        val history = item.history
        val intent = Intent(context, ReaderActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra("manga", history.mangaId)
            putExtra("chapter", history.chapterId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            // Tells the rows' pending intents apart: https://issuetracker.google.com/issues/238793260
            addCategory(history.mangaId.toString())
        }
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .cornerRadius(ROW_RADIUS)
                .background(GlanceTheme.colors.secondaryContainer)
                .clickable(actionStartActivity(intent))
                .padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val cover = item.cover
            Image(
                provider = if (cover != null) {
                    ImageProvider(cover)
                } else {
                    ImageProvider(tachiyomi.presentation.widget.R.drawable.appwidget_cover_error)
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = GlanceModifier
                    .size(COVER_WIDTH, COVER_HEIGHT)
                    .cornerRadius(COVER_RADIUS),
            )
            Spacer(modifier = GlanceModifier.width(12.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = history.title,
                    maxLines = 2,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSecondaryContainer,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = context.stringResource(
                        MR.strings.display_mode_chapter,
                        formatChapterNumber(history.chapterNumber),
                    ),
                    maxLines = 1,
                    style = TextStyle(color = GlanceTheme.colors.onSecondaryContainer, fontSize = 13.sp),
                )
            }
        }
    }

    /** The series read last, without the 18+ ones while those are hidden. */
    private suspend fun recent(context: Context): List<Item> {
        val graph = context.appGraph
        val history = graph.getHistory.subscribe("").first().distinctBy { it.mangaId }
        return graph.adultContent.hideFromMangaId(flowOf(history)) { it.mangaId }.first()
            .take(MAX_ROWS)
            .map { Item(it, cover(context, it)) }
    }

    private suspend fun cover(context: Context, history: HistoryWithRelations): Bitmap? {
        val request = ImageRequest.Builder(context)
            .data(history.coverData)
            .size(COVER_WIDTH.value.toInt().dpToPx, COVER_HEIGHT.value.toInt().dpToPx)
            .scale(Scale.FILL)
            .apply {
                // Clipped by the system from Android 12
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    transformations(RoundedCornersTransformation(COVER_RADIUS.value.toInt().dpToPx.toFloat()))
                }
            }
            .build()
        return context.imageLoader.execute(request).image?.asDrawable(context.resources)?.toBitmap()
    }

    companion object {
        private val BACKGROUND_RADIUS = 24.dp
        private val ROW_RADIUS = 16.dp
        private val COVER_RADIUS = 10.dp
        private val COVER_WIDTH = 48.dp
        private val COVER_HEIGHT = 72.dp
        private const val HEADER_HEIGHT = 40f
        private const val ROW_HEIGHT = 92f
        private const val MAX_ROWS = 4

        /** Redraws placed widgets when reading moves on, the app is locked or 18+ series are hidden. */
        fun observe(context: Context, scope: CoroutineScope) {
            val graph = context.appGraph
            combine(
                graph.getHistory.subscribe("").map { history ->
                    history.take(MAX_ROWS * 2).map { it.chapterId to it.readAt }
                },
                graph.securityPreferences.useAuthenticator.changes(),
                graph.securityPreferences.showAdultContent.changes(),
            ) { history, locked, adult -> Triple(history, locked, adult) }
                .distinctUntilChanged()
                .onEach {
                    try {
                        val manager = GlanceAppWidgetManager(context)
                        if (manager.getGlanceIds(ContinueReadingWidget::class.java).isNotEmpty()) {
                            ContinueReadingWidget().updateAll(context)
                        }
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e) { "Failed to update the continue reading widget" }
                    }
                }
                .launchIn(scope)
        }
    }
}

class ContinueReadingWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ContinueReadingWidget()
}
