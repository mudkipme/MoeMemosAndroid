package me.mudkip.moememos.ui.page.memos

import android.text.format.DateUtils
import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.mudkip.moememos.R
import me.mudkip.moememos.data.model.Memo
import me.mudkip.moememos.data.model.MemoVisibility
import me.mudkip.moememos.ext.icon
import me.mudkip.moememos.ext.popBackStackIfLifecycleIsResumed
import me.mudkip.moememos.ext.titleResource
import me.mudkip.moememos.ui.ScreenShortcuts
import me.mudkip.moememos.ui.Shortcut
import me.mudkip.moememos.ui.component.ActionIconButton
import me.mudkip.moememos.ui.component.CommentButton
import me.mudkip.moememos.ui.component.MemoContent
import me.mudkip.moememos.ui.page.common.LocalRootNavBackStack
import me.mudkip.moememos.viewmodel.CommentsViewModel
import me.mudkip.moememos.viewmodel.LocalMemos
import me.mudkip.moememos.viewmodel.LocalUserState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CommentsPage(
    memoId: String,
    viewModel: CommentsViewModel = hiltViewModel<CommentsViewModel, CommentsViewModel.CommentsViewModelFactory> { factory ->
        factory.create(memoId)
    },
) {
    val backStack = LocalRootNavBackStack.current
    val lifecycle = LocalLifecycleOwner.current
    val account by LocalUserState.current.currentAccount.collectAsStateWithLifecycle()
    val counts = LocalMemos.current.commentCounts
    val thread = viewModel.thread
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var pendingDelete by remember { mutableStateOf<Memo?>(null) }
    val busy = viewModel.busy
    val error = viewModel.error

    LaunchedEffect(thread, account?.accountKey()) {
        val key = account?.accountKey() ?: return@LaunchedEffect
        if (thread != null) counts[key to thread.parent.remoteId] = thread.comments.size
    }

    var scrollToPost by remember { mutableStateOf(false) }
    LaunchedEffect(scrollToPost) {
        if (scrollToPost) {
            listState.scrollToItem(1)
            scrollToPost = false
        }
    }

    fun post() {
        viewModel.post { scrollToPost = true }
    }

    ScreenShortcuts(Shortcut(KeyEvent.KEYCODE_ENTER, R.string.post, action = ::post))

    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.comments)) },
                navigationIcon = {
                    ActionIconButton(stringResource(R.string.back), {
                        backStack.popBackStackIfLifecycleIsResumed(lifecycle)
                    }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null) }
                },
                actions = {
                    ActionIconButton(stringResource(R.string.refresh), viewModel::load, enabled = !busy) {
                        Icon(Icons.Outlined.Refresh, null)
                    }
                },
            )
        },
        bottomBar = {
            if (thread != null) {
                CommentComposer(
                    draft = draft,
                    onChange = { viewModel.draft.value = it },
                    visibility = thread.parent.visibility,
                    busy = busy,
                    error = error,
                    onPost = ::post,
                )
            }
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
        if (thread == null) {
            Box(modifier, contentAlignment = Alignment.Center) {
                if (busy) {
                    LoadingIndicator()
                } else {
                    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error ?: stringResource(R.string.failed_to_load_memos))
                        TextButton(onClick = viewModel::load) { Text(stringResource(R.string.retry)) }
                    }
                }
            }
        } else {
            Box(modifier) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    item(key = thread.parent.remoteId) {
                        ThreadMemo(thread.parent)
                        HorizontalDivider()
                    }
                    items(thread.comments, key = { it.remoteId }) { comment ->
                        ThreadMemo(comment) {
                            CommentButton(comment, reply = true)
                            if (comment.creator != null && comment.creator.identifier == account?.getAccountInfo()?.remoteIdentifier) {
                                ActionIconButton(
                                    label = stringResource(R.string.delete_comment),
                                    onClick = { pendingDelete = comment },
                                    enabled = !busy,
                                ) {
                                    Icon(Icons.Outlined.Delete, null, Modifier.size(20.dp))
                                }
                            }
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }

    pendingDelete?.let { comment ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.delete_comment_confirmation)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    viewModel.delete(comment)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun ThreadMemo(memo: Memo, actions: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                memo.creator?.name.orEmpty(),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                DateUtils.getRelativeTimeSpanString(memo.date.toEpochMilli()).toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            actions()
        }
        MemoContent(memo, selectable = true)
    }
}

@Composable
private fun CommentComposer(
    draft: String,
    onChange: (String) -> Unit,
    visibility: MemoVisibility,
    busy: Boolean,
    error: String?,
    onPost: () -> Unit,
) {
    Surface(tonalElevation = 2.dp) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
            OutlinedTextField(
                value = draft,
                onValueChange = onChange,
                modifier = Modifier.fillMaxWidth(),
                readOnly = busy,
                maxLines = 5,
                placeholder = { Text(stringResource(R.string.write_comment)) },
                supportingText = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(visibility.icon, null, Modifier.size(14.dp))
                        Text(stringResource(visibility.titleResource), Modifier.padding(start = 4.dp))
                    }
                },
                trailingIcon = {
                    ActionIconButton(
                        label = stringResource(R.string.post),
                        onClick = onPost,
                        enabled = !busy && draft.isNotBlank(),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, null)
                    }
                },
            )
        }
    }
}
