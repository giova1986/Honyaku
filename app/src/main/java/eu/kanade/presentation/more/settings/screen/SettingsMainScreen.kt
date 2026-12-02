package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.navigation3.runtime.NavKey
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.more.settings.screen.about.getVersionName
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import kotlinx.serialization.Serializable
import mihon.core.navigation.AboutRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.Navigator
import mihon.core.navigation.SettingsSearchRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.automirroredrounded.ChromeReaderMode
import mihon.icons.materialsymbols.rounded.Code
import mihon.icons.materialsymbols.rounded.CollectionsBookmark
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Explore
import mihon.icons.materialsymbols.rounded.Info
import mihon.icons.materialsymbols.rounded.LocalLibrary
import mihon.icons.materialsymbols.rounded.Palette
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.Security
import mihon.icons.materialsymbols.rounded.Storage
import mihon.icons.materialsymbols.rounded.Sync
import mihon.icons.materialsymbols.rounded.Translate
import mihon.presentation.core.util.isTabletUi
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.segmentedItem
import tachiyomi.presentation.core.i18n.stringResource

@Serializable
data object SettingsMainScreen : NavKey {

    @Composable
    private fun getPalerSurface(): Color {
        val surface = MaterialTheme.colorScheme.surface
        val dark = isSystemInDarkTheme()
        return remember(surface, dark) {
            val arr = FloatArray(3)
            ColorUtils.colorToHSL(surface.toArgb(), arr)
            arr[2] = if (dark) {
                arr[2] - 0.05f
            } else {
                arr[2] + 0.02f
            }.coerceIn(0f, 1f)
            Color.hsl(arr[0], arr[1], arr[2])
        }
    }

