package me.mudkip.moememos.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skydoves.sandwich.ApiResponse
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import me.mudkip.moememos.R
import me.mudkip.moememos.data.model.Memo
import me.mudkip.moememos.data.repository.CommentThread
import me.mudkip.moememos.data.repository.MemosV1Repository
import me.mudkip.moememos.data.service.AccountService
import me.mudkip.moememos.ext.getErrorMessage
import me.mudkip.moememos.ext.string

@HiltViewModel(assistedFactory = CommentsViewModel.CommentsViewModelFactory::class)
class CommentsViewModel @AssistedInject constructor(
    @Assisted private val memoId: String,
    private val accountService: AccountService,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    @AssistedFactory
    interface CommentsViewModelFactory {
        fun create(memoId: String): CommentsViewModel
    }

    val draft = savedStateHandle.getMutableStateFlow("draft", "")
    var thread by mutableStateOf<CommentThread?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    init {
        load()
    }

    fun load() = request({ loadComments(memoId) }) { thread = it }

    fun post(onPosted: () -> Unit) {
        val current = thread ?: return
        val content = draft.value
        if (content.isBlank()) return
        request({ postComment(current, content) }) { comment ->
            thread = current.copy(comments = listOf(comment) + current.comments)
            draft.value = ""
            onPosted()
        }
    }

    fun delete(comment: Memo) {
        val current = thread ?: return
        request({ deleteComment(comment) }) {
            thread = current.copy(comments = current.comments - comment)
        }
    }

    private fun <T> request(
        call: suspend MemosV1Repository.() -> ApiResponse<T>,
        onSuccess: (T) -> Unit,
    ) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val repository = accountService.getRemoteRepository() as? MemosV1Repository
                if (repository == null) {
                    error = R.string.failed_to_load_memos.string
                    return@launch
                }
                when (val response = repository.call()) {
                    is ApiResponse.Success -> onSuccess(response.data)
                    is ApiResponse.Failure -> error = response.getErrorMessage().ifBlank { R.string.error_unknown.string }
                }
            } finally {
                busy = false
            }
        }
    }
}
