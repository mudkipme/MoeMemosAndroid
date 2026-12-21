package me.mudkip.moememos.viewmodel

import android.app.Application
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.skydoves.sandwich.ApiResponse
import com.skydoves.sandwich.suspendOnSuccess
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.mudkip.moememos.R
import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.data.model.MemoVisibility
import me.mudkip.moememos.data.model.displayTitle
import me.mudkip.moememos.data.service.AccountService
import me.mudkip.moememos.data.service.MemoService
import me.mudkip.moememos.ext.getErrorMessage
import me.mudkip.moememos.ext.settingsDataStore
import me.mudkip.moememos.ui.security.AppLockSession
import me.mudkip.moememos.util.extractCustomTags
import me.mudkip.moememos.widget.WidgetUpdater
import javax.inject.Inject

sealed interface QuickMemoAccountState {
    data object Loading : QuickMemoAccountState
    data object Unauthenticated : QuickMemoAccountState
    data class Authenticated(
        val displayName: String,
        val showVisibilitySelector: Boolean,
        val isMultiAccount: Boolean,
    ) : QuickMemoAccountState
}

data class QuickMemoUiState(
    val textFieldValue: TextFieldValue = TextFieldValue(""),
    val visibility: MemoVisibility = MemoVisibility.PRIVATE,
    val accountState: QuickMemoAccountState = QuickMemoAccountState.Loading,
    val tags: List<String> = emptyList(),
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    val focusRequestVersion: Int = 0,
)

sealed interface QuickMemoEvent {
    data object Saved : QuickMemoEvent
}

internal fun appendQuickMemoTag(current: TextFieldValue, tag: String): TextFieldValue {
    val cleanTag = tag.trim().removePrefix("#")
    if (cleanTag.isBlank()) {
        return current
    }
    val separator = if (current.text.isEmpty() || current.text.last().isWhitespace()) "" else " "
    val updated = current.text + separator + "#$cleanTag "
    return TextFieldValue(
        text = updated,
        selection = TextRange(updated.length),
    )
}

