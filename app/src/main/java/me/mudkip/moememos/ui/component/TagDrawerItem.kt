package me.mudkip.moememos.ui.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.DrawerState
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.launch
import me.mudkip.moememos.ext.navigateSingleTop
import me.mudkip.moememos.ui.page.common.AppRoute

@Composable
fun TagDrawerItem(
    tag: String,
    selected: Boolean,
    memosBackStack: NavBackStack<NavKey>,
    drawerState: DrawerState? = null
) {
    val scope = rememberCoroutineScope()

    NavigationDrawerItem(
        label = { Text(tag) },
        icon = { Icon(Icons.Outlined.Tag, contentDescription = null) },
        selected = selected,
        onClick = {
            scope.launch {
                memosBackStack.navigateSingleTop(AppRoute.Tag(tag))
                drawerState?.close()
            }
        },
        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
    )
}
