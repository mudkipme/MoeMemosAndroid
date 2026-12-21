package me.mudkip.moememos.data.repository

import com.skydoves.sandwich.ApiResponse
import com.skydoves.sandwich.getOrNull
import com.skydoves.sandwich.mapSuccess
import com.skydoves.sandwich.onSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonPrimitive
import me.mudkip.moememos.data.api.MemosV1Api
import me.mudkip.moememos.data.api.MemosV1CreateMemoRequest
import me.mudkip.moememos.data.api.MemosV1Memo
import me.mudkip.moememos.data.api.MemosV1Resource
import me.mudkip.moememos.data.api.MemosV1State
import me.mudkip.moememos.data.api.MemosVisibility
import me.mudkip.moememos.data.api.UpdateMemoRequest
import me.mudkip.moememos.data.constant.MoeMemosException
import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.data.model.Memo
import me.mudkip.moememos.data.model.MemoLocation
import me.mudkip.moememos.data.model.MemoLocationChange
import me.mudkip.moememos.data.model.MemoVisibility
import me.mudkip.moememos.data.model.Resource
import me.mudkip.moememos.data.model.User
import okhttp3.MediaType
import java.time.Instant

private const val PAGE_SIZE = 200

data class CommentThread(
    val parent: Memo,
    val comments: List<Memo>,
    internal val usesParentField: Boolean,
    internal val space: String?,
)

