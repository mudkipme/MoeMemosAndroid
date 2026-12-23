package me.mudkip.moememos.data.model

import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
data class MemosAccount(
    val host: String = "",
    val accessToken: String = "",
    val name: String = "",
    val avatarUrl: String = "",
    val startDateEpochSecond: Long = 0L,
    val defaultVisibility: String = MemoVisibility.PRIVATE.name,
    val accountLabel: String = "",
    val remoteIdentifier: String = "",
)

/**
 * Home header title: "Memos (Away)" when more than one account exists (the local
 * account counts) and the current account has a non-blank label, or
 * "Memos (Local)" for the local account; otherwise just [baseTitle].
 */
fun homeHeaderTitle(baseTitle: String, accountCount: Int, current: Account?, localLabel: String): String {
    val label = when (current) {
        is Account.Local -> localLabel
        else -> current?.getAccountInfo()?.accountLabel?.trim().orEmpty()
    }
    return if (accountCount > 1 && label.isNotEmpty()) "$baseTitle ($label)" else baseTitle
}

fun MemosAccount.displayTitle(): String {
    val label = accountLabel.trim()
    if (label.isNotEmpty()) return label
    val n = name.trim()
    if (n.isNotEmpty()) return n
    val h = host.trim()
    if (h.isEmpty()) return ""
    return try {
        URI(h).host ?: h
    } catch (_: Exception) {
        h
    }
}
