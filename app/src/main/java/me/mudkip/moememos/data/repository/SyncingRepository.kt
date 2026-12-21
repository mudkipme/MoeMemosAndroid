package me.mudkip.moememos.data.repository

import android.net.Uri
import androidx.core.net.toUri
import com.skydoves.sandwich.ApiResponse
import com.skydoves.sandwich.StatusCode
import com.skydoves.sandwich.getOrNull
import com.skydoves.sandwich.retrofit.statusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.mudkip.moememos.R
import me.mudkip.moememos.data.constant.MoeMemosException
import me.mudkip.moememos.data.local.FileStorage
import me.mudkip.moememos.data.local.dao.MemoDao
import me.mudkip.moememos.data.local.entity.MemoEntity
import me.mudkip.moememos.data.local.entity.MemoWithResources
import me.mudkip.moememos.data.local.entity.ResourceEntity
import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.data.model.Memo
import me.mudkip.moememos.data.model.MemoLocation
import me.mudkip.moememos.data.model.MemoLocationChange
import me.mudkip.moememos.data.model.MemoVisibility
import me.mudkip.moememos.data.model.Resource
import me.mudkip.moememos.data.model.SyncStatus
import me.mudkip.moememos.data.model.User
import me.mudkip.moememos.ext.getErrorMessage
import me.mudkip.moememos.ext.string
import me.mudkip.moememos.util.extractCustomTags
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import java.io.File
import java.time.Instant
import java.util.UUID

