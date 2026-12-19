package me.mudkip.moememos.ui

import android.content.Context
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.LifecycleResumeEffect
import me.mudkip.moememos.R

internal class Shortcut(
    val key: Int,
    @StringRes val label: Int,
    val modifiers: Int = KeyEvent.META_CTRL_ON,
    val action: () -> Unit,
)

internal class KeyboardShortcuts {
    var bindings: State<Array<out Shortcut>>? = null
    private val active get() = bindings?.value.orEmpty()

    fun dispatch(event: KeyEvent): Boolean {
        val key = if (event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) KeyEvent.KEYCODE_ENTER else event.keyCode
        val shortcut = active.firstOrNull { it.key == key && event.hasModifiers(it.modifiers) }
            ?: return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            shortcut.action()
        }
        return true
    }

    fun provide(context: Context, groups: MutableList<KeyboardShortcutGroup>) {
        val items = active.map {
            KeyboardShortcutInfo(context.getString(it.label), it.key, it.modifiers)
        }
        if (items.isNotEmpty()) {
            groups.add(KeyboardShortcutGroup(context.getString(R.string.app_name), items))
        }
    }
}

internal val LocalKeyboardShortcuts = staticCompositionLocalOf<KeyboardShortcuts?> { null }

@Composable
internal fun ScreenShortcuts(vararg shortcuts: Shortcut) {
    val handler = LocalKeyboardShortcuts.current ?: return
    val current = rememberUpdatedState(shortcuts)
    LifecycleResumeEffect(handler) {
        handler.bindings = current
        onPauseOrDispose { handler.bindings = null }
    }
}
