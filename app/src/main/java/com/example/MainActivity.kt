package com.example

import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cookie
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.metrics.performance.JankStats
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.components.Canvas3DBackground
import com.example.ui.components.LocalReduce3DEffects
import com.example.ui.screens.CookiesScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.screens.TrashScreen
import com.example.ui.theme.MiqassTheme
import com.example.ui.theme.MiqassThemeExtras
import com.example.ui.viewmodel.MainViewModel
import kotlinx.serialization.Serializable

@Serializable data object RouteClipper
@Serializable data object RouteLibrary
@Serializable data object RouteTrash
@Serializable data object RouteAccounts
@Serializable data object RouteSettings

private data class NavDestination(
  val route: Any,
  val routeQualifiedName: String,
  val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
)

class MainActivity : AppCompatActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    installSplashScreen()
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    setContent {
      val viewModel: MainViewModel = viewModel()
      val prefs by viewModel.preferences.collectAsStateWithLifecycle()
      var showSplash by rememberSaveable { mutableStateOf(savedInstanceState == null) }

      val latestReduce3D by rememberUpdatedState(prefs.reduce3DEffects)

      // Track slow frames via JankStats; auto-enable Reduce 3D effects once if persistent jank occurs
      DisposableEffect(window) {
        val jankTimestamps = ArrayDeque<Long>(16)
        var autoTriggered = false
        val listener =
          JankStats.OnFrameListener { frameData ->
            if (frameData.isJank) {
              val ms = frameData.frameDurationUiNanos / 1_000_000.0
              val now = System.currentTimeMillis()
              Log.w(
                "CosmicJank",
                "slow_frame duration_ms=${"%.1f".format(ms)} states=${frameData.states}",
              )
              if (!autoTriggered && !latestReduce3D) {
                while (jankTimestamps.isNotEmpty() && now - jankTimestamps.first() > 4000L) {
                  jankTimestamps.removeFirst()
                }
                jankTimestamps.addLast(now)
                if (jankTimestamps.size >= 12) {
                  autoTriggered = true
                  Log.w("CosmicJank", "auto_enable_reduce_3d reason=12_janky_frames_in_4s")
                  viewModel.enableAutoReduce3DEffects()
                }
              }
            }
          }
        val jankStats = runCatching { JankStats.createAndTrack(window, listener) }.getOrNull()
        onDispose {
          jankStats?.isTrackingEnabled = false
        }
      }

      MiqassTheme(darkTheme = prefs.isDarkMode) {
        CompositionLocalProvider(LocalReduce3DEffects provides prefs.reduce3DEffects) {
          val view = LocalView.current
          val bgArgb = MaterialTheme.colorScheme.background.toArgb()
          SideEffect {
            window.decorView.setBackgroundColor(bgArgb)
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !prefs.isDarkMode
            controller.isAppearanceLightNavigationBars = !prefs.isDarkMode
          }

          Crossfade(
            targetState = showSplash,
            animationSpec = tween(120, easing = FastOutSlowInEasing),
            label = "splash_to_main",
          ) { isSplash ->
            if (isSplash) {
              SplashScreen(onFinished = { showSplash = false })
            } else {
              MiqassMainShell(viewModel = viewModel)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun MiqassMainShell(viewModel: MainViewModel) {
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = backStackEntry?.destination?.route
  val ext = MiqassThemeExtras.colors

  val destinations = remember {
    listOf(
      NavDestination(
        route = RouteClipper,
        routeQualifiedName = RouteClipper::class.qualifiedName ?: "",
        labelRes = R.string.nav_home,
        selectedIcon = Icons.Filled.RocketLaunch,
        unselectedIcon = Icons.Outlined.RocketLaunch,
      ),
      NavDestination(
        route = RouteLibrary,
        routeQualifiedName = RouteLibrary::class.qualifiedName ?: "",
        labelRes = R.string.nav_history,
        selectedIcon = Icons.Filled.History,
        unselectedIcon = Icons.Outlined.History,
      ),
      NavDestination(
        route = RouteTrash,
        routeQualifiedName = RouteTrash::class.qualifiedName ?: "",
        labelRes = R.string.nav_trash,
        selectedIcon = Icons.Filled.DeleteOutline,
        unselectedIcon = Icons.Outlined.DeleteOutline,
      ),
      NavDestination(
        route = RouteAccounts,
        routeQualifiedName = RouteAccounts::class.qualifiedName ?: "",
        labelRes = R.string.nav_cookies,
        selectedIcon = Icons.Filled.Cookie,
        unselectedIcon = Icons.Outlined.Cookie,
      ),
      NavDestination(
        route = RouteSettings,
        routeQualifiedName = RouteSettings::class.qualifiedName ?: "",
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
      ),
    )
  }

  fun navigateTo(route: Any) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  val screenWidthDp = LocalConfiguration.current.screenWidthDp
  val useRail = screenWidthDp >= 700

  Canvas3DBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      bottomBar = {
        if (!useRail) {
          NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
          ) {
            destinations.forEach { dest ->
              val selected = currentRoute == dest.routeQualifiedName
              NavigationBarItem(
                selected = selected,
                onClick = { navigateTo(dest.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = stringResource(dest.labelRes),
                  )
                },
                label = {
                  Text(
                    text = stringResource(dest.labelRes),
                    style = MaterialTheme.typography.labelMedium,
                  )
                },
                colors =
                  NavigationBarItemDefaults.colors(
                    selectedIconColor = ext.chartreuseInk,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = ext.chartreuse,
                  ),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (useRail) {
          NavigationRail(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
          ) {
            destinations.forEach { dest ->
              val selected = currentRoute == dest.routeQualifiedName
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTo(dest.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = stringResource(dest.labelRes),
                  )
                },
                label = { Text(stringResource(dest.labelRes)) },
                colors =
                  NavigationRailItemDefaults.colors(
                    selectedIconColor = ext.chartreuseInk,
                    indicatorColor = ext.chartreuse,
                  ),
              )
            }
          }
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
          NavHost(
            navController = navController,
            startDestination = RouteClipper,
            enterTransition = {
              fadeIn(tween(110, easing = FastOutSlowInEasing)) +
                slideInHorizontally(tween(110, easing = FastOutSlowInEasing)) { it / 28 }
            },
            exitTransition = {
              fadeOut(tween(80, easing = FastOutSlowInEasing))
            },
            popEnterTransition = {
              fadeIn(tween(110, easing = FastOutSlowInEasing)) +
                slideInHorizontally(tween(110, easing = FastOutSlowInEasing)) { -it / 28 }
            },
            popExitTransition = {
              fadeOut(tween(80, easing = FastOutSlowInEasing))
            },
          ) {
            composable<RouteClipper> {
              HomeScreen(
                viewModel = viewModel,
                onNavigateToCookies = { navigateTo(RouteAccounts) },
              )
            }
            composable<RouteLibrary> {
              HistoryScreen(viewModel = viewModel)
            }
            composable<RouteTrash> {
              TrashScreen(
                viewModel = viewModel,
                onNavigateToHome = { navigateTo(RouteClipper) },
              )
            }
            composable<RouteAccounts> {
              CookiesScreen(viewModel = viewModel)
            }
            composable<RouteSettings> {
              SettingsScreen(viewModel = viewModel)
            }
          }
        }
      }
    }
  }
}
