package com.abhivanya.bossguide.ui

import android.app.Activity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.abhivanya.bossguide.MainActivity
import com.abhivanya.bossguide.ui.screens.AddJobScreen
import com.abhivanya.bossguide.ui.screens.GuideScreen
import com.abhivanya.bossguide.ui.screens.HomeScreen
import com.abhivanya.bossguide.ui.screens.JobDetailScreen
import com.abhivanya.bossguide.ui.screens.JobsScreen
import com.abhivanya.bossguide.ui.screens.PrepScreen
import com.abhivanya.bossguide.ui.screens.PreviewDialog
import com.abhivanya.bossguide.ui.screens.RunSheet
import com.abhivanya.bossguide.ui.screens.SettingsPage
import com.abhivanya.bossguide.ui.screens.SettingsScreen

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Filled.Home),
    Tab("jobs", "Jobs", Icons.AutoMirrored.Filled.List),
    Tab("followups", "Follow-ups", Icons.Filled.Refresh),
    Tab("prep", "Prep", Icons.Filled.Star),
    Tab("settings", "Settings", Icons.Filled.Settings),
)

/** Navigation helpers the screens share. */
class Nav(val controller: NavHostController) {
    fun back() { controller.popBackStack() }
    fun job(id: String) = controller.navigate("job/$id")
    fun add() = controller.navigate("add")
    fun edit(id: String) = controller.navigate("edit/$id")
    fun guide(id: String) = controller.navigate("guide/$id")
    fun settings(page: String) = controller.navigate("settings/$page")
    fun tab(route: String) = controller.navigate(route) {
        popUpTo(controller.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun BossGuideRoot(vm: AppViewModel) {
    val controller = rememberNavController()
    val nav = remember(controller) { Nav(controller) }
    val snackbar = remember { SnackbarHostState() }
    val authorizationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) vm.completeGoogleSignIn(result.data)
        else vm.cancelGoogleSignIn()
    }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val preview by vm.preview.collectAsStateWithLifecycle()
    val activeRun by vm.activeRun.collectAsStateWithLifecycle()
    val openTarget by vm.openTarget.collectAsStateWithLifecycle()
    val shared by vm.shared.collectAsStateWithLifecycle()
    val entry by controller.currentBackStackEntryAsState()
    val route = entry?.destination?.route

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long) }
    }
    LaunchedEffect(vm) {
        vm.googleAuthorizationRequests.collect { pendingIntent ->
            authorizationLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
        }
    }
    LaunchedEffect(openTarget) {
        when (openTarget) {
            MainActivity.OPEN_RUNS -> nav.settings("runs")
            MainActivity.OPEN_ACCOUNT -> nav.settings("account")
            MainActivity.OPEN_UPDATE -> nav.settings("about")
            null -> return@LaunchedEffect
        }
        vm.consumeOpenTarget()
    }
    // A job post shared from another app opens the Add form, already filled in.
    LaunchedEffect(shared) { if (shared != null && route != "add") nav.add() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (tabs.any { it.route == route }) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.route,
                            onClick = { nav.tab(tab.route) },
                            icon = { Icon(tab.icon, null) },
                            label = { Text(tab.label, maxLines = 1) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            NavHost(controller, startDestination = "home") {
                composable("home") { HomeScreen(vm, nav) }
                composable("jobs") { JobsScreen(vm, nav, followUps = false) }
                composable("followups") { JobsScreen(vm, nav, followUps = true) }
                composable("prep") { PrepScreen(vm, nav) }
                composable("settings") { SettingsScreen(vm, nav) }
                composable("settings/{page}") { SettingsPage(vm, nav, it.arguments?.getString("page").orEmpty()) }
                composable("job/{id}") { JobDetailScreen(vm, nav, it.arguments?.getString("id").orEmpty()) }
                composable("add") { AddJobScreen(vm, nav, editId = null) }
                composable("edit/{id}") { AddJobScreen(vm, nav, editId = it.arguments?.getString("id")) }
                composable("guide/{id}") { GuideScreen(vm, nav, it.arguments?.getString("id").orEmpty()) }
            }
            if (busy != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
    }

    preview?.let { PreviewDialog(vm, it) }
    activeRun?.let { RunSheet(vm, it) }
}
