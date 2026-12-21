package me.mudkip.moememos.ui.page.common

import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEvent
import me.mudkip.moememos.ext.popBackStack

/** Shared page motion for both the root stack and the drawer's nested stack. */
@Composable
internal fun MemosNavDisplay(
    backStack: NavBackStack<NavKey>,
    modifier: Modifier = Modifier,
    entryProvider: (NavKey) -> NavEntry<NavKey>,
) {
    NavDisplay(
        backStack = backStack,
        onBack = { backStack.popBackStack() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surface),
        transitionSpec = {
            ContentTransform(
                targetContentEnter = slideIntoContainer(
                    SlideDirection.Start,
                    tween(300, easing = FastOutSlowInEasing),
                ),
                initialContentExit = slideOutOfContainer(
                    SlideDirection.Start,
                    tween(300, easing = FastOutSlowInEasing),
                    targetOffset = { it / 4 },
                ),
                targetContentZIndex = 1f,
            )
        },
        popTransitionSpec = {
            ContentTransform(
                targetContentEnter = slideIntoContainer(
                    SlideDirection.End,
                    tween(300, easing = FastOutSlowInEasing),
                    initialOffset = { it / 4 },
                ),
                initialContentExit = slideOutOfContainer(
                    SlideDirection.End,
                    tween(300, easing = FastOutSlowInEasing),
                ),
                targetContentZIndex = -1f,
            )
        },
        predictivePopTransitionSpec = { edge ->
            val direction = if (edge == NavigationEvent.EDGE_RIGHT) {
                SlideDirection.Left
            } else {
                SlideDirection.Right
            }
            ContentTransform(
                targetContentEnter = slideIntoContainer(
                    direction,
                    tween(300, easing = LinearEasing),
                    initialOffset = { it / 4 },
                ),
                initialContentExit = slideOutOfContainer(
                    direction,
                    tween(300, easing = LinearEasing),
                ),
                targetContentZIndex = -1f,
            )
        },
        entryProvider = entryProvider,
    )
}
