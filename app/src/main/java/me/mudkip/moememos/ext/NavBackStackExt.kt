package me.mudkip.moememos.ext

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import me.mudkip.moememos.ui.page.common.AppRoute

fun NavBackStack<NavKey>.popBackStack(): Boolean {
    if (size <= 1) return false
    removeLastOrNull()
    return true
}

fun NavBackStack<NavKey>.popBackStackIfLifecycleIsResumed(lifecycleOwner: LifecycleOwner? = null) {
    if (lifecycleOwner?.lifecycle?.currentState == Lifecycle.State.RESUMED) {
        popBackStack()
    }
}

fun NavBackStack<NavKey>.navigateSingleTop(route: AppRoute) {
    if (lastOrNull() == route) return
    add(route)
}

fun NavBackStack<NavKey>.replaceAll(route: AppRoute) {
    if (size == 1 && firstOrNull() == route) return
    clear()
    add(route)
}

/**
 * Opens the editor for [memoId] unless it is already the current screen. A second editor for the
 * same memo (a quick double tap with the single-tap gesture, or a widget tap while the editor is
 * open) keeps its own copy of the text: after Send you land on the first one, still showing the old
 * text, and leaving or editing it writes that old text back over what you just sent.
 */
fun NavBackStack<NavKey>.navigateToMemoEditor(memoId: String) {
    navigateSingleTop(AppRoute.Edit(memoId))
}

fun NavBackStack<NavKey>.navigateToComments(remoteId: String) {
    add(AppRoute.Comments(remoteId))
}