class MemosV1Repository(
    private val memosApi: MemosV1Api,
    private val account: Account.MemosV1
): RemoteRepository() {
    private val remoteUserIdentifier = account.info.remoteIdentifier

    private fun convertResource(resource: MemosV1Resource): Resource {
        return Resource(
            remoteId = requireNotNull(resource.name),
            date = resource.createTime ?: Instant.now(),
            filename = resource.filename ?: "",
            uri = resource.uri(account.info.host).toString(),
            mimeType = resource.type
        )
    }

    private fun convertMemo(memo: MemosV1Memo): Memo {
        return Memo(
            remoteId = memo.name,
            content = memo.content ?: "",
            date = memo.createTime ?: Instant.now(),
            pinned = memo.pinned ?: false,
            visibility = memo.visibility?.toMemoVisibility() ?: MemoVisibility.PRIVATE,
            resources = memo.attachments?.map { convertResource(it) } ?: emptyList(),
            tags = emptyList(),
            archived = memo.state == MemosV1State.ARCHIVED,
            updatedAt = memo.updateTime,
            location = memo.location,
            commentCount = memo.commentCount ?: memo.relations.count {
                it.type == "COMMENT" && it.relatedMemo?.name == memo.name
            },
        )
    }

    private suspend fun listMemosByFilter(state: MemosV1State, filter: String): ApiResponse<List<Memo>> {
        var nextPageToken = ""
        val memos = arrayListOf<Memo>()

        do {
            val resp = memosApi.listMemos(PAGE_SIZE, nextPageToken, state, filter)
                .onSuccess { nextPageToken = data.nextPageToken.orEmpty() }
                .mapSuccess { this.memos.filter { it.parent.isNullOrEmpty() }.map { convertMemo(it) } }
            if (resp is ApiResponse.Success) {
                memos.addAll(resp.data)
            } else {
                return resp
            }
        } while (nextPageToken.isNotEmpty())
        return ApiResponse.Success(memos)
    }

    private fun getId(identifier: String): String {
        return identifier.substringBefore('|').substringAfterLast('/')
    }

    private fun getName(identifier: String): String {
        return identifier.substringBefore('|')
    }

    private suspend fun listCurrentUserMemos(state: MemosV1State): ApiResponse<List<Memo>> {
        return listMemosByFilter(state, "creator == \"$remoteUserIdentifier\"")
    }

    override suspend fun listMemos(): ApiResponse<List<Memo>> {
        return listCurrentUserMemos(MemosV1State.NORMAL)
    }

    override suspend fun listArchivedMemos(): ApiResponse<List<Memo>> {
        return listCurrentUserMemos(MemosV1State.ARCHIVED)
    }

    override suspend fun listWorkspaceMemos(
        pageSize: Int,
        pageToken: String?
    ): ApiResponse<Pair<List<Memo>, String?>> {
        var token = pageToken
        do {
            val response = memosApi.listMemos(pageSize, token, filter = "visibility in [\"PUBLIC\", \"PROTECTED\"]")
            val page = when (response) {
                is ApiResponse.Success -> response.data
                is ApiResponse.Failure -> return response.propagate()
            }
            val memos = page.memos.filter { it.parent.isNullOrEmpty() }
            token = page.nextPageToken?.ifEmpty { null }
            if (memos.isNotEmpty()) return ApiResponse.Success(withCreators(memos) to token)
        } while (token != null)
        return ApiResponse.Success(emptyList<Memo>() to null)
    }

    private suspend fun withCreators(memos: List<MemosV1Memo>): List<Memo> {
        val creators = coroutineScope {
            memos.mapNotNull { it.creator }.distinct().map { name ->
                async {
                    val user = memosApi.getUser(getId(name)).getOrNull()
                    name to User(
                        name,
                        user?.displayName?.takeIf { it.isNotBlank() } ?: user?.username ?: getId(name),
                        user?.createTime ?: Instant.now(),
                    )
                }
            }.awaitAll().toMap()
        }
        return memos.map { convertMemo(it).copy(creator = creators[it.creator]) }
    }

    suspend fun loadComments(remoteId: String): ApiResponse<CommentThread> {
        val response = memosApi.getMemo(getId(remoteId))
        val parent = when (response) {
            is ApiResponse.Success -> response.data
            is ApiResponse.Failure -> return response.propagate()
        }
        // 26.11.2 replaced /comments with parent on memos and always emits commentCount, even at zero.
        val usesParent = parent.commentCount != null
        val comments = mutableListOf<MemosV1Memo>()
        var token: String? = null
        do {
            val page = if (usesParent) {
                memosApi.listMemos(PAGE_SIZE, token, filter = "parent == ${JsonPrimitive(parent.name)}")
            } else {
                memosApi.listComments(getId(parent.name), PAGE_SIZE, token)
            }
            val data = when (page) {
                is ApiResponse.Success -> page.data
                is ApiResponse.Failure -> return page.propagate()
            }
            comments.addAll(data.memos)
            token = data.nextPageToken
        } while (!token.isNullOrEmpty())

        val memos = withCreators(listOf(parent) + comments)
        return ApiResponse.Success(
            CommentThread(memos.first(), memos.drop(1).sortedByDescending { it.date }, usesParent, parent.space)
        )
    }

    suspend fun postComment(thread: CommentThread, content: String): ApiResponse<Memo> {
        val parent = thread.parent
        val request = MemosV1CreateMemoRequest(
            content = content,
            visibility = MemosVisibility.fromMemoVisibility(parent.visibility),
            attachments = null,
            parent = parent.remoteId.takeIf { thread.usesParentField },
            space = thread.space.takeIf { parent.visibility == MemoVisibility.SPACE },
        )
        val response = if (thread.usesParentField) {
            memosApi.createMemo(request)
        } else {
            memosApi.createComment(getId(parent.remoteId), request)
        }
        return response.mapSuccess { convertMemo(this).copy(creator = account.toUser()) }
    }

    suspend fun deleteComment(comment: Memo): ApiResponse<Unit> {
        if (comment.creator?.identifier != remoteUserIdentifier) {
            return ApiResponse.exception(MoeMemosException.invalidParameter)
        }
        return deleteMemo(comment.remoteId)
    }

    override suspend fun createMemo(
        content: String,
        visibility: MemoVisibility,
        resourceRemoteIds: List<String>,
        tags: List<String>?,
        createdAt: Instant?,
        location: MemoLocation?
    ): ApiResponse<Memo> {
        val resp = memosApi.createMemo(
            MemosV1CreateMemoRequest(
                content = content,
                visibility = MemosVisibility.fromMemoVisibility(visibility),
                attachments = resourceRemoteIds.map { MemosV1Resource(name = getName(it)) },
                createTime = createdAt,
                location = location
            )
        )
            .mapSuccess { convertMemo(this) }
        return resp
    }

    override suspend fun updateMemo(
        remoteId: String,
        content: String?,
        resourceRemoteIds: List<String>?,
        visibility: MemoVisibility?,
        tags: List<String>?,
        pinned: Boolean?,
        archived: Boolean?,
        createdAt: Instant?,
        location: MemoLocationChange?
    ): ApiResponse<Memo> {
        val request = UpdateMemoRequest(
            content = content,
            visibility = visibility?.let { MemosVisibility.fromMemoVisibility(it) },
            pinned = pinned,
            state = archived?.let { isArchived -> if (isArchived) MemosV1State.ARCHIVED else MemosV1State.NORMAL },
            createTime = createdAt,
            updateTime = Instant.now(),
            attachments = resourceRemoteIds?.map { MemosV1Resource(name = getName(it)) },
            location = location?.value
        )
        val resp = memosApi.updateMemo(
            getId(remoteId), request,
            updateMask = if (location != null) request.updateMask(includeLocation = true) else null
        ).mapSuccess { convertMemo(this) }
        return resp
    }

    override suspend fun deleteMemo(remoteId: String): ApiResponse<Unit> {
        return memosApi.deleteMemo(getId(remoteId))
    }

    override suspend fun listResources(): ApiResponse<List<Resource>> {
        return memosApi.listResources().mapSuccess { this.attachments.map { convertResource(it) } }
    }

    override suspend fun createResource(
        filename: String,
        type: MediaType?,
        contentLength: Long?,
        openInputStream: () -> java.io.InputStream,
        memoRemoteId: String?
    ): ApiResponse<Resource> {
        val requestBody = StreamingBase64JsonRequestBody(
            filename = filename,
            type = type?.toString() ?: "application/octet-stream",
            memo = memoRemoteId?.let { getName(it) },
            contentLength = contentLength,
            openInputStream = openInputStream
        )
        return memosApi.createResource(requestBody).mapSuccess { convertResource(this) }
    }

    override suspend fun deleteResource(remoteId: String): ApiResponse<Unit> {
        return memosApi.deleteResource(getId(remoteId))
    }

    override suspend fun getCurrentUser(): ApiResponse<User> {
        val resp = memosApi.getCurrentUser().mapSuccess {
            if (user == null) {
                throw MoeMemosException.notLogin
            }
            User(
                user.name,
                user.displayName ?: user.username,
                user.createTime ?: Instant.now(),
                avatarUrl = user.avatarUrl
            )
        }
        if (resp !is ApiResponse.Success) {
            return resp
        }

        return memosApi.getUserSetting(getId(resp.data.identifier)).mapSuccess {
            resp.data.copy(
                defaultVisibility = generalSetting?.memoVisibility?.toMemoVisibility() ?: MemoVisibility.PRIVATE
            )
        }
    }
}

private fun ApiResponse.Failure<*>.propagate(): ApiResponse<Nothing> = when (this) {
    is ApiResponse.Failure.Error -> ApiResponse.Failure.Error(payload)
    is ApiResponse.Failure.Exception -> ApiResponse.Failure.Exception(throwable)
}
