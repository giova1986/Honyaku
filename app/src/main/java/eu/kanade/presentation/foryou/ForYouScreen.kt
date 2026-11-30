package eu.kanade.presentation.foryou

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.ui.foryou.ForYouViewModel
import kotlinx.coroutines.delay
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Explore
import mihon.icons.materialsymbols.rounded.Info
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.roundedfilled.CheckCircle
import mihon.icons.materialsymbols.roundedfilled.PlayArrow
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.collectAsState
import kotlin.time.Duration.Companion.seconds
import tachiyomi.domain.manga.model.MangaCover as DomainMangaCover

@Composable
fun ForYouScreen(
    state: ForYouViewModel.State,
    translatedMangaIds: Set<Long>,
    isAdultContentShown: Boolean,
    onToggleAdultContent: () -> Unit,
    onContinue: (HistoryWithRelations) -> Unit,
    onOpenManga: (Long) -> Unit,
    onOpenChapter: (mangaId: Long, chapterId: Long) -> Unit,
    onSearch: () -> Unit,
    onDownloads: () -> Unit,
    onSeeHistory: () -> Unit,
    onSeeUpdates: () -> Unit,
    onBrowse: () -> Unit,
) {
    when {
        state.isLoading -> LoadingScreen()
        state.isEmpty -> EmptyScreen(
            stringRes = MR.strings.home_empty,
            actions = listOf(
                EmptyScreenAction(MR.strings.browse, MaterialSymbols.Rounded.Explore, onBrowse),
            ),
        )
        else -> Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (state.heroes.isNotEmpty()) {
                    item(key = "hero") {
                        HeroPager(
                            heroes = state.heroes,
                            genres = state.heroGenres,
                            translatedMangaIds = translatedMangaIds,
                            onContinue = onContinue,
                            onDetails = onOpenManga,
                        )
                    }
                }
                rail(
                    key = "continue",
                    title = { stringResource(MR.strings.label_continue_reading) },
                    entries = state.continueReading,
                    itemKey = { it.mangaId },
                    onSeeAll = onSeeHistory,
                ) { recent ->
                    CoverCard(
                        cover = recent.coverData,
                        title = recent.title,
                        subtitle = if (recent.chapterNumber >= 0) {
                            stringResource(MR.strings.display_mode_chapter, formatChapterNumber(recent.chapterNumber))
                        } else {
                            null
                        },
                        width = 132,
                        onClick = { onContinue(recent) },
                    ) {
                        PlayOverlay()
                        if (recent.mangaId in translatedMangaIds) TranslatedTag(Modifier.align(Alignment.TopEnd))
                    }
                }
                rail(
                    key = "new",
                    title = { stringResource(MR.strings.label_new_chapters_for_you) },
                    entries = state.newChapters,
                    itemKey = { it.oldest.mangaId },
                    onSeeAll = onSeeUpdates,
                ) { new ->
                    CoverCard(
                        cover = new.oldest.coverData,
                        title = new.oldest.mangaTitle,
                        subtitle = new.oldest.chapterName,
                        width = 108,
                        onClick = { onOpenChapter(new.oldest.mangaId, new.oldest.chapterId) },
                    ) {
                        CountTag(count = new.count, modifier = Modifier.align(Alignment.TopStart))
                    }
                }
                rail(
                    key = "offline",
                    title = { stringResource(MR.strings.label_ready_offline) },
                    entries = state.readyOffline,
                    itemKey = { it.id },
                ) { manga ->
                    MangaCard(manga = manga, onClick = { onOpenManga(manga.id) }) {
                        Icon(
                            imageVector = MaterialSymbols.RoundedFilled.CheckCircle,
                            contentDescription = stringResource(MR.strings.label_downloaded),
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .background(MaterialTheme.colorScheme.background, CircleShape),
                        )
                    }
                }
                rail(
                    key = "not_started",
                    title = { stringResource(MR.strings.label_not_started) },
                    entries = state.notStarted,
                    itemKey = { it.id },
                ) { manga ->
                    MangaCard(manga = manga, onClick = { onOpenManga(manga.id) })
                }
            }
            TopActions(
                isAdultContentShown = isAdultContentShown,
                onToggleAdultContent = onToggleAdultContent,
                onSearch = onSearch,
                onDownloads = onDownloads,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

@Composable
private fun TopActions(
    isAdultContentShown: Boolean,
    onToggleAdultContent: () -> Unit,
    onSearch: () -> Unit,
    onDownloads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 4.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(MR.strings.app_name),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onToggleAdultContent) {
            Icon(
                imageVector = if (isAdultContentShown) {
                    MaterialSymbols.RoundedFilled.Visibility
                } else {
                    MaterialSymbols.RoundedFilled.VisibilityOff
                },
                contentDescription = if (isAdultContentShown) {
                    stringResource(MR.strings.action_hide_adult_content)
                } else {
                    stringResource(MR.strings.action_show_adult_content)
                },
                tint = Color.White,
            )
        }
        IconButton(onClick = onSearch) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Search,
                contentDescription = stringResource(MR.strings.action_global_search),
                tint = Color.White,
            )
        }
        IconButton(onClick = onDownloads) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Download,
                contentDescription = stringResource(MR.strings.label_download_queue),
                tint = Color.White,
            )
        }
    }
}