    @Composable
    fun Content() {
        val navigator = LocalNavigator.current
        val twoPane = isTabletUi()
        val containerColor = if (twoPane) getPalerSurface() else MaterialTheme.colorScheme.surface
        val topBarState = rememberTopAppBarState()

        Scaffold(
            topBarScrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topBarState),
            topBar = { scrollBehavior ->
                LargeFlexibleTopAppBar(
                    title = { Text(stringResource(MR.strings.label_settings)) },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                navigator.popTo { it == SettingsMainScreen }
                                navigator.pop()
                            },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.AutoMirroredRounded.ArrowBack,
                                contentDescription = stringResource(MR.strings.action_bar_up_description),
                            )
                        }
                    },
                    actions = {
                        AppBarActions(
                            listOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_search),
                                    icon = MaterialSymbols.Rounded.Search,
                                    onClick = { navigator.navigate(SettingsSearchRoute, twoPane) },
                                ),
                            ),
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = containerColor,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    scrollBehavior = scrollBehavior,
                )
            },
            containerColor = containerColor,
            content = { contentPadding ->
                val state = rememberLazyListState()
                val indexSelected = if (twoPane) {
                    val detail = navigator.routes.takeLastWhile { it != SettingsMainScreen }.firstOrNull()
                    items.indexOfFirst { it.screen == detail }
                        .takeIf { it > -1 } // Don't trigger if route for right side hasn't been added yet
                        ?.also {
                            LaunchedEffect(Unit) {
                                // A caption sits before every group
                                state.animateScrollToItem(it + 1 + groups.indexOfFirst { group -> items[it] in group })
                                if (it > 0) {
                                    // Lift scroll
                                    topBarState.contentOffset = topBarState.heightOffsetLimit
                                }
                            }
                        }
                } else {
                    null
                }

                LazyColumn(
                    state = state,
                    contentPadding = contentPadding,
                ) {
                    groups.forEachIndexed { groupIndex, group ->
                        item {
                            Text(
                                text = stringResource(groupCaptions[groupIndex]),
                                modifier = Modifier.padding(
                                    start = 32.dp,
                                    end = 32.dp,
                                    top = if (groupIndex == 0) 4.dp else 20.dp,
                                    bottom = 8.dp,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        itemsIndexed(
                            items = group,
                            key = { _, item -> item.hashCode() },
                        ) { index, item ->
                            val selected = indexSelected == items.indexOf(item)
                            val containerColor = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            }
                            TextPreferenceWidget(
                                modifier = Modifier.segmentedItem(index, group.size, containerColor),
                                title = stringResource(item.titleRes),
                                subtitle = item.formatSubtitle(),
                                icon = item.icon,
                                iconContainerColor = item.tone.container(),
                                iconContainerShape = item.tone.shape(),
                                iconTint = item.tone.content(),
                                onPreferenceClick = { navigator.navigate(item.screen, twoPane) },
                            )
                        }
                    }
                }
            },
        )
    }

    private fun Navigator.navigate(screen: NavKey, twoPane: Boolean) {
        if (twoPane) popTo { it == SettingsMainScreen }
        push(screen)
    }

    private data class Item(
        val titleRes: StringResource,
        val subtitleRes: StringResource? = null,
        val formatSubtitle: @Composable () -> String? = { subtitleRes?.let { stringResource(it) } },
        val icon: ImageVector,
        val screen: NavKey,
        val tone: Tone = Tone.Primary,
    )

    /** Colour and shape family of an item's icon, so related settings read as one group. */
    private enum class Tone {
        Primary,
        Secondary,
        Tertiary,
        Neutral,
        ;

        @Composable
        fun shape(): Shape = when (this) {
            Primary -> MaterialShapes.Clover4Leaf
            Secondary -> MaterialShapes.Flower
            Tertiary -> MaterialShapes.Cookie9Sided
            Neutral -> MaterialShapes.Sunny
        }.toShape()

        @Composable
        fun container(): Color = when (this) {
            Primary -> MaterialTheme.colorScheme.primaryContainer
            Secondary -> MaterialTheme.colorScheme.secondaryContainer
            Tertiary -> MaterialTheme.colorScheme.tertiaryContainer
            Neutral -> MaterialTheme.colorScheme.surfaceContainerHighest
        }

        @Composable
        fun content(): Color = when (this) {
            Primary -> MaterialTheme.colorScheme.onPrimaryContainer
            Secondary -> MaterialTheme.colorScheme.onSecondaryContainer
            Tertiary -> MaterialTheme.colorScheme.onTertiaryContainer
            Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    private val groups = listOf(
        listOf(
            Item(
                titleRes = MR.strings.pref_category_translation,
                subtitleRes = MR.strings.pref_translation_summary,
                icon = MaterialSymbols.Rounded.Translate,
                screen = SettingsTranslationScreen,
                tone = Tone.Tertiary,
            ),
            Item(
                titleRes = MR.strings.pref_category_ereader,
                subtitleRes = MR.strings.pref_ereader_summary,
                icon = MaterialSymbols.Rounded.LocalLibrary,
                screen = SettingsEReaderScreen,
                tone = Tone.Tertiary,
            ),
        ),
        listOf(
            Item(
                titleRes = MR.strings.pref_category_appearance,
                subtitleRes = MR.strings.pref_appearance_summary,
                icon = MaterialSymbols.Rounded.Palette,
                screen = SettingsAppearanceScreen,
            ),
            Item(
                titleRes = MR.strings.pref_category_library,
                subtitleRes = MR.strings.pref_library_summary,
                icon = MaterialSymbols.Rounded.CollectionsBookmark,
                screen = SettingsLibraryScreen,
            ),
            Item(
                titleRes = MR.strings.pref_category_reader,
                subtitleRes = MR.strings.pref_reader_summary,
                icon = MaterialSymbols.AutoMirroredRounded.ChromeReaderMode,
                screen = SettingsReaderScreen,
            ),
        ),
        listOf(
            Item(
                titleRes = MR.strings.pref_category_downloads,
                subtitleRes = MR.strings.pref_downloads_summary,
                icon = MaterialSymbols.Rounded.Download,
                screen = SettingsDownloadScreen,
                tone = Tone.Secondary,
            ),
            Item(
                titleRes = MR.strings.pref_category_tracking,
                subtitleRes = MR.strings.pref_tracking_summary,
                icon = MaterialSymbols.Rounded.Sync,
                screen = SettingsTrackingScreen,
                tone = Tone.Secondary,
            ),
            Item(
                titleRes = MR.strings.browse,
                subtitleRes = MR.strings.pref_browse_summary,
                icon = MaterialSymbols.Rounded.Explore,
                screen = SettingsBrowseScreen,
                tone = Tone.Secondary,
            ),
        ),
        listOf(
            Item(
                titleRes = MR.strings.label_data_storage,
                subtitleRes = MR.strings.pref_backup_summary,
                icon = MaterialSymbols.Rounded.Storage,
                screen = SettingsDataScreen,
                tone = Tone.Neutral,
            ),
            Item(
                titleRes = MR.strings.pref_category_security,
                subtitleRes = MR.strings.pref_security_summary,
                icon = MaterialSymbols.Rounded.Security,
                screen = SettingsSecurityScreen,
                tone = Tone.Neutral,
            ),
            Item(
                titleRes = MR.strings.pref_category_advanced,
                subtitleRes = MR.strings.pref_advanced_summary,
                icon = MaterialSymbols.Rounded.Code,
                screen = SettingsAdvancedScreen,
                tone = Tone.Neutral,
            ),
            Item(
                titleRes = MR.strings.pref_category_about,
                formatSubtitle = {
                    "${stringResource(MR.strings.app_name)} ${getVersionName(buildTime = null)}"
                },
                icon = MaterialSymbols.Rounded.Info,
                screen = AboutRoute,
                tone = Tone.Neutral,
            ),
        ),
    )

    private val groupCaptions = listOf(
        MR.strings.pref_group_featured,
        MR.strings.pref_group_reading,
        MR.strings.pref_group_content,
        MR.strings.pref_group_system,
    )

    private val items = groups.flatten()
}

/**
 * Opens settings at [screen], or at the main screen if null. In two panes, reuses open settings as the list pane and
 * shows Appearance when no [screen] is given.
 */
fun Navigator.openSettings(screen: NavKey? = null, twoPane: Boolean) {
    if (!twoPane) {
        push(screen ?: SettingsMainScreen)
        return
    }
    if (!popTo { it == SettingsMainScreen }) push(SettingsMainScreen)
    push(screen ?: SettingsAppearanceScreen)
}
