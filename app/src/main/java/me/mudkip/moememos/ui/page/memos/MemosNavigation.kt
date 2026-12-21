package me.mudkip.moememos.ui.page.memos

import android.view.KeyEvent
import androidx.compose.material3.DrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import me.mudkip.moememos.R
import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.ui.ScreenShortcuts
import me.mudkip.moememos.ui.Shortcut
import me.mudkip.moememos.ui.page.common.AppRoute
import me.mudkip.moememos.ui.page.common.LocalRootNavBackStack
import me.mudkip.moememos.ui.page.common.MemosNavDisplay
import me.mudkip.moememos.viewmodel.LocalUserState

@Composable
fun MemosNavigation(
    drawerState: DrawerState? = null,
    backStack: NavBackStack<NavKey>
) {
    val userStateViewModel = LocalUserState.current
    val currentAccount by userStateViewModel.currentAccount.collectAsStateWithLifecycle()
    val hasExplore = currentAccount !is Account.Local

    MemosNavDisplay(
        backStack = backStack,
        entryProvider = entryProvider {
            entry<AppRoute.Memos> {
                MemosHomePage(
                    drawerState = drawerState,
                    backStack = backStack,
                )
            }

            entry<AppRoute.Archived> {
                MemoBrowserShortcuts(backStack)
                ArchivedMemoPage(
                    drawerState = drawerState
                )
            }

            entry<AppRoute.Tag> { route ->
                TagMemoPage(
                    drawerState = drawerState,
                    tag = route.tag,
                    backStack = backStack
                )
            }

            entry<AppRoute.Explore> {
                if (hasExplore) {
                    MemoBrowserShortcuts(backStack)
                    ExplorePage(
                        drawerState = drawerState
                    )
                } else {
                    LaunchedEffect(Unit) {
                        backStack.removeAll { it == AppRoute.Explore }
                        if (backStack.isEmpty()) {
                            backStack.add(AppRoute.Memos)
                        }
                    }
                }
            }

            entry<AppRoute.Search> {
                SearchPage(backStack = backStack)
            }
        }
    )
}

@Composable
internal fun MemoBrowserShortcuts(
    backStack: NavBackStack<NavKey>,
    onSearch: () -> Unit = { backStack.add(AppRoute.Search) },
) {
    val rootBackStack = LocalRootNavBackStack.current
    ScreenShortcuts(
        Shortcut(KeyEvent.KEYCODE_N, R.string.new_memo) { rootBackStack.add(AppRoute.Input) },
        Shortcut(KeyEvent.KEYCODE_F, R.string.search, action = onSearch),
    )
}
