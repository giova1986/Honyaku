package mihon.core.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope

/** Rounds a screen's corners as it leaves, so with predictive back it shrinks away like a card. */
@Composable
fun rememberRoundedExitNavEntryDecorator(): NavEntryDecorator<NavKey> {
    return remember {
        NavEntryDecorator { entry ->
            val transition = LocalNavAnimatedContentScope.current.transition
            val corner by transition.animateDp(label = "exitCorner") {
                if (it == EnterExitState.PostExit) 32.dp else 0.dp
            }
            Box(Modifier.clip(RoundedCornerShape(corner))) {
                entry.Content()
            }
        }
    }
}

/** Predictive back that shrinks the current screen over the one below, as in recent Android versions. */
fun AnimatedContentTransitionScope<Scene<NavKey>>.expressivePredictivePopTransition(): ContentTransform {
    return (fadeIn(initialAlpha = 0.6f) togetherWith (scaleOut(targetScale = 0.85f) + fadeOut()))
        .apply { targetContentZIndex = -1f }
}
