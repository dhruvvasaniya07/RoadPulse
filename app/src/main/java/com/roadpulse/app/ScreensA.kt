package com.roadpulse.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =====================================================================================================  LOGIN
@Composable
fun LoginScreen() {
    val scope = rememberCoroutineScope()
    var user by remember { mutableStateOf(Prefs.username) }
    var pass by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var conn by remember { mutableStateOf<Boolean?>(null) }          // null = checking
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(openCreateAccount(Prefs.hasSignedIn, user)) }
    var confirm by remember { mutableStateOf("") }
    var showConfirm by remember { mutableStateOf(false) }
    val checks = validateNewAccount(user, pass, confirm)

    fun switchPage() {
        if (busy) return
        creating = !creating
        pass = ""; confirm = ""; msg = null
        showPass = false; showConfirm = false
    }
    BackHandler(enabled = creating) { switchPage() }

    LaunchedEffect(Unit) {
        while (true) {
            conn = withContext(Dispatchers.IO) { Api.health() }
            delay(20_000)
        }
    }

    fun run(create: Boolean) {
        if (user.isBlank() || pass.isEmpty()) { msg = "Enter your username and password."; return }
        val username = user
        val password = pass
        busy = true; msg = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (create) Api.register(username, password)
                    Api.login(username, password)
                }
            } catch (e: Exception) { msg = friendlyError(e) } finally { busy = false }
        }
    }

    Column(
        Modifier.fillMaxSize().background(rp.background).statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(56.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Txt("RoadPulse", RpT.titleMd)
                Txt("Every vehicle, a sensor for the road.", RpT.bodySm, rp.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(40.dp))
        Txt(if (creating) "Create your account" else if (Prefs.username.isNotBlank()) "Welcome back, ${Prefs.username}" else "Welcome back", RpT.displaySmMobile)
        Spacer(Modifier.height(8.dp))
        Txt(if (creating) "It takes just a few seconds." else "Sign in to continue.", RpT.bodyMd, rp.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))

        if (msg != null) { Banner(msg!!, rp.errorContainer, rp.onErrorContainer, R.drawable.ic_error, if (creating) "Could not create account" else "Could not sign in"); Spacer(Modifier.height(16.dp)) }

        Field("Username", user, { user = it }, leading = R.drawable.ic_person, error = msg != null)
        if (creating) Txt("3–30 characters (letters, numbers, . _ -)", RpT.bodySm,
            if (user.isNotEmpty() && !checks.usernameOk) rp.error else rp.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Field("Password", pass, { pass = it }, leading = R.drawable.ic_lock, password = !showPass, error = msg != null, trailing = {
            Box(Modifier.size(48.dp).clip(RpShape.full).semantics {
                contentDescription = if (showPass) "Hide password" else "Show password"
            }.clickableNoRipple { showPass = !showPass }, contentAlignment = Alignment.Center) {
                Ic(if (showPass) R.drawable.ic_visibility_off else R.drawable.ic_visibility, rp.onSurfaceVariant, 20.dp)
            }
        })
        if (creating) {
            Txt("At least 8 characters", RpT.bodySm, if (pass.isNotEmpty() && !checks.passwordOk) rp.error else rp.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Field("Confirm password", confirm, { confirm = it }, leading = R.drawable.ic_lock, password = !showConfirm, trailing = {
                Box(Modifier.size(48.dp).clip(RpShape.full).semantics {
                    contentDescription = if (showConfirm) "Hide confirmation" else "Show confirmation"
                }.clickableNoRipple { showConfirm = !showConfirm }, contentAlignment = Alignment.Center) {
                    Ic(if (showConfirm) R.drawable.ic_visibility_off else R.drawable.ic_visibility, rp.onSurfaceVariant, 20.dp)
                }
            })
            Txt("Passwords must match", RpT.bodySm, if (confirm.isNotEmpty() && !checks.matches) rp.error else rp.onSurfaceVariant)
        }
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            when (conn) {
                true -> Tag("Connected", rp.successContainer, rp.onSuccessContainer, R.drawable.ic_check_circle)
                false -> Tag("Failed", rp.warningContainer, rp.onWarningContainer, R.drawable.ic_error)
                null -> Tag("Connecting", rp.surfaceHigh, rp.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(24.dp))
        PillButton(if (creating) "Create account" else "Sign in", { run(creating) }, Modifier.fillMaxWidth(),
            enabled = !busy && (!creating || checks.valid), busy = busy, height = 56.dp)
        Spacer(Modifier.height(12.dp))
        if (creating) Txt("After sign-up, you must accept the privacy notice.", RpT.bodySm, rp.onSurfaceVariant)
        TextAction(if (creating) "Already have an account? Sign in" else "New to RoadPulse? Create an account", { switchPage() })
        Spacer(Modifier.height(32.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Txt("Anveshana Telemetry", RpT.bodySm, rp.onSurfaceVariant)
            Txt(AppConfig.VERSION_LABEL, RpT.labelSm, rp.onSurfaceVariant)
        }
    }
}

fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)

// =====================================================================================================  helpers
fun hasRecordPerms(ctx: Context) = listOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION)
    .all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

fun hasNotifPerm(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** GPS accuracy in metres while the Record screen is open and nothing is recording (-1 = no fix yet). */
@Composable
fun rememberGpsAccuracy(enabled: Boolean): Float {
    val ctx = LocalContext.current
    var acc by remember { mutableFloatStateOf(-1f) }
    DisposableEffect(enabled) {
        if (!enabled) { acc = -1f; return@DisposableEffect onDispose { } }
        val client = LocationServices.getFusedLocationProviderClient(ctx)
        val cb = object : LocationCallback() {
            override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { acc = it.accuracy } }
        }
        try {
            client.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L).build(), cb, Looper.getMainLooper())
        } catch (_: SecurityException) { }
        onDispose { client.removeLocationUpdates(cb) }
    }
    return acc
}

