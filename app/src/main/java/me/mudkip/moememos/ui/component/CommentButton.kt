package me.mudkip.moememos.ui.component

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.mudkip.moememos.R
import me.mudkip.moememos.data.model.Memo
import me.mudkip.moememos.ext.navigateToComments
import me.mudkip.moememos.ui.page.common.LocalRootNavController
import me.mudkip.moememos.viewmodel.LocalMemos
import me.mudkip.moememos.viewmodel.LocalUserState

@Composable
internal fun CommentButton(memo: Memo, reply: Boolean = false) {
    val navController = LocalRootNavController.current
    val account by LocalUserState.current.currentAccount.collectAsStateWithLifecycle()
    val count = LocalMemos.current.commentCounts[account?.accountKey().orEmpty() to memo.remoteId]
        ?: memo.commentCount ?: 0
    TextButton(onClick = { navController.navigateToComments(memo.remoteId) }) {
        Icon(
            if (reply) Icons.AutoMirrored.Outlined.Reply else Icons.Outlined.ChatBubbleOutline,
            contentDescription = stringResource(if (reply) R.string.reply else R.string.comments),
            modifier = Modifier.size(18.dp),
        )
        Text(
            if (reply && count == 0) stringResource(R.string.reply) else count.toString(),
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}
