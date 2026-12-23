package me.mudkip.moememos

import me.mudkip.moememos.data.model.Account
import me.mudkip.moememos.data.model.MemosAccount
import me.mudkip.moememos.data.model.homeHeaderTitle
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeHeaderTitleTest {
    private fun v1(label: String) = Account.MemosV1(MemosAccount(host = "https://x", accountLabel = label))

    @Test
    fun showsLabelWhenSeveralAccounts() {
        assertEquals("Memos (Away)", homeHeaderTitle("Memos", 2, v1("Away"), "Local"))
    }

    @Test
    fun trimsLabel() {
        assertEquals("Memos (Away)", homeHeaderTitle("Memos", 2, v1("  Away "), "Local"))
    }

    @Test
    fun plainWhenOnlyOneAccount() {
        assertEquals("Memos", homeHeaderTitle("Memos", 1, v1("Away"), "Local"))
    }

    @Test
    fun plainWhenLabelBlank() {
        assertEquals("Memos", homeHeaderTitle("Memos", 3, v1("   "), "Local"))
    }

    @Test
    fun showsLocalForLocalAccountWhenSeveralAccounts() {
        assertEquals("Memos (Local)", homeHeaderTitle("Memos", 2, Account.Local(), "Local"))
    }

    @Test
    fun plainForLocalWhenItIsTheOnlyAccount() {
        assertEquals("Memos", homeHeaderTitle("Memos", 1, Account.Local(), "Local"))
    }

    @Test
    fun plainWhenNoCurrentAccount() {
        assertEquals("Memos", homeHeaderTitle("Memos", 2, null, "Local"))
    }
}
