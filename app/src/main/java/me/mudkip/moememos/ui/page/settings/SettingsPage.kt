package me.mudkip.moememos.ui.page.settings

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Source
import androidx.compose.material.icons.outlined.Web
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import me.mudkip.moememos.ui.component.ActionIconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import me.mudkip.moememos.R
import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.data.model.MemoEditGesture
import me.mudkip.moememos.data.model.Settings
import me.mudkip.moememos.data.model.UserSettings
import me.mudkip.moememos.data.model.displayTitle
import me.mudkip.moememos.data.mtls.MtlsManager
import me.mudkip.moememos.ext.popBackStackIfLifecycleIsResumed
import me.mudkip.moememos.ext.settingsDataStore
import me.mudkip.moememos.ext.string
import me.mudkip.moememos.ui.component.MemosIcon
import me.mudkip.moememos.ui.page.common.AppRoute
import me.mudkip.moememos.ui.security.AppLockAuthenticator
import me.mudkip.moememos.ui.security.AppLockSession
import me.mudkip.moememos.ui.security.findActivity
import me.mudkip.moememos.util.AppLanguage
import me.mudkip.moememos.viewmodel.LocalUserState
import me.mudkip.moememos.widget.WidgetUpdater

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsPage(
    backStack: NavBackStack<NavKey>
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val userStateViewModel = LocalUserState.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val accounts by userStateViewModel.accounts.collectAsStateWithLifecycle()
    val currentAccount by userStateViewModel.currentAccount.collectAsStateWithLifecycle()
    val settings by context.settingsDataStore.data.collectAsStateWithLifecycle(initialValue = Settings())
    val appLockSupported = remember(context, AppLockSession.foregroundGeneration) {
        AppLockAuthenticator.canAuthenticate(context)
    }
    var showEditGestureDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var selectedLanguage by remember { mutableStateOf(AppLanguage.currentTag()) }
    var showRemoveCertificateDialog by remember { mutableStateOf(false) }
    var hasClientCertificate by remember {
        mutableStateOf(
            MtlsManager.hasSelectedCertificate(context)
        )
    }

    fun chooseClientCertificate() {
        val activity = context as? Activity
            ?: return

        MtlsManager.chooseCertificate(
            activity
        ) { success ->
            if (success) {
                hasClientCertificate = true
            }
        }
    }

    fun removeClientCertificate() {
        MtlsManager.clearSelectedCertificate(context)
        hasClientCertificate = false
        showRemoveCertificateDialog = false
    }

    fun setAppLockEnabled(enabled: Boolean) {
        if (enabled && !appLockSupported) {
            return
        }
        if (enabled) {
            AppLockSession.lock()
        }
        scope.launch(Dispatchers.IO) {
            context.settingsDataStore.updateData { existingSettings ->
                existingSettings.copy(appLockEnabled = enabled)
            }
        }
    }

    fun selectLanguage(tag: String) {
        showLanguageDialog = false
        if (tag == selectedLanguage) return
        AppLanguage.setLanguage(context, tag)
        selectedLanguage = AppLanguage.currentTag()
        WidgetUpdater.updateWidgets(context)
        context.findActivity()?.recreate()
    }

    val currentEditGesture = settings.usersList
        .firstOrNull { it.accountKey == settings.currentUser }
        ?.settings
        ?.editGesture
        ?: MemoEditGesture.NONE
    val autosaveEnabled = settings.usersList
        .firstOrNull { it.accountKey == settings.currentUser }
        ?.settings
        ?.autosave
        ?: false

    val searchIncludesArchived = settings.usersList
        .firstOrNull { it.accountKey == settings.currentUser }
        ?.settings
        ?.searchIncludesArchived
        ?: false

    fun updateCurrentUserSettings(transform: (UserSettings) -> UserSettings) {
        scope.launch(Dispatchers.IO) {
            context.settingsDataStore.updateData { existingSettings ->
                val userIndex = existingSettings.usersList.indexOfFirst { user ->
                    user.accountKey == existingSettings.currentUser
                }
                if (userIndex == -1) {
                    return@updateData existingSettings
                }
                val users = existingSettings.usersList.toMutableList()
                val user = users[userIndex]
                users[userIndex] = user.copy(settings = transform(user.settings))
                existingSettings.copy(usersList = users)
            }
        }
    }

    fun setAutosaveEnabled(enabled: Boolean) =
        updateCurrentUserSettings { it.copy(autosave = enabled) }

    fun setSearchIncludesArchived(enabled: Boolean) =
        updateCurrentUserSettings { it.copy(searchIncludesArchived = enabled) }

    Scaffold(
        modifier = Modifier
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(text = R.string.settings.string) },
                navigationIcon = {
                    ActionIconButton(label = R.string.back.string, onClick = {
                        backStack.popBackStackIfLifecycleIsResumed(lifecycleOwner)
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = R.string.back.string
                        )
                    }
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
            ),
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            item {
                SettingsSectionHeader(R.string.accounts.string)
            }

            item {
                val accountGroupCount = accounts.size + 1
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    accounts.forEachIndexed { index, account ->
                        val shapes = ListItemDefaults.segmentedShapes(index = index, count = accountGroupCount)
                        when (account) {
                            is Account.MemosV0 -> SettingItem(
                                icon = MemosIcon,
                                text = account.info.displayTitle(),
                                subtitle = account.info.host,
                                shapes = shapes,
                                trailingIcon = {
                                    if (currentAccount?.accountKey() == account.accountKey()) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = R.string.account_selected.string,
                                            modifier = Modifier.padding(start = 16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            ) {
                                backStack.add(AppRoute.Account(account.accountKey()))
                            }

                            is Account.MemosV1 -> SettingItem(
                                icon = MemosIcon,
                                text = account.info.displayTitle(),
                                subtitle = account.info.host,
                                shapes = shapes,
                                trailingIcon = {
                                    if (currentAccount?.accountKey() == account.accountKey()) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = R.string.account_selected.string,
                                            modifier = Modifier.padding(start = 16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            ) {
                                backStack.add(AppRoute.Account(account.accountKey()))
                            }

                            is Account.Local -> SettingItem(
                                icon = Icons.Outlined.Home,
                                text = R.string.local_account.string,
                                shapes = shapes,
                                trailingIcon = {
                                    if (currentAccount?.accountKey() == account.accountKey()) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = R.string.account_selected.string,
                                            modifier = Modifier.padding(start = 16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            ) {
                                backStack.add(AppRoute.Account(account.accountKey()))
                            }
                        }
                    }

                    SettingItem(
                        icon = Icons.Outlined.PersonAdd,
                        text = R.string.add_account.string,
                        shapes = ListItemDefaults.segmentedShapes(index = accounts.size, count = accountGroupCount),
                    ) {
                        backStack.add(AppRoute.AddAccount)
                    }
                }
            }

            item {
                SettingsSectionHeader(R.string.preferences.string)
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SettingItem(
                        icon = Icons.Outlined.Language,
                        text = R.string.language.string,
                        shapes = ListItemDefaults.segmentedShapes(index = 0, count = 4),
                        trailingIcon = {
                            Text(
                                text = AppLanguage.options.firstOrNull { it.tag == selectedLanguage }?.displayName
                                    ?: R.string.language_system_default.string,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    ) {
                        showLanguageDialog = true
                    }

                    SettingItem(
                        icon = Icons.Outlined.Edit,
                        text = R.string.edit_gesture.string,
                        shapes = ListItemDefaults.segmentedShapes(index = 1, count = 4),
                        trailingIcon = {
                            Text(
                                text = currentEditGesture.titleResource.string,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    ) {
                        showEditGestureDialog = true
                    }

                    SettingSwitchItem(
                        icon = Icons.Outlined.Save,
                        text = R.string.autosave.string,
                        subtitle = R.string.autosave_summary.string,
                        checked = autosaveEnabled,
                        shapes = ListItemDefaults.segmentedShapes(index = 2, count = 4),
                        onCheckedChange = ::setAutosaveEnabled,
                    )

                    SettingSwitchItem(
                        icon = Icons.Outlined.Archive,
                        text = R.string.search_include_archived.string,
                        subtitle = R.string.search_include_archived_summary.string,
                        checked = searchIncludesArchived,
                        shapes = ListItemDefaults.segmentedShapes(index = 3, count = 4),
                        onCheckedChange = ::setSearchIncludesArchived,
                    )
                }
            }

            item {
                SettingsSectionHeader(R.string.security.string)
            }

            item {
                val securityCount = if (hasClientCertificate) 3 else 2
                val appLockToggleEnabled = appLockSupported || settings.appLockEnabled
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SettingSwitchItem(
                        icon = Icons.Outlined.Lock,
                        text = R.string.app_lock.string,
                        subtitle = if (appLockSupported) {
                            R.string.app_lock_summary.string
                        } else {
                            R.string.app_lock_unavailable_short.string
                        },
                        checked = settings.appLockEnabled,
                        enabled = appLockToggleEnabled,
                        shapes = ListItemDefaults.segmentedShapes(index = 0, count = securityCount),
                        onCheckedChange = ::setAppLockEnabled,
                    )

                    SettingItem(
                        icon = Icons.Outlined.Lock,
                        text = R.string.client_certificate.string,
                        subtitle = if (hasClientCertificate) {
                            R.string.client_certificate_selected.string
                        } else {
                            R.string.client_certificate_not_selected.string
                        },
                        shapes = ListItemDefaults.segmentedShapes(index = 1, count = securityCount),
                    ) {
                        chooseClientCertificate()
                    }

                    if (hasClientCertificate) {
                        SettingItem(
                            icon = Icons.Outlined.Lock,
                            text = R.string.remove_client_certificate.string,
                            subtitle = R.string.remove_client_certificate_message.string,
                            shapes = ListItemDefaults.segmentedShapes(index = 2, count = securityCount),
                        ) {
                            showRemoveCertificateDialog = true
                        }
                    }
                }
            }

            item {
                SettingsSectionHeader(R.string.about.string)
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SettingItem(
                        icon = Icons.Outlined.Web,
                        text = R.string.website.string,
                        shapes = ListItemDefaults.segmentedShapes(index = 0, count = 5),
                    ) {
                        uriHandler.openUri("https://memos.moe")
                    }

                    SettingItem(
                        icon = Icons.Outlined.Lock,
                        text = R.string.privacy_policy.string,
                        shapes = ListItemDefaults.segmentedShapes(index = 1, count = 5),
                    ) {
                        uriHandler.openUri("https://memos.moe/privacy")
                    }

                    SettingItem(
                        icon = Icons.Outlined.Source,
                        text = R.string.acknowledgements.string,
                        shapes = ListItemDefaults.segmentedShapes(index = 2, count = 5),
                    ) {
                        uriHandler.openUri("https://memos.moe/android-acknowledgements")
                    }

                    SettingItem(
                        icon = Icons.Outlined.BugReport,
                        text = R.string.report_an_issue.string,
                        shapes = ListItemDefaults.segmentedShapes(index = 3, count = 5),
                    ) {
                        uriHandler.openUri("https://github.com/mudkipme/MoeMemosAndroid/issues")
                    }

                    SettingItem(
                        icon = Icons.Outlined.Apps,
                        text = R.string.carmel_works.string,
                        shapes = ListItemDefaults.segmentedShapes(index = 4, count = 5),
                    ) {
                        uriHandler.openUri("https://carmel.works")
                    }
                }
            }
        }
    }
    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(R.string.language.string) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    item {
                        LanguageChoiceRow(
                            text = R.string.language_system_default.string,
                            selected = selectedLanguage == AppLanguage.SYSTEM,
                            onClick = { selectLanguage(AppLanguage.SYSTEM) }
                        )
                    }
                    items(AppLanguage.options.size) { index ->
                        val option = AppLanguage.options[index]
                        LanguageChoiceRow(
                            text = option.displayName,
                            selected = option.tag == selectedLanguage,
                            onClick = { selectLanguage(option.tag) }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text(R.string.cancel.string)
                }
            }
        )
    }
    if (showRemoveCertificateDialog) {
        AlertDialog(
            onDismissRequest = {
                showRemoveCertificateDialog = false
            },
            title = {
                Text(R.string.remove_client_certificate_title.string)
            },
            text = {
                Text(
                    R.string.remove_client_certificate_message.string
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        removeClientCertificate()
                    }
                ) {
                    Text(R.string.remove.string)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showRemoveCertificateDialog = false
                    }
                ) {
                    Text(R.string.cancel.string)
                }
            }
        )
    }
    if (showEditGestureDialog) {
        AlertDialog(
            onDismissRequest = { showEditGestureDialog = false },
            title = { Text(R.string.edit_gesture.string) },
            text = {
                LazyColumn {
                    items(MemoEditGesture.entries.size) { index ->
                        val gesture = MemoEditGesture.entries[index]
                        TextButton(
                            onClick = {
                                showEditGestureDialog = false
                                scope.launch(Dispatchers.IO) {
                                    context.settingsDataStore.updateData { existingSettings ->
                                        val userIndex =
                                            existingSettings.usersList.indexOfFirst { user ->
                                                user.accountKey == existingSettings.currentUser
                                            }
                                        if (userIndex == -1) {
                                            return@updateData existingSettings
                                        }
                                        val users = existingSettings.usersList.toMutableList()
                                        val user = users[userIndex]
                                        users[userIndex] = user.copy(
                                            settings = user.settings.copy(editGesture = gesture)
                                        )
                                        existingSettings.copy(usersList = users)
                                    }
                                    WidgetUpdater.updateWidgets(context)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = gesture.titleResource.string,
                                color = if (gesture == currentEditGesture) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showEditGestureDialog = false }) {
                    Text(R.string.close.string)
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 20.dp, end = 12.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun LanguageChoiceRow(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

private val MemoEditGesture.titleResource: Int
    get() = when (this) {
        MemoEditGesture.NONE -> R.string.edit_gesture_none
        MemoEditGesture.SINGLE -> R.string.edit_gesture_single
        MemoEditGesture.DOUBLE -> R.string.edit_gesture_double
        MemoEditGesture.LONG -> R.string.edit_gesture_long
    }
