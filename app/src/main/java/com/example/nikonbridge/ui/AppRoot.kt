package com.example.nikonbridge.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.nikonbridge.R
import com.example.nikonbridge.camera.ConnectionState

/** Root scaffold with bottom navigation across the four primary screens. */
@Composable
fun AppRoot(vm: BridgeViewModel) {
    val nav = rememberNavController()
    val state by vm.state.collectAsState()

    val items = listOf(
        Screen.Connect, Screen.Browse, Screen.Remote, Screen.Settings
    )

    Scaffold(
        bottomBar = {
            NavigationBar {
                val current = nav.currentBackStackEntryAsState().value?.destination
                items.forEach { screen ->
                    NavigationBarItem(
                        icon = { Icon(screen.icon, contentDescription = null) },
                        label = { Text(stringResource(screen.label)) },
                        selected = current?.hierarchy?.any { it.route == screen.route } == true,
                        onClick = {
                            nav.navigate(screen.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(nav, startDestination = Screen.Connect.route, Modifier.padding(padding)) {
            composable(Screen.Connect.route) { ConnectScreen(vm) { nav.navigate(Screen.Browse.route) } }
            composable(Screen.Browse.route) { BrowseScreen(vm) }
            composable(Screen.Remote.route) { RemoteScreen(vm) }
            composable(Screen.Settings.route) { SettingsScreen(vm) }
        }
    }
}

private sealed class Screen(val route: String, val label: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    object Connect : Screen("connect", R.string.nav_connect, Icons.Default.Wifi)
    object Browse : Screen("browse", R.string.nav_browse, Icons.Default.PhotoLibrary)
    object Remote : Screen("remote", R.string.nav_remote, Icons.Default.Camera)
    object Settings : Screen("settings", R.string.nav_settings, Icons.Default.Settings)
}
