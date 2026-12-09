package com.roadpulse.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Run something on the main (screen) thread. Network code runs in background threads and uses this to update the UI. */
fun runUi(block: () -> Unit) { Handler(Looper.getMainLooper()).post(block) }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)   // phone sits on the windshield mount, screen stays on
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().safeDrawingPadding()) { App() } } } }
    }
}

@Composable
fun App() {
    var loggedIn by remember { mutableStateOf(false) }
    if (!loggedIn) LoginScreen { loggedIn = true } else HomeScreen { Api.token = ""; loggedIn = false }
}

// ------------------------------------------------------------------ login
@Composable
fun LoginScreen(onDone: () -> Unit) {
    var server by remember { mutableStateOf(Api.baseUrl) }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("RoadPulse", style = MaterialTheme.typography.headlineLarge)
        Text("Every vehicle, a sensor for the road.")
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(server, { server = it }, label = { Text("Server address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(user, { user = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pass, { pass = it }, label = { Text("Password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        Row {
            Button(enabled = !busy, onClick = {
                busy = true; msg = ""
                Api.baseUrl = server.trim().trimEnd('/')
                Thread {
                    try { Api.login(user, pass); runUi { busy = false; onDone() } }
                    catch (e: Exception) { runUi { busy = false; msg = e.message ?: "Could not connect" } }
                }.start()
            }) { Text("Sign in") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(enabled = !busy, onClick = {
                busy = true; msg = ""
                Api.baseUrl = server.trim().trimEnd('/')
                Thread {
                    try { Api.register(user, pass); runUi { busy = false; msg = "Account created. Now press Sign in." } }
                    catch (e: Exception) { runUi { busy = false; msg = e.message ?: "Could not connect" } }
                }.start()
            }) { Text("Create account") }
        }
        if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.error)
    }
}

// ------------------------------------------------------------------ home with 3 tabs
@Composable
fun HomeScreen(onSignOut: () -> Unit) {
    val ctx = LocalContext.current
    val rec = remember { TripRecorder(ctx) }
    var recording by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    val titles = listOf("Record", "Upload", "Trips")

    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = tab) {
            titles.forEachIndexed { i, t ->
                Tab(selected = tab == i, enabled = !recording, onClick = { tab = i }, text = { Text(t) })
            }
        }
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> RecordTab(rec, recording) { recording = it }
                1 -> UploadTab()
                else -> TripsTab()
            }
        }
        if (!recording) TextButton(onClick = onSignOut) { Text("Sign out") }
    }
}

// ------------------------------------------------------------------ tab 1: record
@Composable
fun RecordTab(rec: TripRecorder, recording: Boolean, setRecording: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val perms = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )
    fun granted() = perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
    var ok by remember { mutableStateOf(granted()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ok = granted() }

    if (!ok) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("RoadPulse needs the camera (to see the road) and GPS (to place each pothole on the map).")
            Spacer(Modifier.height(12.dp))
            Button(onClick = { launcher.launch(perms) }) { Text("Allow camera and location") }
        }
    } else {
        Box(Modifier.fillMaxSize()) {
            CameraPreview(rec, Modifier.fillMaxSize())
            Column(Modifier.align(Alignment.BottomCenter).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (recording) "Recording…  GPS fixes: ${rec.fixes.intValue}" else "Mount the phone, then press start.",
                    color = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    if (recording) { rec.stop(); setRecording(false) }
                    else if (rec.start()) setRecording(true)
                }) { Text(if (recording) "Stop" else "Start recording") }
            }
        }
    }
}

// ------------------------------------------------------------------ tab 2: upload
private fun uploadOne(video: File, status: MutableMap<String, String>) {
    val key = video.nameWithoutExtension
    Thread {
        try {
            runUi { status[key] = "Uploading…" }
            val job = Api.upload(video)
            while (true) {
                val j = Api.jobStatus(job)
                val s = j.optString("status")
                val line = when (s) {
                    "queued" -> "Uploaded. Waiting for the server…"
                    "processing" -> "Analysing: ${(j.optDouble("progress", 0.0) * 100).toInt()}%  ·  ${j.optInt("found")} potholes so far"
                    "done" -> "Done ✓  ${j.optInt("potholes")} potholes found. Awaiting admin review."
                    else -> "Failed: ${j.optString("error")}"
                }
                runUi { status[key] = line }
                if (s == "done" || s == "error") break
                Thread.sleep(3000)
            }
        } catch (e: Exception) {
            runUi { status[key] = "Failed: ${e.message}" }
        }
    }.start()
}

@Composable
fun UploadTab() {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(localTrips(ctx)) }
    val status = remember { mutableStateMapOf<String, String>() }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Recordings on this phone", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { items = localTrips(ctx) }) { Text("Refresh") }
        if (items.isEmpty()) Text("Nothing recorded yet.")
        LazyColumn {
            items(items, key = { it.name }) { f ->
                val key = f.nameWithoutExtension
                Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(key, style = MaterialTheme.typography.titleSmall)
                        Text("${f.length() / 1_000_000} MB")
                        Text(status[key] ?: "Not uploaded yet")
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Button(onClick = { uploadOne(f, status) }) { Text("Upload") }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = { deleteTrip(f); items = localTrips(ctx) }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ tab 3: trips already on the server
@Composable
fun TripsTab() {
    var rows by remember { mutableStateOf<List<Api.Trip>>(emptyList()) }
    var msg by remember { mutableStateOf("Loading…") }
    fun load() {
        msg = "Loading…"
        Thread {
            try {
                val r = Api.trips()
                runUi { rows = r; msg = if (r.isEmpty()) "No trips on the server yet." else "" }
            } catch (e: Exception) { runUi { msg = e.message ?: "Could not load" } }
        }.start()
    }
    LaunchedEffect(Unit) { load() }

    val fmt = remember { SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Your trips", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { load() }) { Text("Refresh") }
        if (msg.isNotEmpty()) Text(msg)
        LazyColumn {
            items(rows, key = { it.id }) { t ->
                Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(t.title, style = MaterialTheme.typography.titleSmall)
                        Text("${t.potholes} potholes  ·  ${"%.1f".format(t.km)} km")
                        Text(fmt.format(Date((t.created * 1000).toLong())))
                    }
                }
            }
        }
    }
}
