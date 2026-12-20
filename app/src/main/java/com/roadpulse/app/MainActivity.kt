package com.roadpulse.app

import android.content.Intent
import android.graphics.Color as AColor
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Root() }
    }
}

@Composable
private fun SystemBars(dark: Boolean) {
    val act = LocalContext.current as ComponentActivity
    SideEffect {
        val style = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT) else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT)
        act.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
}

@Composable
fun Root() {
    var mode by remember { mutableIntStateOf(Prefs.theme) }
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    RoadPulseTheme(dark) {
        if (!Session.loggedIn) { SystemBars(dark); LoginScreen() }
        else if (!Session.consentOk) { SystemBars(dark); ConsentScreen() }          // nothing is recorded or uploaded before this
        else key(Session.token) {
            var driver by rememberSaveable(Session.isAdmin) { mutableStateOf(false) }
            if (Session.isAdmin && !driver && !RecState.recording) {
                SystemBars(dark)
                AdminPanel { driver = true }
            } else Shell(dark, mode, { driver = false }) { mode = it; Prefs.theme = it }
        }
    }
}

@Composable
private fun Shell(appDark: Boolean, themeMode: Int, onAdmin: () -> Unit, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var detailId by remember { mutableStateOf<Int?>(null) }
    var map by remember { mutableStateOf<MapRequest?>(null) }
    var serverOk by remember { mutableStateOf<Boolean?>(null) }
    var stats by remember { mutableStateOf<Api.Stats?>(null) }

    LaunchedEffect(Unit) {            // the privacy notice may have changed on the server since the last visit
        try { withContext(Dispatchers.IO) { Api.refreshMe() } } catch (e: ApiException) { if (e.code == 401) Session.signOut() } catch (e: Exception) { }
    }
    LaunchedEffect(Unit) { while (true) { serverOk = withContext(Dispatchers.IO) { Api.health() }; delay(20_000) } }
    LaunchedEffect(tab) {
        stats = try { withContext(Dispatchers.IO) { Api.stats() } } catch (e: ApiException) { if (e.code == 401) Session.signOut(); stats } catch (e: Exception) { stats }
    }
    val bell = {
        ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
    }

    BackHandler(enabled = map != null || detailId != null || (tab != 0 && !RecState.recording)) {
        when { map != null -> map = null; detailId != null -> detailId = null; else -> tab = 0 }
    }

    val chromeDark = appDark || (tab == 0 && map == null && detailId == null)      // the Record screen is dark by design
    RoadPulseTheme(chromeDark) {
        SystemBars(chromeDark)
        Box(Modifier.fillMaxSize().background(rp.background)) {
            val m = map
            val d = detailId
            when {
                m != null -> MapScreen(m, serverOk, { bell() }, { map = null })
                d != null -> TripDetailScreen(d, serverOk, { bell() }, { detailId = null }, { map = it })
                else -> Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        when (tab) {
                            0 -> RecordScreen(serverOk, stats, { bell() }, { map = MapRequest("Community map", null) })
                            1 -> UploadScreen(serverOk, { bell() }, { tab = 0 }, { detailId = it })
                            else -> TripsScreen(serverOk, { bell() }, { detailId = it }, { map = MapRequest("Community map", null) }, { tab = 0 }, { tab = 1 }, themeMode, onTheme)
                        }
                    }
                    if (Session.isAdmin && !RecState.recording) {
                        TextAction("Admin panel", onAdmin, Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally),
                            icon = R.drawable.ic_verified_user)
                    }
                    BottomBar(tab, RecState.recording) { tab = it }
                }
            }
        }
    }
}
