package com.termsguardian

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.termsguardian.detect.DetectionNotifier
import com.termsguardian.ui.MainViewModel
import com.termsguardian.ui.screens.CompareScreen
import com.termsguardian.ui.screens.HistoryScreen
import com.termsguardian.ui.screens.HomeScreen
import com.termsguardian.ui.screens.ProgressScreen
import com.termsguardian.ui.screens.ResultScreen
import com.termsguardian.ui.screens.SearchScreen
import com.termsguardian.ui.screens.SettingsScreen
import com.termsguardian.ui.screens.SourceScreen
import com.termsguardian.ui.theme.TermsGuardianTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TermsGuardianTheme { AppNav(vm) } }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** 감지 알림의 [분석하기], 다른 앱의 '공유하기'로 열렸을 때 */
    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            DetectionNotifier.ACTION_ANALYZE_DETECTED -> {
                DetectionNotifier.cancelDetected(this)
                vm.analyzeDetected(intent.getStringExtra(DetectionNotifier.EXTRA_KEY))
            }
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
                vm.analyzeShared(text, intent.getStringExtra(Intent.EXTRA_SUBJECT))
            }
        }
        intent?.action = null // 화면 회전 등으로 다시 처리되지 않게
    }
}

@androidx.compose.runtime.Composable
private fun AppNav(vm: MainViewModel) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.nav.collect { route -> nav.navigate(route) { launchSingleTop = true } }
    }
    LaunchedEffect(Unit) { vm.toast.collect { snackbar.showSnackbar(it) } }

    Box(Modifier.fillMaxSize()) {
        NavHost(nav, startDestination = "home") {
            composable("home") {
                HomeScreen(
                    vm,
                    onOpenRecord = { nav.navigate("result/$it") },
                    onHistory = { nav.navigate("history") },
                    onSettings = { nav.navigate("settings") },
                )
            }
            composable(MainViewModel.ROUTE_PROGRESS) {
                ProgressScreen(
                    vm,
                    onDone = { id -> nav.navigate("result/$id") { popUpTo("home") } },
                    onBack = { nav.popBackStack("home", inclusive = false) },
                )
            }
            composable("result/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                val id = e.arguments!!.getLong("id")
                ResultScreen(
                    vm, id,
                    onBack = { nav.popBackStack() },
                    onSource = { fid ->
                        val f = vm.record.value?.result?.findings?.firstOrNull { it.id == fid }
                        val loc = f?.location
                        nav.navigate("source/$id?start=${loc?.start ?: -1}&end=${loc?.end ?: -1}&finding=$fid")
                    },
                    onSearch = { nav.navigate("search/$id") },
                    onCompare = { nav.navigate("compare/$id") },
                )
            }
            composable(
                "source/{id}?start={start}&end={end}&finding={finding}",
                arguments = listOf(
                    navArgument("id") { type = NavType.LongType },
                    navArgument("start") { type = NavType.IntType; defaultValue = -1 },
                    navArgument("end") { type = NavType.IntType; defaultValue = -1 },
                    navArgument("finding") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { e ->
                val a = e.arguments!!
                SourceScreen(
                    vm, a.getLong("id"), a.getInt("start"), a.getInt("end"), a.getString("finding"),
                    onBack = { nav.popBackStack() },
                )
            }
            composable("search/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                val id = e.arguments!!.getLong("id")
                SearchScreen(vm, id, onBack = { nav.popBackStack() }, onOpen = { s, en ->
                    nav.navigate("source/$id?start=$s&end=$en")
                })
            }
            composable("history") {
                HistoryScreen(vm, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("result/$it") })
            }
            composable("compare/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                CompareScreen(vm, e.arguments!!.getLong("id"), onBack = { nav.popBackStack() })
            }
            composable("settings") { SettingsScreen(vm, onBack = { nav.popBackStack() }) }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}
