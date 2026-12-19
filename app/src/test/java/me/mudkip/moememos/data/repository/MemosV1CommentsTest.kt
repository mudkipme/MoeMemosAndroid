package me.mudkip.moememos.data.repository

import com.skydoves.sandwich.ApiResponse
import com.skydoves.sandwich.getOrThrow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import me.mudkip.moememos.data.api.ListMemosResponse
import me.mudkip.moememos.data.api.MemosV1Api
import me.mudkip.moememos.data.api.MemosV1CreateMemoRequest
import me.mudkip.moememos.data.api.MemosV1Memo
import me.mudkip.moememos.data.api.MemosV1User
import me.mudkip.moememos.data.api.MemosVisibility
import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.data.model.MemosAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class MemosV1CommentsTest {
    private val account = Account.MemosV1(MemosAccount(remoteIdentifier = "users/me", name = "Me"))
    private val other = MemosV1Memo(name = "memos/child", creator = "users/other", parent = "memos/root")

    private fun repository(handle: (String, Array<out Any?>) -> Any): MemosV1Repository {
        val api = Proxy.newProxyInstance(
            MemosV1Api::class.java.classLoader, arrayOf(MemosV1Api::class.java)
        ) { _, method, args ->
            if (method.name == "getUser") ApiResponse.Success(MemosV1User("users/other", username = "other"))
            else handle(method.name, args)
        } as MemosV1Api
        return MemosV1Repository(api, account)
    }

    @Test fun nestedReplyUsesDirectParentAndSpaceEvenWhenCommentCountIsZero() = runTest {
        val parent = other.copy(visibility = MemosVisibility.SPACE, space = "spaces/team", commentCount = 0)
        val repo = repository { method, args ->
            when (method) {
                "getMemo" -> ApiResponse.Success(parent)
                "listMemos" -> {
                    assertEquals("parent == \"memos/child\"", args[3])
                    ApiResponse.Success(ListMemosResponse(emptyList()))
                }
                "createMemo" -> {
                    val body = args[0] as MemosV1CreateMemoRequest
                    assertEquals("memos/child", body.parent)
                    assertEquals("spaces/team", body.space)
                    assertEquals(MemosVisibility.SPACE, body.visibility)
                    assertEquals("Hello", body.content)
                    ApiResponse.Success(MemosV1Memo("memos/reply", creator = "users/me"))
                }
                "deleteMemo" -> {
                    assertEquals("reply", args[0])
                    ApiResponse.Success(Unit)
                }
                else -> error(method)
            }
        }
        val thread = repo.loadComments(parent.name).getOrThrow()
        val reply = repo.postComment(thread, "Hello").getOrThrow()
        assertEquals("users/me", reply.creator?.identifier)
        repo.deleteComment(reply).getOrThrow()
    }

    @Test fun legacyRoutesReadBothResponseNamesAndOnlyCountIncomingComments() = runTest {
        val root = Json.decodeFromString<MemosV1Memo>("""{
            "name":"memos/root","visibility":"PROTECTED","relations":[
                {"type":"COMMENT","relatedMemo":{"name":"memos/root"}},
                {"type":"COMMENT","relatedMemo":{"name":"memos/other"}},
                {"type":"REFERENCE","relatedMemo":{"name":"memos/root"}}
            ]
        }""")
        val repo = repository { method, args ->
            when (method) {
                "getMemo" -> ApiResponse.Success(root)
                "listComments" -> {
                    assertEquals("root", args[0])
                    val page = if (args[2] == null) {
                        """{"memos":[{"name":"memos/a","creator":"users/other"}],"nextPageToken":"more"}"""
                    } else {
                        assertEquals("more", args[2])
                        """{"comments":[{"name":"memos/b","creator":"users/other"}]}"""
                    }
                    ApiResponse.Success(Json.decodeFromString<ListMemosResponse>(page))
                }
                "createComment" -> {
                    assertEquals("root", args[0])
                    val body = args[1] as MemosV1CreateMemoRequest
                    assertNull(body.parent)
                    assertEquals(MemosVisibility.PROTECTED, body.visibility)
                    ApiResponse.Success(MemosV1Memo("memos/new"))
                }
                else -> error(method)
            }
        }
        val thread = repo.loadComments(root.name).getOrThrow()
        assertEquals(1, thread.parent.commentCount)
        assertEquals(2, thread.comments.size)
        assertTrue(repo.deleteComment(thread.comments.first()) is ApiResponse.Failure)
        assertEquals("memos/new", repo.postComment(thread, "Hello").getOrThrow().remoteId)
    }

    @Test fun exploreAndSyncExcludeCommentsAndKeepTheServersCount() = runTest {
        val root = MemosV1Memo(name = "memos/root", commentCount = 4)
        val repo = repository { method, args ->
            assertEquals("listMemos", method)
            if (args[1] == null) {
                ApiResponse.Success(ListMemosResponse(listOf(other), "next"))
            } else {
                ApiResponse.Success(ListMemosResponse(listOf(other, root)))
            }
        }
        assertEquals(4, repo.listWorkspaceMemos(20, null).getOrThrow().first.single().commentCount)
        assertEquals(root.name, repo.listMemos().getOrThrow().single().remoteId)
    }
}
