package me.mudkip.moememos.ui.page.common

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import me.mudkip.moememos.MainActivity
import me.mudkip.moememos.data.model.ShareContent
import me.mudkip.moememos.ext.navigateToMemoEditor
import me.mudkip.moememos.ext.replaceAll
import me.mudkip.moememos.ext.string
import me.mudkip.moememos.ui.page.account.AccountPage
import me.mudkip.moememos.ui.page.account.AddAccountPage
import me.mudkip.moememos.ui.page.login.LoginPage
import me.mudkip.moememos.ui.page.memoinput.MemoInputPage
import me.mudkip.moememos.ui.page.memos.CommentsPage
import me.mudkip.moememos.ui.page.memos.MemoDetailPage
import me.mudkip.moememos.ui.page.memos.MemosPage
import me.mudkip.moememos.ui.page.memos.SearchPage
import me.mudkip.moememos.ui.page.memos.TagMemoPage
import me.mudkip.moememos.ui.page.resource.ResourceListPage
import me.mudkip.moememos.ui.page.settings.SettingsPage
import me.mudkip.moememos.ui.theme.MoeMemosTheme
import me.mudkip.moememos.ui.util.rememberLocalNetworkPermissionRequest
import me.mudkip.moememos.util.usesLocalNetwork
import me.mudkip.moememos.viewmodel.LocalMemos
import me.mudkip.moememos.viewmodel.LocalUserState

@Composable
fun Navigation() {
    val backStack = rememberAppBackStack(AppRoute.Memos)
    val userStateViewModel = LocalUserState.current
    val memosViewModel = LocalMemos.current
    val context = LocalContext.current
    val requestLocalNetworkPermission = rememberLocalNetworkPermissionRequest()

    val currentHost = userStateViewModel.host
    LaunchedEffect(currentHost) {
        if (Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) !=
                PackageManager.PERMISSION_GRANTED &&
            currentHost.isNotBlank() &&
            usesLocalNetwork(currentHost) &&
            requestLocalNetworkPermission(currentHost) &&
            currentHost == userStateViewModel.host
        ) {
            userStateViewModel.loadCurrentUser()
            memosViewModel.loadMemos()
        }
    }
    var shareContent by remember { mutableStateOf<ShareContent?>(null) }

    CompositionLocalProvider(LocalRootNavBackStack provides backStack) {
        MoeMemosTheme {
            MemosNavDisplay(
                backStack = backStack,
                entryProvider = entryProvider {
                    entry<AppRoute.Memos> {
                        MemosPage()
                    }

                    entry<AppRoute.Settings> {
                        SettingsPage(backStack = backStack)
                    }

                    entry<AppRoute.AddAccount> {
                        AddAccountPage(backStack = backStack)
                    }

                    entry<AppRoute.Login> {
                        LoginPage(backStack = backStack)
                    }

                    entry<AppRoute.Input> {
                        MemoInputPage()
                    }

                    entry<AppRoute.Share> {
                        MemoInputPage(shareContent = shareContent)
                    }

                    entry<AppRoute.Edit> { route ->
                        MemoInputPage(memoIdentifier = route.memoId)
                    }

                    entry<AppRoute.Resource> {
                        ResourceListPage(backStack = backStack)
                    }

                    entry<AppRoute.Account> { route ->
                        AccountPage(
                            backStack = backStack,
                            selectedAccountKey = route.accountKey
                        )
                    }

                    entry<AppRoute.Search> {
                        SearchPage(backStack = backStack)
                    }

                    entry<AppRoute.Tag> { route ->
                        TagMemoPage(tag = route.tag, backStack = backStack)
                    }

                    entry<AppRoute.Comments> { route ->
                        CommentsPage(memoId = route.memoId)
                    }

                    entry<AppRoute.MemoDetail> { route ->
                        MemoDetailPage(backStack = backStack, memoIdentifier = route.memoId)
                    }
                }
            )
        }
    }

    LaunchedEffect(Unit) {
        if (!userStateViewModel.hasAnyAccount()) {
            if (backStack.lastOrNull() != AppRoute.AddAccount) {
                backStack.replaceAll(AppRoute.AddAccount)
            }
            return@LaunchedEffect
        }
        userStateViewModel.loadCurrentUser()
    }

    suspend fun handleIntent(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                shareContent = ShareContent.parseIntent(intent)
                backStack.add(AppRoute.Share)
            }
            Intent.ACTION_VIEW -> {
                when (intent.getStringExtra("action")) {
                    "compose" -> backStack.add(AppRoute.Input)
                    "search" -> backStack.add(AppRoute.Search)
                }
            }
            MainActivity.ACTION_NEW_MEMO -> {
                backStack.add(AppRoute.Input)
            }
            MainActivity.ACTION_EDIT_MEMO -> {
                val memoId = intent.getStringExtra(MainActivity.EXTRA_MEMO_ID)
                if (memoId != null) {
                    memosViewModel.awaitInitialLoad()
                    if (memosViewModel.memos.none { it.identifier == memoId }) {
                        backStack.add(AppRoute.MemoDetail(memoId))
                    } else {
                        backStack.navigateToMemoEditor(memoId)
                    }
                }
            }
            MainActivity.ACTION_VIEW_MEMO -> {
                val memoId = intent.getStringExtra(MainActivity.EXTRA_MEMO_ID)
                if (memoId != null) {
                    memosViewModel.awaitInitialLoad()
                    backStack.add(AppRoute.MemoDetail(memoId))
                }
            }
        }
    }

    val activity = context as? MainActivity
    val pendingIntent = activity?.pendingIntent
    LaunchedEffect(pendingIntent) {
        if (pendingIntent == null) return@LaunchedEffect
        handleIntent(pendingIntent)
        activity.pendingIntent = null
    }
}

val LocalRootNavBackStack =
    compositionLocalOf<NavBackStack<NavKey>> { error(me.mudkip.moememos.R.string.nav_host_controller_not_found.string) }
