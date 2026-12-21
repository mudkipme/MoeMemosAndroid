package me.mudkip.moememos

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import me.mudkip.moememos.data.model.MemoVisibility
import me.mudkip.moememos.ext.icon
import me.mudkip.moememos.ext.titleResource
import me.mudkip.moememos.ui.KeyboardShortcuts
import me.mudkip.moememos.ui.LocalKeyboardShortcuts
import me.mudkip.moememos.ui.ScreenShortcuts
import me.mudkip.moememos.ui.Shortcut
import me.mudkip.moememos.ui.theme.MoeMemosTheme
import me.mudkip.moememos.util.AppLanguage
import me.mudkip.moememos.viewmodel.QuickMemoAccountState
import me.mudkip.moememos.viewmodel.QuickMemoEvent
import me.mudkip.moememos.viewmodel.QuickMemoUiState
import me.mudkip.moememos.viewmodel.QuickMemoViewModel

internal fun extractProcessText(intent: Intent?): String? =
    intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()

@AndroidEntryPoint
class QuickMemoActivity : ComponentActivity() {
    private val viewModel: QuickMemoViewModel by viewModels()

    private val shortcuts = KeyboardShortcuts()

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        shortcuts.dispatch(event) || super.dispatchKeyEvent(event)

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        shortcuts.provide(this, data)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) {
            val initialText = extractProcessText(intent)
            if (initialText.isNullOrBlank()) {
                finish()
                return
            }
            viewModel.seedInitialText(initialText)
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        setContent {
            CompositionLocalProvider(LocalKeyboardShortcuts provides shortcuts) {
                MoeMemosTheme {
                    QuickMemoOverlay(
                        viewModel = viewModel,
                        onDismiss = ::finishOverlay,
                        onSaved = ::finishOverlay,
                        onOpenApp = ::openMainApp,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incomingText = extractProcessText(intent)
        if (!incomingText.isNullOrBlank()) {
            viewModel.replaceFromNewIntent(incomingText)
        } else if (viewModel.uiState.value.textFieldValue.text.isBlank()) {
            finishOverlay()
        }
    }

    private fun finishOverlay() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, android.R.anim.fade_out)
        }
    }

    private fun openMainApp() {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        )
        finishOverlay()
    }
}

@Composable
private fun QuickMemoOverlay(
    viewModel: QuickMemoViewModel,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onOpenApp: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                QuickMemoEvent.Saved -> {
                    Toast.makeText(context, R.string.quick_memo_saved, Toast.LENGTH_SHORT).show()
                    onSaved()
                }
            }
        }
    }

    BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        QuickMemoCard(
            uiState = uiState,
            onDismiss = onDismiss,
            onOpenApp = onOpenApp,
            onTextChange = viewModel::onTextChange,
            onTagClick = viewModel::onTagSelected,
            onVisibilitySelected = viewModel::onVisibilitySelected,
            onSave = viewModel::saveMemo,
        )
    }
}

@Composable
private fun QuickMemoCard(
    uiState: QuickMemoUiState,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit,
    onTextChange: (TextFieldValue) -> Unit,
    onTagClick: (String) -> Unit,
    onVisibilitySelected: (MemoVisibility) -> Unit,
    onSave: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var visibilityMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.quick_memo),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val accountState = uiState.accountState
                    if (accountState is QuickMemoAccountState.Authenticated &&
                        accountState.displayName.isNotBlank()
                    ) {
                        Text(
                            text = accountState.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.close),
                    )
                }
            }

            when (val accountState = uiState.accountState) {
                QuickMemoAccountState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    }
                }

                QuickMemoAccountState.Unauthenticated -> {
                    Text(
                        text = stringResource(R.string.quick_memo_sign_in_prompt),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.cancel))
                        }
                        Button(onClick = onOpenApp) {
                            Text(stringResource(R.string.quick_memo_open_app))
                        }
                    }
                }

                is QuickMemoAccountState.Authenticated -> {
                    ScreenShortcuts(
                        Shortcut(KeyEvent.KEYCODE_ENTER, R.string.save, action = onSave),
                        Shortcut(KeyEvent.KEYCODE_S, R.string.save, action = onSave),
                    )
                    LaunchedEffect(uiState.focusRequestVersion) {
                        if (uiState.focusRequestVersion > 0) {
                            delay(100)
                            focusRequester.requestFocus()
                            keyboardController?.show()
                        }
                    }

                    OutlinedTextField(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 112.dp, max = 220.dp)
                            .focusRequester(focusRequester),
                        value = uiState.textFieldValue,
                        onValueChange = onTextChange,
                        placeholder = { Text(stringResource(R.string.quick_memo_placeholder)) },
                        enabled = !uiState.isSubmitting,
                        shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )

                    if (!uiState.errorMessage.isNullOrBlank()) {
                        Text(
                            text = uiState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    if (uiState.tags.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(uiState.tags, key = { it }) { tag ->
                                AssistChip(
                                    onClick = { onTagClick(tag) },
                                    enabled = !uiState.isSubmitting,
                                    label = { Text("#$tag") },
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (accountState.showVisibilitySelector) {
                            Box {
                                OutlinedButton(
                                    onClick = { visibilityMenuExpanded = !visibilityMenuExpanded },
                                    enabled = !uiState.isSubmitting,
                                ) {
                                    Icon(
                                        imageVector = uiState.visibility.icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(uiState.visibility.titleResource),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Icon(
                                        imageVector = Icons.Outlined.ArrowDropDown,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                DropdownMenu(
                                    expanded = visibilityMenuExpanded,
                                    onDismissRequest = { visibilityMenuExpanded = false },
                                    properties = PopupProperties(focusable = false),
                                ) {
                                    MemoVisibility.entries
                                        .filter { it != MemoVisibility.SPACE }
                                        .forEach { visibility ->
                                            DropdownMenuItem(
                                                text = { Text(stringResource(visibility.titleResource)) },
                                                onClick = {
                                                    onVisibilitySelected(visibility)
                                                    visibilityMenuExpanded = false
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = visibility.icon,
                                                        contentDescription = stringResource(visibility.titleResource),
                                                    )
                                                },
                                                trailingIcon = {
                                                    if (uiState.visibility == visibility) {
                                                        Icon(
                                                            imageVector = Icons.Outlined.Check,
                                                            contentDescription = null,
                                                        )
                                                    }
                                                },
                                            )
                                        }
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }

                        Button(
                            onClick = onSave,
                            enabled = uiState.textFieldValue.text.isNotBlank() && !uiState.isSubmitting,
                        ) {
                            if (uiState.isSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = LocalContentColor.current,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.save))
                        }
                    }
                }
            }
        }
    }
}
