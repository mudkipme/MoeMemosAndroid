package me.mudkip.moememos.ui.page.memoinput

import android.content.ActivityNotFoundException
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skydoves.sandwich.suspendOnSuccess
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.mudkip.moememos.MoeMemosFileProvider
import me.mudkip.moememos.R
import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.data.model.MemoLocation
import me.mudkip.moememos.data.model.MemoLocationChange
import me.mudkip.moememos.data.model.MemoVisibility
import me.mudkip.moememos.data.model.ShareContent
import me.mudkip.moememos.ext.popBackStack
import me.mudkip.moememos.ext.popBackStackIfLifecycleIsResumed
import me.mudkip.moememos.ext.suspendOnErrorMessage
import me.mudkip.moememos.ui.ScreenShortcuts
import me.mudkip.moememos.ui.Shortcut
import me.mudkip.moememos.ui.page.common.LocalRootNavBackStack
import me.mudkip.moememos.util.extractCustomTags
import me.mudkip.moememos.viewmodel.LocalMemos
import me.mudkip.moememos.viewmodel.LocalUserState
import me.mudkip.moememos.viewmodel.MemoInputViewModel
import java.time.Instant

private const val MaxSelectableImages = 100

@Composable
fun MemoInputPage(
    viewModel: MemoInputViewModel = hiltViewModel(),
    memoIdentifier: String? = null,
    shareContent: ShareContent? = null
) {
    val focusRequester = remember { FocusRequester() }
    val coroutineScope = rememberCoroutineScope()
    val snackbarState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val unableToTakePictureMessage = stringResource(R.string.unable_to_take_picture)
    val backStack = LocalRootNavBackStack.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val memosViewModel = LocalMemos.current
    val userStateViewModel = LocalUserState.current
    val currentAccount by userStateViewModel.currentAccount.collectAsStateWithLifecycle()
    val memo = remember { memosViewModel.memos.toList().find { it.identifier == memoIdentifier } }
    // What the editor was loaded from: `memo`, replaced by the database row once it is read (the list
    // copy above is not refreshed while a push or sync runs, so it can be older).
    var baseline by remember { mutableStateOf(memo) }
    val autosaveEnabled by viewModel.autosaveEnabled.collectAsStateWithLifecycle(initialValue = false)
    var autosaveIdentifier by rememberSaveable { mutableStateOf(memoIdentifier ?: memo?.identifier) }
    var editorRestored by rememberSaveable { mutableStateOf(false) }
    var initialized by remember { mutableStateOf(false) }
    var autosaveDirty by remember { mutableStateOf(false) }
    var exiting by remember { mutableStateOf(false) }
    var initialContent by remember { mutableStateOf(memo?.content ?: "") }
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(memo?.content ?: "", TextRange(memo?.content?.length ?: 0)))
    }
    var locationState by rememberSaveable(stateSaver = Saver<MemoLocationChange, String>(
        save = { Json.encodeToString(it.value) },
        restore = { MemoLocationChange(Json.decodeFromString<MemoLocation?>(it)) }
    )) { mutableStateOf(MemoLocationChange(memo?.location)) }
    var memoDateMillis by rememberSaveable { mutableStateOf(memo?.date?.toEpochMilli()) }
    val memoDate = memoDateMillis?.let { Instant.ofEpochMilli(it) }
    var showLocationDialog by rememberSaveable { mutableStateOf(false) }
    var showDateTimeDialog by rememberSaveable { mutableStateOf(false) }
    var datePickerInitialMillis by rememberSaveable { mutableStateOf<Long?>(null) }
    var visibilityMenuExpanded by remember { mutableStateOf(false) }
    // Saveable: the activity can be recreated while the camera app is in front,
    // and the result callback still needs the URI the photo was written to.
    var photoImageUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var showExitConfirmation by remember { mutableStateOf(false) }

    val defaultVisibility = userStateViewModel.currentUser?.defaultVisibility ?: MemoVisibility.PRIVATE
    var currentVisibility by rememberSaveable { mutableStateOf(memo?.visibility ?: defaultVisibility) }

    val validMimeTypePrefixes = remember {
        setOf("text/")
    }

    fun openDateTimeDialog() {
        datePickerInitialMillis = (memoDate ?: Instant.now()).toEpochMilli()
        showDateTimeDialog = true
    }

    // An existing memo nothing was changed in. Autosave must not write it back on Send/Back: if the
    // text is older than the database (see `baseline`), writing it would revert newer changes.
    fun isUntouchedExistingMemo(): Boolean {
        val base = baseline ?: return false
        return !autosaveDirty &&
            text.text == base.content &&
            currentVisibility == base.visibility &&
            locationState.value == base.location &&
            memoDate == base.date &&
            viewModel.uploadResources.size == base.resources.size
    }

    fun submit() = coroutineScope.launch {
        val tags = extractCustomTags(text.text)

        if (autosaveEnabled && isUntouchedExistingMemo()) {
            exiting = true
            backStack.popBackStack()
            return@launch
        }

        if (autosaveEnabled) {
            viewModel.flushAutosave(text.text, currentVisibility, tags.toList(), clearDraftOnCreate = shareContent == null, location = locationState.value, createdAt = memoDate).suspendOnSuccess {
                exiting = true
                memosViewModel.refreshLocalSnapshot()
                backStack.popBackStack()
            }.suspendOnErrorMessage { message ->
                snackbarState.showSnackbar(message)
            }
            return@launch
        }

        baseline?.let {
            viewModel.editMemo(it.identifier, text.text, currentVisibility, tags.toList(), locationState.value, createdAt = memoDate).suspendOnSuccess {
                memosViewModel.refreshLocalSnapshot()
                backStack.popBackStack()
            }.suspendOnErrorMessage { message ->
                snackbarState.showSnackbar(message)
            }
            return@launch
        }

        viewModel.createMemo(text.text, currentVisibility, tags.toList(), locationState.value, createdAt = memoDate).suspendOnSuccess {
            exiting = true
            text = TextFieldValue("")
            locationState = MemoLocationChange(null)
            memoDateMillis = null
            viewModel.updateDraft("")
            memosViewModel.refreshLocalSnapshot()
            backStack.popBackStack()
        }.suspendOnErrorMessage { message ->
            snackbarState.showSnackbar(message)
        }
    }

    fun handleExit() {
        if (autosaveEnabled) {
            coroutineScope.launch {
                // Only a row this editor created may be discarded. `memo` is also null when editing a
                // memo the list has not loaded (e.g. after process death); that memo must not be deleted.
                val autosaveRow = viewModel.autosaveIdentifier
                val ownsAutosaveRow = autosaveRow == null || autosaveRow != memoIdentifier
                if (ownsAutosaveRow && text.text.isEmpty() && viewModel.uploadResources.isEmpty()) {
                    viewModel.discardEmptyAutosave()
                } else if (!isUntouchedExistingMemo()) {
                    viewModel.flushAutosave(
                        text.text,
                        currentVisibility,
                        extractCustomTags(text.text).toList(),
                        clearDraftOnCreate = shareContent == null,
                        location = locationState.value,
                        createdAt = memoDate
                    )
                }
                exiting = true
                memosViewModel.refreshLocalSnapshot()
                backStack.popBackStackIfLifecycleIsResumed(lifecycleOwner)
            }
            return
        }
        if (text.text != initialContent || locationState.value != baseline?.location || memoDate != baseline?.date || currentVisibility != (baseline?.visibility ?: defaultVisibility) || viewModel.uploadResources.size != (baseline?.resources?.size ?: 0)) {
            showExitConfirmation = true
        } else {
            backStack.popBackStackIfLifecycleIsResumed(lifecycleOwner)
        }
    }

    fun uploadImages(uris: List<Uri>) = coroutineScope.launch {
        uris.take(MaxSelectableImages).forEach { uri ->
            viewModel.upload(uri, autosaveIdentifier ?: memo?.identifier).suspendOnErrorMessage { message ->
                snackbarState.showSnackbar(message)
            }
        }
        delay(300)
        focusRequester.requestFocus()
    }

    fun uploadImage(uri: Uri) {
        uploadImages(listOf(uri))
    }

    val pickImages = rememberLauncherForActivityResult(
        PickMultipleVisualMedia(MaxSelectableImages)
    ) { uris ->
        if (uris.isNotEmpty()) {
            uploadImages(uris)
        }
    }

    val takePhoto = rememberLauncherForActivityResult(TakePicture()) { success ->
        if (success) {
            photoImageUri?.let { uploadImage(it) }
        }
    }

    val pickAttachment = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        uri?.let {
            coroutineScope.launch {
                viewModel.upload(it, autosaveIdentifier ?: memo?.identifier).suspendOnErrorMessage { message ->
                    snackbarState.showSnackbar(message)
                }
            }
        }
    }

    val canSubmit = initialized && (text.text.isNotEmpty() || viewModel.uploadResources.isNotEmpty())
    fun post() {
        if (canSubmit) submit()
    }

    fun format(style: MarkdownFormat) {
        text = applyMarkdownFormatToText(text, style)
    }

    fun toggleTask() {
        text = toggleTodoItemInText(text)
    }

    val ctrlShift = KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON
    ScreenShortcuts(
        Shortcut(KeyEvent.KEYCODE_ENTER, R.string.post, action = ::post),
        Shortcut(KeyEvent.KEYCODE_S, R.string.post, action = ::post),
        Shortcut(KeyEvent.KEYCODE_ESCAPE, R.string.close, 0, ::handleExit),
        Shortcut(KeyEvent.KEYCODE_B, R.string.bold) { format(MarkdownFormat.BOLD) },
        Shortcut(KeyEvent.KEYCODE_I, R.string.italic) { format(MarkdownFormat.ITALIC) },
        Shortcut(KeyEvent.KEYCODE_X, R.string.strikethrough, ctrlShift) { format(MarkdownFormat.STRIKETHROUGH) },
        Shortcut(KeyEvent.KEYCODE_7, R.string.numbered_list, ctrlShift) { format(MarkdownFormat.NUMBERED) },
        Shortcut(KeyEvent.KEYCODE_8, R.string.bulleted_list, ctrlShift) { format(MarkdownFormat.BULLET) },
        Shortcut(KeyEvent.KEYCODE_9, R.string.add_task, ctrlShift, ::toggleTask),
    )
    BackHandler(onBack = ::handleExit)

    Scaffold(
        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            MemoInputTopBar(
                isEditMode = memoIdentifier != null,
                canSubmit = canSubmit,
                onClose = ::handleExit,
                onSubmit = ::post
            )
        },
        bottomBar = {
            MemoInputBottomBar(
                currentAccount = currentAccount,
                currentVisibility = currentVisibility,
                showSpaceVisibility = memo?.visibility == MemoVisibility.SPACE,
                visibilityMenuExpanded = visibilityMenuExpanded,
                onVisibilityExpandedChange = { visibilityMenuExpanded = it },
                onVisibilitySelected = { currentVisibility = it },
                tags = memosViewModel.tags.toList(),
                tagQuery = remember(text.text, text.selection) { currentTagQuery(text) },
                onHashTagClick = { text = insertTagMarker(text) },
                onTagSelected = { tag -> text = completeTag(text, tag) },
                onToggleTodoItem = ::toggleTask,
                onPickImage = {
                    pickImages.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                },
                onPickAttachment = {
                    pickAttachment.launch(arrayOf("*/*"))
                },
                onTakePhoto = {
                    try {
                        val uri = MoeMemosFileProvider.getImageUri(context)
                        photoImageUri = uri
                        takePhoto.launch(uri)
                    } catch (e: ActivityNotFoundException) {
                        coroutineScope.launch {
                            snackbarState.showSnackbar(e.localizedMessage ?: unableToTakePictureMessage)
                        }
                    }
                },
                showDate = initialized,
                onDateClick = ::openDateTimeDialog,
                showLocation = initialized && (currentAccount is Account.Local || currentAccount is Account.MemosV1),
                onLocationClick = { showLocationDialog = true },
                onFormat = ::format
            )
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarState)
        }
    ) { innerPadding ->
        MemoInputEditor(
            modifier = Modifier.padding(innerPadding),
            text = text,
            onTextChange = { updated ->
                if (
                    text.text != updated.text &&
                    updated.selection.start == updated.selection.end &&
                    updated.text.length == text.text.length + 1 &&
                    updated.selection.start > 0 &&
                    updated.text[updated.selection.start - 1] == '\n'
                ) {
                    val handled = handleEnterInText(text)
                    if (handled != null) {
                        text = handled
                        return@MemoInputEditor
                    }
                }
                text = updated
            },
            focusRequester = focusRequester,
            validMimeTypePrefixes = validMimeTypePrefixes,
            onDroppedText = { droppedText ->
                text = text.copy(text = text.text + droppedText)
            },
            uploadResources = viewModel.uploadResources.toList(),
            inputViewModel = viewModel,
            date = memoDate,
            onDateClick = ::openDateTimeDialog,
            onDateClear = if (memoIdentifier == null && autosaveIdentifier == null) {
                { memoDateMillis = null }
            } else {
                null
            },
            location = locationState.value,
            onLocationClick = { showLocationDialog = true }
        )
    }

    if (showDateTimeDialog) {
        MemoDateTimeDialog(
            initialDate = Instant.ofEpochMilli(datePickerInitialMillis ?: Instant.now().toEpochMilli()),
            onConfirm = { picked ->
                memoDateMillis = picked.toEpochMilli()
                showDateTimeDialog = false
            },
            onDismiss = { showDateTimeDialog = false }
        )
    }

    if (showLocationDialog) {
        MemoLocationDialog(
            location = locationState.value,
            onConfirm = {
                locationState = MemoLocationChange(it)
                showLocationDialog = false
            },
            onDismiss = { showLocationDialog = false }
        )
    }

    if (showExitConfirmation) {
        SaveChangesDialog(
            onSave = {
                showExitConfirmation = false
                submit()
            },
            onDiscard = {
                showExitConfirmation = false
                exiting = true
                text = TextFieldValue("")
                locationState = MemoLocationChange(null)
                memoDateMillis = null
                if (memoIdentifier == null && shareContent == null) viewModel.updateDraft("")
                backStack.popBackStackIfLifecycleIsResumed(lifecycleOwner)
            },
            onDismiss = {
                showExitConfirmation = false
            }
        )
    }

    LaunchedEffect(Unit) {
        viewModel.autosaveIdentifier = autosaveIdentifier
        viewModel.uploadResources.clear()
        val initialRow = memo ?: (memoIdentifier ?: autosaveIdentifier)?.let { viewModel.loadMemo(it) }
        when {
            initialRow != null -> {
                viewModel.uploadResources.addAll(initialRow.resources)
                initialContent = initialRow.content
                // Adopt the database row if the list copy was stale and nothing was edited yet
                val fresh = viewModel.loadMemo(initialRow.identifier) ?: initialRow
                if (!editorRestored && (memo == null || isUntouchedExistingMemo())) {
                    baseline = fresh
                    initialContent = fresh.content
                    currentVisibility = fresh.visibility
                    locationState = MemoLocationChange(fresh.location)
                    memoDateMillis = fresh.date.toEpochMilli()
                    viewModel.uploadResources.clear()
                    viewModel.uploadResources.addAll(fresh.resources)
                    text = TextFieldValue(fresh.content, TextRange(fresh.content.length))
                }
                baseline = fresh
            }

            shareContent != null && !editorRestored -> {
                text = TextFieldValue(shareContent.text, TextRange(shareContent.text.length))
                for (item in shareContent.images) {
                    uploadImage(item)
                }
            }

            else -> {
                // After process death with an autosaved row, the restored text is newer than the draft
                if (autosaveIdentifier == null && !editorRestored) {
                    if (locationState.value == null) locationState = MemoLocationChange(viewModel.draftLocation.first())
                    viewModel.draft.first()?.let {
                        text = TextFieldValue(it, TextRange(it.length))
                    }
                }
            }
        }
        editorRestored = true
        initialized = true
        delay(300)
        focusRequester.requestFocus()
    }

    // Restarts per change; a restart cancels a previous run still waiting for the autosave mutex,
    // so at most one write runs and one (the newest) waits.
    LaunchedEffect(initialized, autosaveEnabled, text.text, currentVisibility, locationState.value, memoDateMillis, viewModel.uploadResources.size) {
        if (!initialized || !autosaveEnabled) {
            return@LaunchedEffect
        }
        autosaveIdentifier = autosaveIdentifier ?: viewModel.autosaveIdentifier
        if (autosaveIdentifier == null && text.text.isEmpty() && viewModel.uploadResources.isEmpty()) {
            return@LaunchedEffect
        }
        if (isUntouchedExistingMemo()) {
            return@LaunchedEffect
        }
        autosaveDirty = true
        viewModel.autosave(
            text.text,
            currentVisibility,
            extractCustomTags(text.text).toList(),
            clearDraftOnCreate = shareContent == null,
            location = locationState.value,
            createdAt = memoDate
        ).suspendOnSuccess {
            autosaveIdentifier = data.identifier
        }
    }

    // Leaving the app: rewrite the latest text and push it now. The deferred push only lives as long
    // as the process, and the app lock tears this page down on return without calling handleExit.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && autosaveEnabled && autosaveDirty && !exiting) {
                viewModel.flushAutosaveInBackground(
                    text.text,
                    currentVisibility,
                    extractCustomTags(text.text).toList(),
                    clearDraftOnCreate = shareContent == null,
                    location = locationState.value,
                    createdAt = memoDate
                )
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (autosaveEnabled) {
                // Already flushed by submit/handleExit; a system-initiated dispose leaves needsSync
                // set, so the deferred push or the next sync uploads the row.
                return@onDispose
            }
            if (memoIdentifier == null && baseline == null && shareContent == null && initialized && !exiting) {
                viewModel.updateDraft(text.text, locationState.value)
            }
        }
    }
}
