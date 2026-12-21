package me.mudkip.moememos

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dagger.hilt.android.AndroidEntryPoint
import me.mudkip.moememos.ui.KeyboardShortcuts
import me.mudkip.moememos.ui.LocalKeyboardShortcuts
import me.mudkip.moememos.ui.page.common.Navigation
import me.mudkip.moememos.ui.security.AppLockGate
import me.mudkip.moememos.util.AppLanguage
import me.mudkip.moememos.viewmodel.LocalMemos
import me.mudkip.moememos.viewmodel.LocalUserState
import me.mudkip.moememos.viewmodel.MemosViewModel
import me.mudkip.moememos.viewmodel.UserStateViewModel

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val userStateViewModel: UserStateViewModel by viewModels()
    private val memosViewModel: MemosViewModel by viewModels()

    var pendingIntent: Intent? by mutableStateOf(null)

    companion object {
        const val ACTION_NEW_MEMO = "me.mudkip.moememos.action.NEW_MEMO"
        const val ACTION_EDIT_MEMO = "me.mudkip.moememos.action.EDIT_MEMO"
        const val ACTION_VIEW_MEMO = "me.mudkip.moememos.action.VIEW_MEMO"
        const val EXTRA_MEMO_ID = "memoId"
    }

    private val shortcuts = KeyboardShortcuts()

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        shortcuts.dispatch(event) || super.dispatchKeyEvent(event)

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        shortcuts.provide(this, data)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        if (savedInstanceState == null) {
            pendingIntent = intent
        }
        setContent {
            CompositionLocalProvider(
                LocalKeyboardShortcuts provides shortcuts,
                LocalUserState provides userStateViewModel,
                LocalMemos provides memosViewModel
            ) {
                AppLockGate {
                    Navigation()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingIntent = intent
    }
}