/** The series read last, full width and swipeable, so reading resumes with one tap. */
@Composable
private fun HeroPager(
    heroes: List<HistoryWithRelations>,
    genres: Map<Long, List<String>>,
    translatedMangaIds: Set<Long>,
    onContinue: (HistoryWithRelations) -> Unit,
    onDetails: (Long) -> Unit,
) {
    val pagerState = rememberPagerState { heroes.size }
    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
    val context = LocalContext.current
    // Moving pictures leave ghosts on an e-ink screen
    val eReaderMode by remember { context.appGraph.uiPreferences.eReaderMode }.collectAsState()
    LaunchedEffect(pagerState, heroes.size, isDragged, eReaderMode) {
        if (heroes.size < 2 || isDragged || eReaderMode) return@LaunchedEffect
        while (true) {
            delay(HERO_AUTO_SCROLL)
            pagerState.animateScrollToPage((pagerState.currentPage + 1) % heroes.size)
        }
    }
    Box {
        HorizontalPager(state = pagerState, key = { heroes[it].mangaId }) { page ->
            val hero = heroes[page]
            HeroBanner(
                hero = hero,
                genres = genres[hero.mangaId].orEmpty(),
                isTranslated = hero.mangaId in translatedMangaIds,
                onContinue = { onContinue(hero) },
                onDetails = { onDetails(hero.mangaId) },
            )
        }
        if (heroes.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                repeat(heroes.size) { index ->
                    val selected = index == pagerState.currentPage
                    Box(
                        modifier = Modifier
                            .size(width = if (selected) 18.dp else 6.dp, height = 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                },
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroBanner(
    hero: HistoryWithRelations,
    genres: List<String>,
    isTranslated: Boolean,
    onContinue: () -> Unit,
    onDetails: () -> Unit,
) {
    val background = MaterialTheme.colorScheme.background
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(540.dp),
    ) {
        AsyncImage(
            model = hero.coverData,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.2f to Color.Transparent,
                        0.55f to Color.Transparent,
                        0.8f to background.copy(alpha = 0.9f),
                        1f to background,
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = hero.title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (genres.isNotEmpty()) {
                    Text(
                        text = genres.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isTranslated) TranslatedTag()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onContinue,
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Icon(imageVector = MaterialSymbols.RoundedFilled.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (hero.chapterNumber >= 0) {
                            stringResource(MR.strings.action_continue_chapter, formatChapterNumber(hero.chapterNumber))
                        } else {
                            stringResource(MR.strings.action_resume)
                        },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = onDetails,
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Icon(imageVector = MaterialSymbols.Rounded.Info, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(MR.strings.action_series_details), maxLines = 1)
                }
            }
        }
    }
}

private fun <T> LazyListScope.rail(
    key: String,
    title: @Composable () -> String,
    entries: List<T>,
    itemKey: (T) -> Any,
    onSeeAll: (() -> Unit)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    if (entries.isEmpty()) return
    item(key = key) {
        Column(modifier = Modifier.padding(top = 16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (onSeeAll != null) {
                    TextButton(onClick = onSeeAll) {
                        Text(text = stringResource(MR.strings.action_see_all))
                    }
                }
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items = entries, key = itemKey) { itemContent(it) }
            }
        }
    }
}

@Composable
private fun MangaCard(
    manga: Manga,
    onClick: () -> Unit,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    CoverCard(
        cover = manga.asMangaCover(),
        title = manga.title,
        subtitle = null,
        width = 108,
        onClick = onClick,
        overlay = overlay,
    )
}

@Composable
private fun CoverCard(
    cover: DomainMangaCover,
    title: String,
    subtitle: String?,
    width: Int,
    onClick: () -> Unit,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    Column(
        modifier = Modifier
            .width(width.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick),
    ) {
        Box {
            MangaCover.Book(
                data = cover,
                shape = MaterialTheme.shapes.small,
                contentDescription = title,
            )
            overlay()
        }
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BoxScope.PlayOverlay() {
    Box(
        modifier = Modifier
            .align(Alignment.Center)
            .size(44.dp)
            .background(Color.Black.copy(alpha = 0.5f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = MaterialSymbols.RoundedFilled.PlayArrow,
            contentDescription = null,
            tint = Color.White,
        )
    }
}

@Composable
private fun CountTag(count: Int, modifier: Modifier = Modifier) {
    Text(
        text = "+$count",
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.ExtraBold,
        color = MaterialTheme.colorScheme.onPrimary,
        modifier = modifier
            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(bottomEnd = 6.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

@Composable
private fun TranslatedTag(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(MR.strings.label_translated),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onPrimary,
        modifier = modifier
            .padding(4.dp)
            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

private val HERO_AUTO_SCROLL = 6.seconds
