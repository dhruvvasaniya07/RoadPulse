package com.roadpulse.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Lesson(val icon: Int, val title: String, val body: String)

@Composable
internal fun QuickTour(close: () -> Unit) {
    val steps = listOf(
        Lesson(R.drawable.ic_photo_camera, "Set up while parked",
            "In Record, allow camera and precise location. Mount your phone securely with the road in view. Choose your vehicle for bump calibration and wait for a good GPS fix."),
        Lesson(R.drawable.ic_videocam, "You control the camera",
            "Dashcam mode is always on. Tap Start recording to begin. Recording continues with the screen off. Park before tapping Stop recording. The other tabs are locked during capture."),
        Lesson(R.drawable.ic_cloud_upload, "Choose what to share",
            "Clips stay local up to the storage limit unless you enable deletion after upload. With automatic upload on, bump clips are queued. Use Upload to send other clips or import video. Local footage is unmasked."),
        Lesson(R.drawable.ic_route, "Check the results",
            "Open Trips to see detections after analysis. Privacy masking runs separately. Reopen the trip later for verified playback. Masks may miss people or vehicles."),
        Lesson(R.drawable.ic_map, "Plan a route",
            "Before driving, open Community map and tap Navigate. Choose a navigation category, pin a destination and compare routes. This choice does not change bump calibration. Tap Voice to choose a warning language. Keep the map open. Reports may be missing or outdated.")
    )
    var index by rememberSaveable { mutableIntStateOf(0) }
    val step = steps[index]
    BackHandler { if (index > 0) index-- else close() }
    Column(Modifier.fillMaxSize().background(rp.background).safeDrawingPadding().padding(22.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Txt("ROADPULSE   /   ${index + 1} OF ${steps.size}", RpT.labelMd, rp.onSurfaceVariant)
            TextAction("Close", close)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            steps.indices.forEach { n ->
                Box(Modifier.weight(1f).height(5.dp).background(if (n <= index) rp.primary else rp.outlineVariant, RpShape.full))
            }
        }
        key(index) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                Spacer(Modifier.height(20.dp))
                Card1(container = rp.secondaryContainer, border = null) {
                    Ic(step.icon, rp.onSecondaryContainer, 44.dp)
                }
                Spacer(Modifier.height(20.dp))
                Txt(step.title, RpT.headlineLg)
                Spacer(Modifier.height(12.dp))
                Txt(step.body, RpT.bodyLg, rp.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (index > 0) OutlinePill("Back", { index-- }, Modifier.weight(1f))
            PillButton(if (index == steps.lastIndex) "Finish" else "Next", {
                if (index == steps.lastIndex) close() else index++
            }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun CheckItem(icon: Int, name: String, detail: String, warn: Boolean = false, action: String? = null, open: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Ic(if (warn) R.drawable.ic_error else icon, if (warn) rp.warning else rp.secondary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Txt(name, RpT.titleMd)
            Txt(detail, RpT.bodyMd, rp.onSurfaceVariant)
            if (action != null) TextAction(action, open)
        }
    }
}

internal fun uploadSummary(auto: Boolean, wifi: Boolean, connected: Boolean, metered: Boolean): String {
    val rule = if (!auto) "Manual uploads" else "Bump clips upload automatically"
    val link = when {
        !connected -> "Offline"
        wifi && metered -> "Waiting for an unmetered connection"
        wifi -> "Unmetered connection"
        else -> "Mobile data allowed"
    }
    return "$rule · $link"
}

@Composable
internal fun LaunchChecks(continueToApp: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("startup26", Context.MODE_PRIVATE) }
    var tour by rememberSaveable { mutableStateOf(!prefs.getBoolean("seen", false)) }
    if (tour) {
        QuickTour { prefs.edit().putBoolean("seen", true).apply(); tour = false }
        return
    }
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(ctx) {
        val life = (ctx as LifecycleOwner).lifecycle
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) tick++ }
        life.addObserver(observer)
        onDispose { life.removeObserver(observer) }
    }
    val info by produceState<Pair<Long, String>?>(null, tick, Bus.tick) {
        value = withContext(Dispatchers.IO) {
            val states = localTrips(ctx).map { it.state().status }
            val pending = states.count { it in setOf("queued","uploading","analysing") }
            val errors = states.count { it == "error" }
            tripsDir(ctx).usableSpace / 1048576L to "$pending pending · $errors failed"
        }
    }
    val missing = buildList {
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) add("camera")
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) add("precise location")
        if (!hasNotifPerm(ctx) || !NotificationManagerCompat.from(ctx).areNotificationsEnabled()) add("notifications")
    }
    val gps = ctx.getSystemService(LocationManager::class.java)?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
    val network = ctx.getSystemService(ConnectivityManager::class.java)
    val free = info?.first
    val low = free != null && free < 500
    Column(Modifier.fillMaxSize().background(rp.background).safeDrawingPadding().verticalScroll(rememberScrollState())
        .padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Tag("Dashcam always on · Camera idle", rp.secondaryContainer, rp.onSecondaryContainer, R.drawable.ic_videocam)
        Txt("Before you drive", RpT.headlineLg)
        Txt("Set up while parked. Secure the phone without blocking your view. Alerts can miss hazards. Always watch the road.", RpT.bodyMd)
        Card1(Modifier.fillMaxWidth()) {
            Column {
                CheckItem(R.drawable.ic_verified_user, "Permissions",
                    if (missing.isEmpty()) "Camera, precise location and notifications allowed." else "Missing ${missing.joinToString()}. Allow access in Record or Settings.",
                    missing.isNotEmpty(), if (missing.isNotEmpty()) "App settings" else null) {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                }
                CheckItem(R.drawable.ic_satellite_alt, "GPS", if (gps) "Enabled. Check signal accuracy in Record." else "Turn on location for trip mapping.",
                    !gps, if (!gps) "Location settings" else null) { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                CheckItem(R.drawable.ic_videocam, "Phone storage",
                    (if (free == null) "Checking space…" else if (low) "Under 500 MB free. Clear space before recording." else "%.1f GB free".format(free / 1024.0)) +
                    " · ${Prefs.storageCapMb / 1024} GB limit. Oldest eligible non-bump clips are removed first.", low)
                CheckItem(R.drawable.ic_cloud_upload, "Uploads",
                    uploadSummary(Prefs.autoUpload, Prefs.wifiOnly, network?.activeNetwork != null, network?.isActiveNetworkMetered == true) +
                        "\n" + (info?.second ?: "Checking queue…") +
                        if (tripOwner(Session.token)?.let { Prefs.deleteUploaded(it) } == true) "\nDelete after analysis is on" else "\nKeep phone copies")
                CheckItem(R.drawable.ic_lock, "Privacy", "Local recordings are unmasked. Uploads send original video and available trip data to Azure. Playback uses verified masks that can miss people or vehicles.")
            }
        }
        OutlinePill("Replay tutorial", { tour = true }, Modifier.fillMaxWidth(), R.drawable.ic_info)
        PillButton("Continue", continueToApp, Modifier.fillMaxWidth())
    }
}
