package mihon.core.navigation

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope

/** The scope screens share elements in while the app's [NavigatorDisplay] moves between them, if any. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

/**
 * The enter/exit scope of the top-level screen around this content. Kept apart from [LocalNavAnimatedContentScope]
 * because nested navigators, like the home tabs, replace that one with their own idle scope.
 */
val LocalSharedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

@Composable
internal fun rememberSharedVisibilityNavEntryDecorator(): NavEntryDecorator<NavKey> {
    return remember {
        NavEntryDecorator { entry ->
            CompositionLocalProvider(LocalSharedVisibilityScope provides LocalNavAnimatedContentScope.current) {
                entry.Content()
            }
        }
    }
}

/** Lets the cover of the series [mangaId] grow into, or shrink back from, the series screen's cover. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedCover(mangaId: Long): Modifier {
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val visibilityScope = LocalSharedVisibilityScope.current ?: return this
    return with(sharedScope) {
        this@sharedCover.sharedElement(
            sharedContentState = rememberSharedContentState(key = "cover-$mangaId"),
            animatedVisibilityScope = visibilityScope,
        )
    }
}