@Composable
fun CameraPreviewView(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val owner = ctx as LifecycleOwner
    val view = remember { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(owner) {
        CameraController.attach(view)
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) CameraController.attach(null)       // screen off / app hidden: keep recording without a picture
            if (e == Lifecycle.Event.ON_START) CameraController.attach(view)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); CameraController.attach(null) }
    }
    AndroidView(factory = { view }, modifier = modifier)
}

fun gpsLabel(acc: Float) = when { acc < 0 -> "Searching…"; acc <= 10f -> "Good fix"; acc <= 25f -> "Fair fix"; else -> "Weak fix" }

// =====================================================================================================  RECORD
@Composable
fun RecordScreen(serverOk: Boolean?, stats: Api.Stats?, onBell: () -> Unit, onOpenMap: () -> Unit) {
    val ctx = LocalContext.current
    val owner = ctx as LifecycleOwner
    var granted by remember { mutableStateOf(hasRecordPerms(ctx)) }
    var notif by remember { mutableStateOf(hasNotifPerm(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasRecordPerms(ctx); notif = hasNotifPerm(ctx)
    }
    DisposableEffect(owner) {                      // coming back from the system settings page
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { granted = hasRecordPerms(ctx); notif = hasNotifPerm(ctx) } }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    // idle: the screen owns the camera (live picture). While recording the service owns it.
    DisposableEffect(granted, RecState.recording) {
        if (granted && !RecState.recording) CameraController.bind(ctx, owner)
        onDispose { if (!RecState.recording) CameraController.unbind() }
    }
    // keep the screen on only while recording
    DisposableEffect(RecState.recording) {
        val w = (ctx as? Activity)?.window
        if (RecState.recording) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    Column(Modifier.fillMaxSize().background(rp.background)) {
        TopBar(if (RecState.recording) "Trip active" else "Record", serverOk, onBell)
        when {
            RecState.recording -> ActiveTrip()
            !granted -> PermissionView(notif) {
                val p = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
                launcher.launch(p.toTypedArray())
            }
            else -> Preparation(stats, onOpenMap, notif) {
                if (Build.VERSION.SDK_INT >= 33) launcher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        }
    }
}

@Composable
private fun PermissionView(notifGranted: Boolean, onGrant: () -> Unit) {
    val ctx = LocalContext.current
    val cam = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val loc = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        Ic(R.drawable.ic_no_photography, rp.outline, 64.dp)
        Spacer(Modifier.height(16.dp))
        Txt("Camera & location required", RpT.headlineSm, align = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Txt("RoadPulse needs the camera to record the road surface and precise location to place each pothole on the map. Video is recorded on this phone; GPS is saved with it.",
            RpT.bodyMd, rp.onSurfaceVariant, align = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Card1(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                PermRow(R.drawable.ic_videocam, "Camera permission", cam)
                PermRow(R.drawable.ic_location_on, "Precise location", loc)
                if (Build.VERSION.SDK_INT >= 33) PermRow(R.drawable.ic_notifications, "Notifications (recommended)", notifGranted)
            }
        }
        Spacer(Modifier.height(24.dp))
        PillButton("Grant permissions", onGrant, Modifier.fillMaxWidth(), icon = R.drawable.ic_verified_user, height = 56.dp)
        Spacer(Modifier.height(8.dp))
        TextAction("Open app settings", {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
        })
    }
}

@Composable
private fun PermRow(icon: Int, label: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Ic(icon, rp.onSurfaceVariant); Spacer(Modifier.width(12.dp))
        Txt(label, RpT.bodyMd, modifier = Modifier.weight(1f))
        if (ok) Tag("Granted", rp.successContainer, rp.onSuccessContainer) else Tag("Not granted", rp.warningContainer, rp.onWarningContainer)
    }
}

@Composable
private fun Preparation(stats: Api.Stats?, onOpenMap: () -> Unit, notif: Boolean, askNotif: () -> Unit) {
    val ctx = LocalContext.current
    val acc = rememberGpsAccuracy(true)
    var checks by remember { mutableStateOf(listOf(false, false, false, false)) }
    var vehicle by remember { mutableStateOf(Prefs.vehicle) }
    var vname by remember { mutableStateOf(Prefs.vehicleName) }
    var seg by remember { mutableIntStateOf(Prefs.segmentMinutes) }
    var dashcam by remember { mutableStateOf(Prefs.dashcamMode) }
    var cap by remember { mutableIntStateOf(Prefs.storageCapMb) }
    var loop by remember { mutableStateOf(Prefs.loopMode) }
    var auto by remember { mutableStateOf(Prefs.autoUpload) }
    var wifi by remember { mutableStateOf(Prefs.wifiOnly) }
    var free by remember { mutableStateOf(Prefs.freeSpace) }
    val vt = VehicleType.fromId(vehicle)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // civic contribution
        Card1(Modifier.fillMaxWidth(), container = rp.surfaceContainer) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Ic(R.drawable.ic_info, rp.secondary); Spacer(Modifier.width(12.dp))
                    Column {
                        Txt("Civic sensor active", RpT.titleSm)
                        Txt(if (stats != null) "${Session.username}, your recordings add to the ${stats.commPotholes} potholes on the community map."
                            else "${Session.username}, your recordings help map the potholes on your roads.", RpT.bodySm, rp.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (stats != null) Tag("${stats.commTrips} community trips", rp.secondaryContainer, rp.onSecondaryContainer)
                    Spacer(Modifier.weight(1f))
                    TextAction("View community map", onOpenMap, icon = R.drawable.ic_map)
                }
            }
        }

        // live camera
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RpShape.md).background(Color.Black)) {
            CameraPreviewView(Modifier.fillMaxSize())
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Tag(if (CameraController.videoCapture != null) "Camera ready" else if (RecState.error != null) "Camera unavailable" else "Starting camera", Color(0x99000000), Color.White)
                Spacer(Modifier.weight(1f))
                Tag("00:00:00", Color(0x99000000), Color.White)
            }
            Row(Modifier.align(Alignment.BottomStart).padding(12.dp).clip(RpShape.default).background(Color(0x99000000)).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Ic(R.drawable.ic_my_location, if (acc in 0f..25f) Color(0xFF67DBB0) else Color(0xFFFFB871), 18.dp)
                Spacer(Modifier.width(6.dp))
                Txt(gpsLabel(acc), RpT.labelMd, Color.White)
                Spacer(Modifier.width(8.dp))
                Txt(if (acc >= 0) "±%.1f m".format(acc) else "no fix yet", RpT.monoSm, Color.White)
            }
        }

        // mounting checklist
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Txt("Mount the phone", RpT.headlineSm)
            Txt("Fix the phone on the windshield, facing the road ahead, level, with a clear view and the lens clean. Portrait or landscape both work.", RpT.bodySm, rp.onSurfaceVariant)
        }
        Card1(Modifier.fillMaxWidth()) {
            Column {
                Txt("MANUAL CHECK", RpT.labelSm, rp.onSurfaceVariant)
                listOf("Windshield bracket locked", "Phone positioned level", "USB-C charging connected", "Camera lens cleaned").forEachIndexed { i, t ->
                    CheckRow(t, checks[i]) { v -> checks = checks.toMutableList().also { it[i] = v } }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(rp.outlineVariant))
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ic(R.drawable.ic_satellite_alt, if (acc in 0f..25f) rp.success else rp.warning)
                    Spacer(Modifier.width(12.dp))
                    Txt(if (acc in 0f..25f) "GPS satellite lock active" else "Waiting for GPS (go outdoors)", RpT.bodyMd, modifier = Modifier.weight(1f))
                    Tag(if (acc in 0f..25f) "Auto · Active" else "Auto · Waiting", if (acc in 0f..25f) rp.successContainer else rp.warningContainer,
                        if (acc in 0f..25f) rp.onSuccessContainer else rp.onWarningContainer)
                }
            }
        }

        // options
        Card1(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Txt("Recording options", RpT.titleMd)
                Txt("Vehicle", RpT.labelMd, rp.onSurfaceVariant)
                ChipRow { VehicleType.entries.forEach { v -> Chip(v.label, vehicle == v.id, { vehicle = v.id; Prefs.vehicle = v.id }) } }
                Txt("The phone learns this vehicle's normal vibration for the first ${vt.calibrationSec} s above ${vt.minSpeedKmh.toInt()} km/h, then tags bumps.", RpT.bodySm, rp.onSurfaceVariant)
                Field("Vehicle name (optional)", vname, { vname = it; Prefs.vehicleName = it })
                Txt("Length of each part", RpT.labelMd, rp.onSurfaceVariant)
                ChipRow { listOf(1, 2, 5).forEach { m -> Chip("$m min", seg == m, { seg = m; Prefs.segmentMinutes = m }) } }
                SwitchRow("Dashcam mode (keep footage on phone)", "Footage stays on your phone. Bump clips upload automatically; anything you upload or import yourself is sent as recorded.", dashcam) { dashcam = it; Prefs.dashcamMode = it }
                if (dashcam) {
                    Txt("Storage cap · oldest unprotected phone clips are deleted first", RpT.bodySm, rp.onSurfaceVariant)
                    ChipRow { listOf(2, 4, 8).forEach { gb -> Chip("$gb GB", cap == gb * 1024, { cap = gb * 1024; Prefs.storageCapMb = cap }) } }
                } else SwitchRow("Road-data mode", "Keep only parts where the phone felt a bump (plus the part before it). Saves storage.", loop) { loop = it; Prefs.loopMode = it }
                SwitchRow("Upload automatically", "Send finished parts to the server without asking.", auto) { auto = it; Prefs.autoUpload = it }
                SwitchRow("Wi-Fi only", "Wait for Wi-Fi so mobile data is not used.", wifi) { wifi = it; Prefs.wifiOnly = it }
                SwitchRow("Free phone storage", if (dashcam) "Paused in dashcam mode." else "Delete the recording from the phone once the server has analysed it.", free) { free = it; Prefs.freeSpace = it }
                if (!notif && Build.VERSION.SDK_INT >= 33) TextAction("Allow notifications (recording and results)", askNotif, icon = R.drawable.ic_notifications)
                Box(Modifier.fillMaxWidth().height(1.dp).background(rp.outlineVariant))
                Txt("Tip: to keep recording reliably with the screen off, set Battery to “Unrestricted” for RoadPulse.", RpT.bodySm, rp.onSurfaceVariant)
                TextAction("Open app settings", {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
                }, icon = R.drawable.ic_settings)
            }
        }

        if (RecState.error != null) Banner(RecState.error!!, rp.errorContainer, rp.onErrorContainer, R.drawable.ic_error)

        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            PillButton("Start recording", {
                RecState.error = null
                RecordingService.start(ctx)
            }, Modifier.fillMaxWidth(), enabled = CameraController.videoCapture != null, icon = R.drawable.ic_fiber_manual_record, container = rp.tertiary, content = rp.onTertiary, height = 56.dp)
            Spacer(Modifier.height(8.dp))
            Txt("Tap before driving. The tabs lock during capture, and recording continues if the screen turns off.", RpT.bodySm, rp.onSurfaceVariant, align = TextAlign.Center)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ActiveTrip() {
    val ctx = LocalContext.current
    val vlabel = Prefs.vehicleName.ifBlank { RecState.vehicle.label }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PulseDot(rp.error); Spacer(Modifier.width(8.dp)); Txt("Recording", RpT.labelLg, rp.error)
            }
            Txt("Part ${RecState.part} · $vlabel", RpT.headlineSm)
            Txt("Road video, GPS and motion are being recorded. Keep the phone mounted and drive normally.", RpT.bodySm, rp.onSurfaceVariant)
        }
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RpShape.md).background(Color.Black)) {
            CameraPreviewView(Modifier.fillMaxSize())
            Row(Modifier.align(Alignment.TopStart).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(RpShape.default).background(Color(0xCCBA1A1A)).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    PulseDot(Color.White, 8.dp); Spacer(Modifier.width(6.dp)); Txt("REC", RpT.labelSm, Color.White)
                }
                Tag("Camera: active", Color(0x99000000), Color.White, R.drawable.ic_videocam)
                Tag(if (RecState.accuracyM in 0f..25f) "GPS fix" else "GPS…", Color(0x99000000), Color.White, R.drawable.ic_my_location)
            }
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt("Elapsed duration", RpT.labelMd, rp.onSurfaceVariant)
            Txt(Fmt.duration(RecState.elapsedSec), RpT.timer)
            Txt("%d km/h".format(RecState.speedKmh.toInt()), RpT.monoSm, rp.onSurfaceVariant)
        }
        if (RecState.batteryStart >= 0 && RecState.batteryNow >= 0) {
            Txt("Battery ${RecState.batteryStart}% → ${RecState.batteryNow}% since start", RpT.bodySm)
        }
        SwitchRow("Wet road", "Check earlier video around sharp bumps for hidden damage", RecState.wetRoad) {
            RecState.wetRoad = it
        }
        val acc = RecState.accuracyM
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Modifier.weight(1f), R.drawable.ic_directions_car, "Vehicle", vlabel, if (Prefs.vehicleName.isNotBlank()) RecState.vehicle.label else "")
            Tile(Modifier.weight(1f), R.drawable.ic_my_location, "GPS", gpsLabel(acc), if (acc >= 0) "±%.1f m · %d fixes".format(acc, RecState.fixes) else "no fix yet")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Modifier.weight(1f), R.drawable.ic_sensors, "Motion sensor",
                if (RecState.calibrated) "Ready" else "Calibrating ${RecState.calibrationPct}%",
                if (RecState.calibrated) "${RecState.bumps} bumps felt" else "Drive smoothly above ${RecState.vehicle.minSpeedKmh.toInt()} km/h")
            Tile(Modifier.weight(1f), R.drawable.ic_photo_camera, "Recording", "${Prefs.segmentMinutes}-min parts", if (Prefs.dashcamMode) "Dashcam mode" else if (Prefs.loopMode) "Road-data mode" else "Keeping all parts")
        }
        if (RecState.error != null) Banner(RecState.error!!, rp.warningContainer, rp.onWarningContainer, R.drawable.ic_warning)
        PillButton("Stop recording", { RecordingService.stop(ctx) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_stop_circle,
            container = rp.error, content = rp.onError, height = 56.dp)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Tile(modifier: Modifier, icon: Int, label: String, value: String, sub: String) {
    Card1(modifier, shape = RpShape.md, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Ic(icon, rp.secondary, 18.dp); Spacer(Modifier.width(6.dp)); Txt(label, RpT.labelSm, rp.onSurfaceVariant) }
            Txt(value, RpT.titleSm, maxLines = 1)
            if (sub.isNotEmpty()) Txt(sub, RpT.labelSm, rp.onSurfaceVariant, maxLines = 2)
        }
    }
}
