package net.ultraremote.app

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import net.ultraremote.app.ui.connect.ConnectScreen
import net.ultraremote.app.ui.remote.RemoteScreen
import net.ultraremote.app.ui.settings.SettingsScreen
import net.ultraremote.app.ui.theme.Motion
import net.ultraremote.app.ui.theme.UltraRemoteTheme

object Routes {
    const val CONNECT = "connect"
    const val SETTINGS = "settings"
    const val REMOTE = "remote/{partnerId}"
    fun remote(partnerId: String) = "remote/$partnerId"
}

/** @param tapped the PC whose home screen icon was tapped; the screen that handles it calls [onTappedDone]. */
@Composable
fun UltraRemoteApp(tapped: String? = null, onTappedDone: () -> Unit = {}) {
    val nav = rememberNavController()
    LaunchedEffect(tapped) {
        if (tapped != null && nav.currentDestination?.route == Routes.SETTINGS) nav.popBackStack(Routes.CONNECT, inclusive = false)
    }
    NavHost(
        navController = nav, startDestination = Routes.CONNECT,
        // Left alone, every screen would take 0.7 seconds to appear.
        enterTransition = { fadeIn(tween(Motion.IN, easing = Motion.Out)) }, exitTransition = { fadeOut(tween(Motion.OUT, easing = Motion.Out)) },
    ) {
        composable(Routes.CONNECT) {
            ConnectScreen(
                onConnect = { partnerId -> nav.navigate(Routes.remote(partnerId)) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                tapped = tapped, onTappedDone = onTappedDone,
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
                    tapped = tapped, onTappedDone = onTappedDone,
                )
            }
        }
    }
}
