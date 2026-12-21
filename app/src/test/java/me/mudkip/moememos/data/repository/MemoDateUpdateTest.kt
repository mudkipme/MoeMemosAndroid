package me.mudkip.moememos.data.repository

import com.skydoves.sandwich.ApiResponse
import kotlinx.coroutines.test.runTest
import me.mudkip.moememos.data.api.MemosV0Api
import me.mudkip.moememos.data.api.MemosV0Memo
import me.mudkip.moememos.data.api.MemosV0PatchMemoInput
import me.mudkip.moememos.data.api.MemosV1Api
import me.mudkip.moememos.data.api.MemosV1Memo
import me.mudkip.moememos.data.api.UpdateMemoRequest
import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.data.model.MemoLocationChange
import me.mudkip.moememos.data.model.MemosAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.Instant

class MemoDateUpdateTest {
    @Test fun memosV1UpdateMemoIncludesCreateTimeAndMask() = runTest {
        val targetDate = Instant.parse("2025-05-09T11:56:21Z")
        var updateRequest: UpdateMemoRequest? = null
        var updateMask: String? = null
        val api = Proxy.newProxyInstance(MemosV1Api::class.java.classLoader, arrayOf(MemosV1Api::class.java)) { _, method, args ->
            when (method.name) {
                "updateMemo" -> {
                    val request = args[1] as UpdateMemoRequest
                    updateRequest = request
                    updateMask = args[2] as String?
                    ApiResponse.Success(MemosV1Memo(name = "memos/a", createTime = request.createTime))
                }
                else -> error("Unexpected call: ${method.name}")
            }
        } as MemosV1Api
        val repository = MemosV1Repository(api, Account.MemosV1(MemosAccount(remoteIdentifier = "users/a")))

        val response = repository.updateMemo(
            remoteId = "memos/a",
            content = "updated",
            createdAt = targetDate,
            location = MemoLocationChange(null),
        )

        assertEquals(targetDate, updateRequest?.createTime)
        assertTrue("create_time" in updateMask.orEmpty().split(','))
        assertEquals(targetDate, (response as ApiResponse.Success).data.date)
    }

    @Test fun memosV0UpdateMemoSendsCreatedTs() = runTest {
        val targetDate = Instant.parse("2025-05-09T11:56:21Z")
        var patchInput: MemosV0PatchMemoInput? = null
        val api = Proxy.newProxyInstance(MemosV0Api::class.java.classLoader, arrayOf(MemosV0Api::class.java)) { _, method, args ->
            when (method.name) {
                "patchMemo" -> {
                    val input = args[1] as MemosV0PatchMemoInput
                    patchInput = input
                    ApiResponse.Success(
                        MemosV0Memo(
                            id = 42L,
                            createdTs = requireNotNull(input.createdTs),
                            creatorId = 1L,
                            content = "note",
                            pinned = false,
                            updatedTs = targetDate.epochSecond,
                        )
                    )
                }
                else -> error("Unexpected call: ${method.name}")
            }
        } as MemosV0Api
        val repository = MemosV0Repository(api, Account.MemosV0(MemosAccount(remoteIdentifier = "1")))

        val response = repository.updateMemo(remoteId = "42", createdAt = targetDate)

        assertEquals(targetDate.epochSecond, patchInput?.createdTs)
        assertEquals(targetDate, (response as ApiResponse.Success).data.date)
    }
}