class SyncingRepository(
    private val memoDao: MemoDao,
    private val fileStorage: FileStorage,
    private val remoteRepository: RemoteRepository,
    private val account: Account,
    deferredPushDelayMillis: Long = 2000,
    private val onUserSynced: suspend (User) -> Unit = {},
) : AbstractMemoRepository() {
    private data class UploadedResourcesResult(
        val remoteResourceIds: List<String>,
        val failedUploads: Int
    )

    private val accountKey = account.accountKey()
    private var currentUser: User = account.toUser()
    private val operationMutex = Mutex()
    private val operationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val deferredPushes = DeferredPushScheduler(operationScope, deferredPushDelayMillis) { identifier ->
        if (memoDao.getMemoById(identifier, accountKey)?.needsSync == true) {
            enqueuePushMemo(identifier)
        }
    }
    private var pendingDetailedSyncError: String? = null
    private val _syncStatus = MutableStateFlow(SyncStatus())
    override val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    init {
        operationScope.launch {
            refreshUnsyncedCount()
        }
    }

    override fun observeMemos(): Flow<List<MemoEntity>> {
        return memoDao.observeAllMemos(accountKey).map { memos ->
            memos.map { it.toMemoEntity() }
        }
    }

    override suspend fun listMemos(): ApiResponse<List<MemoEntity>> {
        return try {
            val memos = memoDao.getAllMemos(accountKey).map { withResources(it) }
            ApiResponse.Success(memos)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun getMemo(identifier: String): MemoEntity? {
        return memoDao.getMemoById(identifier, accountKey)?.let { withResources(it) }
    }

    override suspend fun listArchivedMemos(): ApiResponse<List<MemoEntity>> {
        return try {
            val memos = memoDao.getArchivedMemos(accountKey)
                .filterNot { it.isDeleted }
                .map { withResources(it) }
            ApiResponse.Success(memos)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun createMemo(
        content: String,
        visibility: MemoVisibility,
        resources: List<ResourceEntity>,
        tags: List<String>?,
        deferPush: Boolean,
        location: MemoLocation?,
        createdAt: Instant?
    ): ApiResponse<MemoEntity> {
        return try {
            val now = Instant.now()
            val localMemo = MemoEntity(
                identifier = UUID.randomUUID().toString(),
                remoteId = null,
                accountKey = accountKey,
                content = content,
                location = location,
                date = createdAt ?: now,
                visibility = visibility,
                pinned = false,
                archived = false,
                needsSync = true,
                isDeleted = false,
                lastModified = now,
                lastSyncedAt = null
            )
            memoDao.insertMemo(localMemo)

            resources.forEach { resource ->
                memoDao.attachResourceToMemo(resource, localMemo.identifier, accountKey)
            }

            refreshUnsyncedCount()
            if (deferPush) {
                deferredPushes.schedule(localMemo.identifier)
            } else {
                enqueuePushMemo(localMemo.identifier)
            }
            ApiResponse.Success(withResources(localMemo))
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun updateMemo(
        identifier: String,
        content: String?,
        resources: List<ResourceEntity>?,
        visibility: MemoVisibility?,
        tags: List<String>?,
        pinned: Boolean?,
        deferPush: Boolean,
        location: MemoLocationChange?,
        createdAt: Instant?
    ): ApiResponse<MemoEntity> {
        return try {
            var updatedMemo: MemoEntity
            // Compare-and-set so a push reconcile landing between the read and the write (it records
            // remoteId) is not overwritten with the stale copy, which would re-create the memo remotely.
            do {
                val existingMemo = memoDao.getMemoById(identifier, accountKey)
                    ?: return ApiResponse.Failure.Exception(Exception(R.string.memo_not_found.string))

                updatedMemo = existingMemo.copy(
                    content = content ?: existingMemo.content,
                    location = if (location != null) location.value else existingMemo.location,
                    date = createdAt ?: existingMemo.date,
                    visibility = visibility ?: existingMemo.visibility,
                    pinned = pinned ?: existingMemo.pinned,
                    needsSync = true,
                    isDeleted = false,
                    lastModified = nextLastModified(existingMemo)
                )
            } while (!memoDao.insertMemoIfUnchanged(updatedMemo, existingMemo.lastModified))

            if (resources != null) {
                val existingResources = memoDao.getMemoResources(identifier, accountKey)
                val incomingIds = resources.mapTo(hashSetOf()) { it.identifier }
                existingResources.forEach { existing ->
                    if (existing.identifier !in incomingIds) {
                        deleteLocalFile(existing)
                        memoDao.deleteResource(existing)
                    }
                }
                resources.forEach { resource ->
                    memoDao.attachResourceToMemo(resource, identifier, accountKey)
                }
            }

            refreshUnsyncedCount()
            if (deferPush) {
                deferredPushes.schedule(updatedMemo.identifier)
            } else {
                enqueuePushMemo(updatedMemo.identifier)
            }
            ApiResponse.Success(withResources(updatedMemo))
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun flushPendingPush(identifier: String) {
        deferredPushes.flush(identifier)
    }

    override suspend fun deleteMemo(identifier: String): ApiResponse<Unit> {
        return try {
            val memo = memoDao.getMemoById(identifier, accountKey)
                ?: return ApiResponse.Failure.Exception(Exception(R.string.memo_not_found.string))
            memoDao.insertMemo(
                memo.copy(
                    isDeleted = true,
                    needsSync = true,
                    lastModified = Instant.now()
                )
            )
            refreshUnsyncedCount()
            deferredPushes.cancel(identifier)
            enqueuePushMemo(identifier)
            ApiResponse.Success(Unit)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun archiveMemo(identifier: String): ApiResponse<Unit> {
        return try {
            val memo = memoDao.getMemoById(identifier, accountKey)
                ?: return ApiResponse.Failure.Exception(Exception(R.string.memo_not_found.string))
            memoDao.insertMemo(
                memo.copy(
                    archived = true,
                    needsSync = true,
                    lastModified = Instant.now()
                )
            )
            refreshUnsyncedCount()
            enqueuePushMemo(identifier)
            ApiResponse.Success(Unit)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun restoreMemo(identifier: String): ApiResponse<Unit> {
        return try {
            val memo = memoDao.getMemoById(identifier, accountKey)
                ?: return ApiResponse.Failure.Exception(Exception(R.string.memo_not_found.string))
            memoDao.insertMemo(
                memo.copy(
                    archived = false,
                    needsSync = true,
                    lastModified = Instant.now()
                )
            )
            refreshUnsyncedCount()
            enqueuePushMemo(identifier)
            ApiResponse.Success(Unit)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun listTags(): ApiResponse<List<String>> {
        return try {
            val tags = memoDao.getAllMemos(accountKey)
                .asSequence()
                .flatMap { extractCustomTags(it.content).asSequence() }
                .filter { it.isNotBlank() }
                .toSet()
                .sorted()
            ApiResponse.Success(tags)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun listResources(): ApiResponse<List<ResourceEntity>> {
        return try {
            val resources = memoDao.getAllResources(accountKey)
            ApiResponse.Success(resources)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun createResource(
        filename: String,
        type: MediaType?,
        contentUri: Uri,
        memoIdentifier: String?
    ): ApiResponse<ResourceEntity> {
        return try {
            val uri = fileStorage.saveFile(
                accountKey = accountKey,
                sourceUri = contentUri,
                filename = UUID.randomUUID().toString() + "_" + filename
            )
            val resource = ResourceEntity(
                identifier = UUID.randomUUID().toString(),
                remoteId = null,
                accountKey = accountKey,
                date = Instant.now(),
                filename = filename,
                uri = uri.toString(),
                localUri = uri.toString(),
                mimeType = type?.toString(),
                memoId = memoIdentifier
            )
            memoDao.insertResource(resource)
            if (!memoIdentifier.isNullOrBlank()) {
                memoDao.getMemoById(memoIdentifier, accountKey)?.let { memo ->
                    memoDao.insertMemo(
                        memo.copy(
                            needsSync = true,
                            lastModified = Instant.now()
                        )
                    )
                }
                enqueuePushMemo(memoIdentifier)
            } else {
                enqueuePushResource(resource.identifier)
            }
            refreshUnsyncedCount()
            ApiResponse.Success(resource)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun deleteResource(identifier: String): ApiResponse<Unit> {
        return try {
            val resource = memoDao.getResourceById(identifier, accountKey)
                ?: return ApiResponse.Failure.Exception(Exception(R.string.resource_not_found.string))

            val memoId = resource.memoId
            deleteLocalFile(resource)
            memoDao.deleteResource(resource)

            if (!memoId.isNullOrBlank()) {
                memoDao.getMemoById(memoId, accountKey)?.let { memo ->
                    memoDao.insertMemo(
                        memo.copy(
                            needsSync = true,
                            lastModified = Instant.now()
                        )
                    )
                }
            }

            resource.remoteId?.let { remoteId ->
                enqueueDeleteRemoteResource(remoteId)
            }
            if (!memoId.isNullOrBlank()) {
                enqueuePushMemo(memoId)
            }
            refreshUnsyncedCount()
            ApiResponse.Success(Unit)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun cacheResourceFile(identifier: String, downloadedUri: Uri): ApiResponse<Unit> {
        return try {
            val resource = memoDao.getResourceById(identifier, accountKey)
                ?: return ApiResponse.Failure.Exception(Exception(R.string.resource_not_found.string))
            val existingLocal = existingLocalUri(resource)
            if (existingLocal != null) {
                return ApiResponse.Success(Unit)
            }

            val sourcePath = downloadedUri.path ?: return ApiResponse.Failure.Exception(Exception(R.string.invalid_downloaded_file.string))
            val sourceFile = File(sourcePath)
            if (!sourceFile.exists()) {
                return ApiResponse.Failure.Exception(Exception(R.string.downloaded_file_not_exist.string))
            }

            val canonical = fileStorage.saveFile(
                accountKey = accountKey,
                input = sourceFile.inputStream(),
                filename = "${resource.identifier}_${resource.filename}"
            ).toString()

            resource.localUri?.takeIf { it != canonical }?.let { oldLocal ->
                val oldUri = oldLocal.toUri()
                if (oldUri.scheme == "file") {
                    fileStorage.deleteFile(oldUri)
                }
            }

            val updatedUri = if (resource.remoteId == null && resource.uri.toUri().scheme == "file") {
                canonical
            } else {
                resource.uri
            }
            memoDao.insertResource(
                resource.copy(
                    uri = updatedUri,
                    localUri = canonical
                )
            )
            ApiResponse.Success(Unit)
        } catch (e: Exception) {
            ApiResponse.Failure.Exception(e)
        }
    }

    override suspend fun getCurrentUser(): ApiResponse<User> {
        return ApiResponse.Success(currentUser)
    }

    override suspend fun sync(): ApiResponse<Unit> {
        return operationMutex.withLock {
            setSyncing(true)
            pendingDetailedSyncError = null
            try {
                val result = syncInternal()
                if (result is ApiResponse.Success) {
                    setSyncError(null)
                } else {
                    setSyncError(result.getErrorMessage())
                }
                refreshUnsyncedCount()
                result
            } catch (e: Throwable) {
                val failure = ApiResponse.Failure.Exception(e)
                setSyncError(failure.getErrorMessage())
                refreshUnsyncedCount()
                failure
            } finally {
                setSyncing(false)
            }
        }
    }

    private suspend fun syncInternal(): ApiResponse<Unit> {
        val currentUserSync = refreshCurrentUserFromRemoteStrict()
        if (currentUserSync !is ApiResponse.Success) {
            return currentUserSync
        }

        val remoteNormal = remoteRepository.listMemos()
        if (remoteNormal !is ApiResponse.Success) {
            return remoteNormal.mapFailureToUnit()
        }

        val remoteArchived = remoteRepository.listArchivedMemos()
        if (remoteArchived !is ApiResponse.Success) {
            return remoteArchived.mapFailureToUnit()
        }

        val remoteMemos = remoteNormal.data + remoteArchived.data
        val remoteById = remoteMemos.associateBy { remoteMemoId(it) }

        var hadErrors = false
        var firstErrorMessage: String? = null
        fun recordFailure() {
            hadErrors = true
            if (firstErrorMessage == null) {
                firstErrorMessage = consumeDetailedSyncError()
            }
        }
        val localMemos = memoDao.getAllMemosForSync(accountKey)
        val localByRemoteId = localMemos.mapNotNull { memo ->
            memo.remoteId?.let { it to memo }
        }.toMap()

        for (remoteMemo in remoteMemos) {
            val remoteId = remoteMemoId(remoteMemo)
            // Re-read: the snapshot can be seconds old by now, and the editor keeps writing while a
            // sync runs (autosave). Writes below are also conditional on the row being unchanged.
            val local = localByRemoteId[remoteId]?.let { memoDao.getMemoById(it.identifier, accountKey) }

            if (local == null) {
                applyRemoteMemo(remoteMemo)
                continue
            }

            if (local.isDeleted) {
                if (!local.needsSync) {
                    applyRemoteMemo(remoteMemo, local.identifier, expectedLastModified = local.lastModified)
                    continue
                }

                val remoteChanged = hasRemoteChanged(local, remoteMemo)
                val equivalent = memoEquivalent(local, remoteMemo)
                if (remoteChanged || !equivalent) {
                    applyRemoteMemo(remoteMemo, local.identifier, expectedLastModified = local.lastModified)
                } else {
                    val deleted = remoteRepository.deleteMemo(remoteId)
                    if (deleted is ApiResponse.Success) {
                        permanentlyDeleteMemo(local.identifier)
                    } else {
                        recordFailure()
                    }
                }
                continue
            }

            val equivalent = memoEquivalent(local, remoteMemo)
            if (equivalent) {
                markSynced(local, remoteMemo)
                continue
            }

            val localChanged = local.needsSync
            val remoteChanged = hasRemoteChanged(local, remoteMemo)

            when {
                !localChanged -> applyRemoteMemo(remoteMemo, local.identifier, expectedLastModified = local.lastModified)
                !remoteChanged -> {
                    if (!pushLocalMemo(local.identifier)) {
                        recordFailure()
                    }
                }
                else -> {
                    if (!duplicateConflict(local, remoteMemo)) {
                        recordFailure()
                    }
                }
            }
        }

        val latestLocals = memoDao.getAllMemosForSync(accountKey)
        for (snapshot in latestLocals) {
            val local = memoDao.getMemoById(snapshot.identifier, accountKey) ?: continue
            if (local.remoteId != null && remoteById.containsKey(local.remoteId)) {
                continue
            }
            // A conflict copy (or concurrent push) can gain a remote ID after the server snapshot
            // was fetched. Its absence from that snapshot does not mean it was deleted remotely.
            if (local.remoteId != null && !localByRemoteId.containsKey(local.remoteId)) {
                continue
            }

            if (local.remoteId != null && !remoteById.containsKey(local.remoteId)) {
                if (local.isDeleted) {
                    permanentlyDeleteMemo(local.identifier)
                } else if (local.needsSync) {
                    if (!pushLocalMemo(local.identifier, forceCreate = true)) {
                        recordFailure()
                    }
                } else {
                    permanentlyDeleteMemo(local.identifier)
                }
                continue
            }

            if (local.remoteId == null) {
                if (local.isDeleted) {
                    permanentlyDeleteMemo(local.identifier)
                } else if (local.needsSync) {
                    if (!pushLocalMemo(local.identifier, forceCreate = true)) {
                        recordFailure()
                    }
                }
            }
        }

        return if (hadErrors) {
            ApiResponse.Failure.Exception(
                Exception(firstErrorMessage ?: R.string.sync_partial_failures.string)
            )
        } else {
            ApiResponse.Success(Unit)
        }
    }

    private suspend fun refreshCurrentUserFromRemoteStrict(): ApiResponse<Unit> {
        val remoteUser = try {
            remoteRepository.getCurrentUser()
        } catch (e: Throwable) {
            return ApiResponse.Failure.Exception(e)
        }

        return when (remoteUser) {
            is ApiResponse.Success -> {
                currentUser = remoteUser.data
                try {
                    onUserSynced(remoteUser.data)
                    ApiResponse.Success(Unit)
                } catch (e: Throwable) {
                    ApiResponse.Failure.Exception(e)
                }
            }
            is ApiResponse.Failure.Error -> {
                if (remoteUser.statusCode == StatusCode.Forbidden || remoteUser.statusCode == StatusCode.Unauthorized) {
                    ApiResponse.Failure.Exception(MoeMemosException.accessTokenInvalid)
                } else {
                    remoteUser.mapFailureToUnit()
                }
            }
            is ApiResponse.Failure.Exception -> remoteUser.mapFailureToUnit()
        }
    }

    private suspend fun pushLocalMemo(identifier: String, forceCreate: Boolean = false): Boolean {
        pendingDetailedSyncError = null
        val local = memoDao.getMemoById(identifier, accountKey) ?: return true

        if (local.isDeleted) {
            return if (local.remoteId != null) {
                val deleted = remoteRepository.deleteMemo(local.remoteId)
                if (deleted is ApiResponse.Success) {
                    permanentlyDeleteMemo(local.identifier)
                    true
                } else {
                    false
                }
            } else {
                permanentlyDeleteMemo(local.identifier)
                true
            }
        }

        val uploadedResources = ensureUploadedResources(local)
        if (uploadedResources.failedUploads > 0) {
            pendingDetailedSyncError = ATTACHMENT_UPLOAD_FAILED_MESSAGE
            return false
        }
        val remoteResourceIds = uploadedResources.remoteResourceIds

        return if (!forceCreate && local.remoteId != null) {
            val updated = remoteRepository.updateMemo(
                remoteId = local.remoteId,
                content = local.content,
                resourceRemoteIds = remoteResourceIds,
                visibility = local.visibility,
                pinned = local.pinned,
                archived = local.archived,
                createdAt = local.date,
                location = MemoLocationChange(local.location)
            )
            if (updated is ApiResponse.Success) {
                reconcileServerCreatedMemo(
                    local,
                    updated.data.copy(archived = local.archived)
                )
                true
            } else {
                false
            }
        } else {
            val created = remoteRepository.createMemo(
                content = local.content,
                visibility = local.visibility,
                resourceRemoteIds = remoteResourceIds,
                tags = null,
                createdAt = local.date,
                location = local.location
            )
            if (created !is ApiResponse.Success) {
                return false
            }

            val createdRemoteId = remoteMemoId(created.data)
            var remoteMemo = created.data.copy(remoteId = createdRemoteId)

            // Create cannot set pinned or archived; apply them right away so the memo keeps them
            if (local.pinned || local.archived) {
                val updated = remoteRepository.updateMemo(
                    remoteId = createdRemoteId,
                    content = local.content,
                    resourceRemoteIds = remoteResourceIds,
                    visibility = local.visibility,
                    pinned = local.pinned,
                    archived = local.archived,
                    location = MemoLocationChange(local.location)
                )
                if (updated !is ApiResponse.Success) {
                    // Keep the server linkage and needsSync: the next push is an update and retries
                    reconcileServerCreatedMemo(local, remoteMemo, keepLocal = true)
                    return false
                }
                remoteMemo = updated.data.copy(remoteId = createdRemoteId, archived = local.archived)
            }

            reconcileServerCreatedMemo(local, remoteMemo)
            true
        }
    }

    private suspend fun duplicateConflict(local: MemoEntity, remoteMemo: Memo): Boolean {
        val duplicateLocal = local.copy(
            identifier = UUID.randomUUID().toString(),
            remoteId = null,
            needsSync = true,
            isDeleted = false,
            lastSyncedAt = null,
            lastModified = Instant.now()
        )

        memoDao.insertMemo(duplicateLocal)
        memoDao.getMemoResources(local.identifier, accountKey).forEach { resource ->
            memoDao.insertResource(
                resource.copy(
                    identifier = UUID.randomUUID().toString(),
                    memoId = duplicateLocal.identifier
                )
            )
        }

        applyRemoteMemo(remoteMemo, local.identifier)
        return pushLocalMemo(duplicateLocal.identifier, forceCreate = true)
    }

    private suspend fun reconcileServerCreatedMemo(pushed: MemoEntity, remoteMemo: Memo, keepLocal: Boolean = false) {
        // Each write is conditional on the row being unchanged since it was read, so a local edit
        // landing in between (autosave writes on every keystroke) is never overwritten; retry instead.
        for (attempt in 1..MAX_RECONCILE_ATTEMPTS) {
            val current = memoDao.getMemoById(pushed.identifier, accountKey) ?: break
            val written = if (keepLocal || current.lastModified != pushed.lastModified) {
                // edited locally while the push was in flight: keep local fields, record server linkage
                memoDao.insertMemoIfUnchanged(
                    current.copy(
                        remoteId = remoteMemoId(remoteMemo),
                        lastSyncedAt = remoteMemo.updatedAt ?: remoteMemo.date,
                        needsSync = true
                    ),
                    current.lastModified
                )
            } else {
                applyRemoteMemo(
                    remoteMemo,
                    preferredLocalIdentifier = pushed.identifier,
                    keepPendingResources = true,
                    expectedLastModified = pushed.lastModified
                )
            }
            if (written) {
                return
            }
        }
        if (!keepLocal) {
            applyRemoteMemo(remoteMemo, preferredLocalIdentifier = pushed.identifier, keepPendingResources = true)
        }
    }

    private suspend fun ensureUploadedResources(localMemo: MemoEntity): UploadedResourcesResult {
        val resources = memoDao.getMemoResources(localMemo.identifier, accountKey)
        val uploaded = arrayListOf<String>()
        var failedUploads = 0

        for (resource in resources) {
            val ensured = ensureUploadedResource(resource, localMemo.remoteId)
            if (ensured?.remoteId != null) {
                uploaded.add(ensured.remoteId)
            } else if (resource.remoteId == null) {
                failedUploads += 1
            }
        }

        return UploadedResourcesResult(uploaded, failedUploads)
    }

    private suspend fun ensureUploadedResource(
        resource: ResourceEntity,
        memoRemoteId: String?
    ): ResourceEntity? {
        if (resource.remoteId != null) {
            return resource
        }

        val uri = (resource.localUri ?: resource.uri).toUri()
        if (uri.scheme != "file") {
            return null
        }

        val path = uri.path ?: return null
        val file = File(path)
        if (!file.exists()) {
            return null
        }

        val uploaded = remoteRepository.createResource(
            filename = resource.filename,
            type = resource.mimeType?.toMediaTypeOrNull(),
            contentLength = file.length(),
            openInputStream = { file.inputStream() },
            memoRemoteId = memoRemoteId
        )

        val remoteResource = uploaded.getOrNull() ?: return null
        return memoDao.recordResourceUpload(
            identifier = resource.identifier,
            accountKey = accountKey,
            remoteId = remoteResourceId(remoteResource),
            uri = remoteResource.uri
        )
    }

    /**
     * Overwrites the local row with [remoteMemo]. With [expectedLastModified] the write only happens
     * if the row still has that lastModified; returns false when it was skipped for that reason.
     */
    private suspend fun applyRemoteMemo(
        remoteMemo: Memo,
        preferredLocalIdentifier: String? = null,
        keepPendingResources: Boolean = false,
        expectedLastModified: Instant? = null
    ): Boolean {
        val remoteId = remoteMemoId(remoteMemo)
        val current = memoDao.getMemoByRemoteId(remoteId, accountKey)
            ?: preferredLocalIdentifier?.let { memoDao.getMemoById(it, accountKey) }

        val localIdentifier = current?.identifier ?: UUID.randomUUID().toString()
        val remoteUpdatedAt = remoteMemo.updatedAt ?: remoteMemo.date

        val remoteEntity = MemoEntity(
            identifier = localIdentifier,
            remoteId = remoteId,
            accountKey = accountKey,
            content = remoteMemo.content,
            location = remoteMemo.location,
            date = remoteMemo.date,
            visibility = remoteMemo.visibility,
            pinned = remoteMemo.pinned,
            archived = remoteMemo.archived,
            needsSync = false,
            isDeleted = false,
            lastModified = remoteUpdatedAt,
            lastSyncedAt = remoteUpdatedAt
        )
        if (current != null && expectedLastModified != null) {
            if (!memoDao.insertMemoIfUnchanged(remoteEntity, expectedLastModified)) {
                return false
            }
        } else {
            memoDao.insertMemo(remoteEntity)
        }

        val currentResources = memoDao.getMemoResources(localIdentifier, accountKey)
        val remoteResourceIds = remoteMemo.resources.mapTo(hashSetOf()) { remoteResourceId(it) }
        currentResources.forEach { currentResource ->
            if (keepPendingResources && currentResource.remoteId == null) {
                return@forEach
            }
            if (currentResource.remoteId !in remoteResourceIds) {
                deleteLocalFile(currentResource)
                memoDao.deleteResource(currentResource)
            }
        }

        remoteMemo.resources.forEach { resource ->
            val remoteResourceId = remoteResourceId(resource)
            val existing = currentResources.firstOrNull { it.remoteId == remoteResourceId }
            val localResourceIdentifier = existing?.identifier ?: UUID.randomUUID().toString()
            val preferredLocalUri = when {
                existing?.localUri != null && File(existing.localUri.toUri().path ?: "").exists() -> existing.localUri
                existing != null && existing.uri.toUri().scheme == "file" && File(existing.uri.toUri().path ?: "").exists() -> existing.uri
                else -> null
            }
            memoDao.insertResource(
                ResourceEntity(
                    identifier = localResourceIdentifier,
                    remoteId = remoteResourceId,
                    accountKey = accountKey,
                    date = resource.date,
                    filename = resource.filename,
                    uri = resource.uri,
                    localUri = preferredLocalUri,
                    mimeType = resource.mimeType,
                    memoId = localIdentifier
                )
            )
        }
        return true
    }

    private suspend fun markSynced(local: MemoEntity, remoteMemo: Memo) {
        // Skipped if the row was edited after `local` was read: it keeps needsSync and gets pushed.
        memoDao.insertMemoIfUnchanged(
            local.copy(
                remoteId = remoteMemoId(remoteMemo),
                date = remoteMemo.date,
                needsSync = false,
                isDeleted = false,
                archived = remoteMemo.archived,
                lastSyncedAt = remoteMemo.updatedAt ?: remoteMemo.date
            ),
            local.lastModified
        )
    }

    private suspend fun memoEquivalent(local: MemoEntity, remote: Memo): Boolean {
        if (local.location != remote.location) {
            return false
        }
        if (local.date.epochSecond != remote.date.epochSecond) {
            return false
        }
        if (local.content != remote.content) {
            return false
        }
        if (local.pinned != remote.pinned) {
            return false
        }
        if (local.visibility != remote.visibility) {
            return false
        }
        if (local.archived != remote.archived) {
            return false
        }

        val localResources = memoDao.getMemoResources(local.identifier, accountKey)
        return resourceEntitySignature(localResources) == resourceModelSignature(remote.resources)
    }

    private fun hasRemoteChanged(local: MemoEntity, remote: Memo): Boolean {
        val remoteUpdatedAt = remote.updatedAt ?: remote.date
        val lastSyncedAt = local.lastSyncedAt ?: return true
        return remoteUpdatedAt != lastSyncedAt
    }

    private fun resourceEntitySignature(resources: List<ResourceEntity>): List<String> {
        return resources.map { resource ->
            resource.remoteId ?: "local:${resource.localUri ?: resource.uri}"
        }.sorted()
    }

    private fun resourceModelSignature(resources: List<Resource>): List<String> {
        return resources.map { resource ->
            resource.remoteId
        }.sorted()
    }

    private suspend fun pushLocalResource(identifier: String): Boolean {
        pendingDetailedSyncError = null
        val local = memoDao.getResourceById(identifier, accountKey) ?: return true
        val ensured = ensureUploadedResource(local, memoRemoteId = null)
            ?: run {
                pendingDetailedSyncError = ATTACHMENT_UPLOAD_FAILED_MESSAGE
                return false
            }
        return ensured.remoteId != null
    }

    private fun enqueuePushMemo(identifier: String, forceCreate: Boolean = false) {
        enqueueOperation(R.string.sync_memo_failed.string) {
            pushLocalMemo(identifier, forceCreate)
        }
    }

    private fun enqueuePushResource(identifier: String) {
        enqueueOperation(R.string.sync_resource_failed.string) {
            pushLocalResource(identifier)
        }
    }

    private fun enqueueDeleteRemoteResource(remoteId: String) {
        enqueueOperation(R.string.sync_delete_resource_failed.string) {
            remoteRepository.deleteResource(remoteId) is ApiResponse.Success
        }
    }

    private fun enqueueOperation(
        defaultErrorMessage: String,
        block: suspend () -> Boolean
    ) {
        operationScope.launch {
            operationMutex.withLock {
                setSyncing(true)
                try {
                    val success = block()
                    if (success) {
                        setSyncError(null)
                    } else {
                        setSyncError(consumeDetailedSyncError() ?: defaultErrorMessage)
                    }
                } catch (e: Throwable) {
                    setSyncError(e.localizedMessage ?: defaultErrorMessage)
                } finally {
                    refreshUnsyncedCount()
                    setSyncing(false)
                }
            }
        }
    }

    // Strictly after the stored value, so a compare-and-set on lastModified sees every local write
    // even when two land in the same millisecond (the column keeps millisecond precision).
    private fun nextLastModified(existing: MemoEntity): Instant {
        val now = Instant.now()
        val minimum = existing.lastModified.plusMillis(1)
        return if (now.isBefore(minimum)) minimum else now
    }

    private suspend fun refreshUnsyncedCount() {
        val count = memoDao.countUnsyncedMemos(accountKey)
        _syncStatus.update { it.copy(unsyncedCount = count) }
    }

    private fun setSyncing(syncing: Boolean) {
        _syncStatus.update { it.copy(syncing = syncing) }
    }

    private fun setSyncError(message: String?) {
        _syncStatus.update { it.copy(errorMessage = message) }
    }

    private fun consumeDetailedSyncError(): String? {
        val message = pendingDetailedSyncError
        pendingDetailedSyncError = null
        return message
    }

    private suspend fun withResources(memo: MemoEntity): MemoEntity {
        val resources = memoDao.getMemoResources(memo.identifier, accountKey)
        return memo.copy().also { it.resources = resources }
    }

    private suspend fun permanentlyDeleteMemo(identifier: String) {
        memoDao.getMemoById(identifier, accountKey)?.let { memo ->
            memoDao.getMemoResources(identifier, accountKey).forEach { resource ->
                deleteLocalFile(resource)
            }
            memoDao.deleteMemo(memo)
        }
    }

    private fun existingLocalUri(resource: ResourceEntity): Uri? {
        val local = resource.localUri ?: return null
        val uri = local.toUri()
        return if (uri.scheme == "file" && File(uri.path ?: "").exists()) uri else null
    }

    private fun deleteLocalFile(resource: ResourceEntity) {
        val uri = resource.localUri?.toUri()
            ?: resource.uri.toUri().takeIf { it.scheme == "file" }
        if (uri != null) {
            fileStorage.deleteFile(uri)
        }
    }

    private fun remoteMemoId(memo: Memo): String {
        return memo.remoteId.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("RemoteRepository must return memos with non-empty remoteId")
    }

    private fun remoteResourceId(resource: Resource): String {
        return resource.remoteId.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("RemoteRepository must return resources with non-empty remoteId")
    }

    private fun <T> ApiResponse<T>.mapFailureToUnit(): ApiResponse<Unit> {
        return when (this) {
            is ApiResponse.Success -> ApiResponse.Success(Unit)
            is ApiResponse.Failure.Error -> ApiResponse.Failure.Error(this.payload)
            is ApiResponse.Failure.Exception -> ApiResponse.Failure.Exception(this.throwable)
        }
    }

    override fun close() {
        operationScope.cancel()
    }

    companion object {
        private const val MAX_RECONCILE_ATTEMPTS = 5
        private val ATTACHMENT_UPLOAD_FAILED_MESSAGE: String
            get() = R.string.attachment_upload_failed.string
    }

}

private fun MemoWithResources.toMemoEntity(): MemoEntity {
    return memo.copy().also { it.resources = resources }
}