@HiltViewModel
class QuickMemoViewModel @Inject constructor(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
    private val accountService: AccountService,
    private val memoService: MemoService,
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(restoreInitialState())
    val uiState: StateFlow<QuickMemoUiState> = _uiState.asStateFlow()

    private val _events = Channel<QuickMemoEvent>(Channel.BUFFERED)
    val events: Flow<QuickMemoEvent> = _events.receiveAsFlow()

    init {
        observeAccountAndTags()
    }

    private fun restoreInitialState(): QuickMemoUiState {
        val restoredText = savedStateHandle.get<String>(KEY_DRAFT_TEXT).orEmpty()
        val restoredVisibility = savedStateHandle.get<String>(KEY_VISIBILITY)
            ?.let { name -> MemoVisibility.entries.firstOrNull { it.name == name } }
            ?: MemoVisibility.PRIVATE
        val initialized = savedStateHandle.get<Boolean>(KEY_INITIALIZED) == true
        return QuickMemoUiState(
            textFieldValue = TextFieldValue(
                text = restoredText,
                selection = TextRange(restoredText.length),
            ),
            visibility = restoredVisibility,
            focusRequestVersion = if (initialized) 1 else 0,
        )
    }

    private fun observeAccountAndTags() {
        viewModelScope.launch {
            accountService.currentAccount.collectLatest { account ->
                if (account == null) {
                    _uiState.update {
                        it.copy(
                            accountState = QuickMemoAccountState.Unauthenticated,
                            tags = emptyList(),
                        )
                    }
                    return@collectLatest
                }

                val displayName = when (account) {
                    is Account.MemosV0 -> account.info.displayTitle()
                    is Account.MemosV1 -> account.info.displayTitle()
                    is Account.Local -> getApplication<Application>().getString(R.string.local_account)
                }
                val showVisibilitySelector = account !is Account.Local
                val isMultiAccount = runCatching { accountService.accounts.first().size > 1 }.getOrDefault(false)
                val defaultVisibility = account.toUser().defaultVisibility
                    .takeIf { it != MemoVisibility.SPACE }
                    ?: MemoVisibility.PRIVATE
                val userSelectedVisibility = savedStateHandle.get<Boolean>(KEY_VISIBILITY_USER_SET) == true

                if (!userSelectedVisibility) {
                    savedStateHandle[KEY_VISIBILITY] = defaultVisibility.name
                }

                _uiState.update { state ->
                    state.copy(
                        visibility = if (userSelectedVisibility) state.visibility else defaultVisibility,
                        accountState = QuickMemoAccountState.Authenticated(
                            displayName = displayName,
                            showVisibilitySelector = showVisibilitySelector,
                            isMultiAccount = isMultiAccount,
                        ),
                    )
                }

                val loadedTags = loadTagsIfUnlocked()
                _uiState.update { it.copy(tags = loadedTags) }
            }
        }
    }

    private suspend fun loadTagsIfUnlocked(): List<String> {
        val appLockEnabled = runCatching {
            getApplication<Application>().settingsDataStore.data.first().appLockEnabled
        }.getOrDefault(false)
        if (appLockEnabled && !AppLockSession.isUnlocked) {
            return emptyList()
        }
        return runCatching {
            var resultTags = emptyList<String>()
            memoService.getRepository().listTags().suspendOnSuccess {
                resultTags = data
            }
            resultTags
        }.getOrDefault(emptyList())
    }

    fun seedInitialText(text: String) {
        if (savedStateHandle.get<Boolean>(KEY_INITIALIZED) == true) {
            return
        }
        applyIncomingText(text)
    }

    fun replaceFromNewIntent(text: String) {
        applyIncomingText(text)
    }

    private fun applyIncomingText(text: String) {
        savedStateHandle[KEY_INITIALIZED] = true
        savedStateHandle[KEY_DRAFT_TEXT] = text
        _uiState.update { state ->
            state.copy(
                textFieldValue = TextFieldValue(
                    text = text,
                    selection = TextRange(text.length),
                ),
                errorMessage = null,
                focusRequestVersion = state.focusRequestVersion + 1,
            )
        }
    }

    fun onTextChange(value: TextFieldValue) {
        savedStateHandle[KEY_DRAFT_TEXT] = value.text
        _uiState.update {
            it.copy(
                textFieldValue = value,
                errorMessage = null,
            )
        }
    }

    fun onTagSelected(tag: String) {
        val updated = appendQuickMemoTag(_uiState.value.textFieldValue, tag)
        savedStateHandle[KEY_DRAFT_TEXT] = updated.text
        _uiState.update {
            it.copy(
                textFieldValue = updated,
                errorMessage = null,
            )
        }
    }

    fun onVisibilitySelected(visibility: MemoVisibility) {
        savedStateHandle[KEY_VISIBILITY] = visibility.name
        savedStateHandle[KEY_VISIBILITY_USER_SET] = true
        _uiState.update { it.copy(visibility = visibility) }
    }

    fun saveMemo() {
        val state = _uiState.value
        if (state.isSubmitting ||
            state.textFieldValue.text.isBlank() ||
            state.accountState !is QuickMemoAccountState.Authenticated
        ) {
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null) }
            val content = state.textFieldValue.text
            val extractedTags = extractCustomTags(content).toList()

            val response = try {
                memoService.getRepository().createMemo(
                    content = content,
                    visibility = state.visibility,
                    resources = emptyList(),
                    tags = extractedTags,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ApiResponse.Failure.Exception(e)
            }

            when (response) {
                is ApiResponse.Success -> {
                    WidgetUpdater.updateWidgets(getApplication())
                    _events.send(QuickMemoEvent.Saved)
                }
                is ApiResponse.Failure.Error,
                is ApiResponse.Failure.Exception -> {
                    val message = response.getErrorMessage()
                        .ifBlank { getApplication<Application>().getString(R.string.quick_memo_save_failed) }
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = message,
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val KEY_DRAFT_TEXT = "quick_memo_draft_text"
        const val KEY_VISIBILITY = "quick_memo_visibility"
        const val KEY_VISIBILITY_USER_SET = "quick_memo_visibility_user_set"
        const val KEY_INITIALIZED = "quick_memo_initialized"
    }
}
