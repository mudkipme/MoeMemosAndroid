package me.mudkip.moememos.ui.page.memos

import android.net.Uri
import android.view.KeyEvent
import androidx.compose.material3.DrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import me.mudkip.moememos.R
import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.ui.ScreenShortcuts
import me.mudkip.moememos.ui.Shortcut
import me.mudkip.moememos.ui.page.common.LocalRootNavController
import me.mudkip.moememos.ui.page.common.MemosNavHost
import me.mudkip.moememos.ui.page.common.RouteName
import me.mudkip.moememos.viewmodel.LocalUserState

@Composable
fun MemosNavigation(
    drawerState: DrawerState? = null,
    navController: NavHostController
) {
    val userStateViewModel = LocalUserState.current
    val currentAccount by userStateViewModel.currentAccount.collectAsStateWithLifecycle()
    val hasExplore = currentAccount !is Account.Local

    MemosNavHost(
        navController = navController,
        startDestination = RouteName.MEMOS
    ) {
        composable(
            RouteName.MEMOS,
        ) {
            MemosHomePage(
                drawerState = drawerState,
                navController = navController,
            )
        }

        composable(
            RouteName.ARCHIVED
        ) {
            MemoBrowserShortcuts(navController)
            ArchivedMemoPage(
                drawerState = drawerState
            )
        }

        composable(
            "${RouteName.TAG}/{tag}"
        ) { entry ->
            TagMemoPage(
                drawerState = drawerState,
                tag = entry.arguments?.getString("tag")?.let(Uri::decode) ?: "",
                navController = navController
            )
        }

        composable(
            RouteName.EXPLORE
        ) {
            if (hasExplore) {
                MemoBrowserShortcuts(navController)
                ExplorePage(
                    drawerState = drawerState
                )
            } else {
                LaunchedEffect(Unit) {
                    navController.navigate(RouteName.MEMOS) {
                        popUpTo(RouteName.EXPLORE) {
                            inclusive = true
                        }
                        launchSingleTop = true
                    }
                }
            }
        }

        composable(RouteName.SEARCH) {
            SearchPage(navController = navController)
        }
    }
}

@Composable
internal fun MemoBrowserShortcuts(
    navController: NavHostController,
    onSearch: () -> Unit = { navController.navigate(RouteName.SEARCH) },
) {
    val rootNavController = LocalRootNavController.current
    ScreenShortcuts(
        Shortcut(KeyEvent.KEYCODE_N, R.string.new_memo) { rootNavController.navigate(RouteName.INPUT) },
        Shortcut(KeyEvent.KEYCODE_F, R.string.search, action = onSearch),
    )
}
