package net.ultraremote.app

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import net.ultraremote.app.ui.connect.ConnectScreen
import net.ultraremote.app.ui.remote.RemoteScreen
import net.ultraremote.app.ui.settings.SettingsScreen
import net.ultraremote.app.ui.theme.UltraRemoteTheme

object Routes {
    const val CONNECT = "connect"
    const val SETTINGS = "settings"
    const val REMOTE = "remote/{partnerId}"
    fun remote(partnerId: String) = "remote/$partnerId"
}

@Composable
fun UltraRemoteApp() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = Routes.CONNECT) {
        composable(Routes.CONNECT) {
            ConnectScreen(
                onConnect = { partnerId -> nav.navigate(Routes.remote(partnerId)) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { nav.popBackStack() })
        }
        composable(
            route = Routes.REMOTE,
            arguments = listOf(navArgument("partnerId") { type = NavType.StringType }),
        ) { entry ->
            val partnerId = entry.arguments?.getString("partnerId").orEmpty()
            // Always dark: the bars around a PC's picture shouldn't compete with it.
            UltraRemoteTheme(darkTheme = true) {
                RemoteScreen(
                    partnerId = partnerId,
                    onDisconnect = { nav.popBackStack(Routes.CONNECT, inclusive = false) },
                )
            }
        }
    }
}
