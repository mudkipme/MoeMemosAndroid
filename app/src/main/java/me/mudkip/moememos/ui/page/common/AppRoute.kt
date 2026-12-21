package me.mudkip.moememos.ui.page.common

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.savedstate.serialization.SavedStateConfiguration
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

@Serializable
sealed interface AppRoute : NavKey {
    @Serializable
    data object Memos : AppRoute

    @Serializable
    data object Settings : AppRoute

    @Serializable
    data object AddAccount : AppRoute

    @Serializable
    data object Login : AppRoute

    @Serializable
    data object Input : AppRoute

    @Serializable
    data object Share : AppRoute

    @Serializable
    data class Edit(val memoId: String) : AppRoute

    @Serializable
    data object Resource : AppRoute

    @Serializable
    data class Account(val accountKey: String) : AppRoute

    @Serializable
    data object Search : AppRoute

    @Serializable
    data class Tag(val tag: String) : AppRoute

    @Serializable
    data class Comments(val memoId: String) : AppRoute

    @Serializable
    data class MemoDetail(val memoId: String) : AppRoute

    @Serializable
    data object Archived : AppRoute

    @Serializable
    data object Explore : AppRoute
}

private val AppRouteSavedStateConfiguration = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(AppRoute.Memos::class)
            subclass(AppRoute.Settings::class)
            subclass(AppRoute.AddAccount::class)
            subclass(AppRoute.Login::class)
            subclass(AppRoute.Input::class)
            subclass(AppRoute.Share::class)
            subclass(AppRoute.Edit::class)
            subclass(AppRoute.Resource::class)
            subclass(AppRoute.Account::class)
            subclass(AppRoute.Search::class)
            subclass(AppRoute.Tag::class)
            subclass(AppRoute.Comments::class)
            subclass(AppRoute.MemoDetail::class)
            subclass(AppRoute.Archived::class)
            subclass(AppRoute.Explore::class)
        }
    }
}

@Composable
fun rememberAppBackStack(vararg elements: AppRoute): NavBackStack<NavKey> {
    return rememberNavBackStack(AppRouteSavedStateConfiguration, *elements)
}
