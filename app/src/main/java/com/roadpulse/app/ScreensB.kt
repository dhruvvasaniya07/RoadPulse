package com.roadpulse.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// =====================================================================================================  UPLOAD
private class RecRow(val trip: LocalTrip, val meta: TripMeta, val st: TripState, val size: Long)

@Composable
fun UploadScreen(serverOk: Boolean?, onBell: () -> Unit, onGoRecord: () -> Unit, onOpenTrip: (Int) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<RecRow>>(emptyList()) }
    var wifi by remember { mutableStateOf(Prefs.wifiOnly) }
    var playing by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<RecRow?>(null) }
    var importing by remember { mutableStateOf(false) }

    LaunchedEffect(Bus.tick) {
        rows = withContext(Dispatchers.IO) { localTrips(ctx).map { RecRow(it, it.meta(), it.state(), it.sizeBytes) } }
    }
    val total = remember(rows) { rows.sumOf { it.size } }
    val overCap by produceState(false, rows) {
        value = false
        val recordings = rows
        if (!Prefs.dashcamMode || recordings.isEmpty()) return@produceState
        val cap = Prefs.storageCapMb * 1024L * 1024
        value = total > cap || withContext(Dispatchers.IO) {
            // Count companions of finished recordings, as the dashcam cap does.
            val names = recordings.mapTo(hashSetOf()) { it.trip.name }
            val extra = recordings.first().trip.dir.listFiles()?.sumOf {
                if (it.extension != "mp4" && it.name.substringBefore('.') in names) it.length() else 0L
            } ?: 0L
            total + extra > cap
        }
    }

    Column(Modifier.fillMaxSize().background(rp.background)) {
        TopBar("Upload", serverOk, onBell)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Txt("Local recordings", RpT.titleLg); Spacer(Modifier.width(8.dp))
                            Tag("${rows.size}", rp.secondaryContainer, rp.onSecondaryContainer)
                        }
                        Txt("${Fmt.size(total)} total", RpT.bodySm, rp.onSurfaceVariant)
                    }
                    PillButton("Sync all", { Uploader.syncAll(ctx); Bus.changed() }, icon = R.drawable.ic_cloud_upload, height = 40.dp,
                        enabled = rows.any { it.st.status != "done" && it.st.status != "uploading" && it.st.status != "analysing" })
                }
            }
            item {
                Card1(Modifier.fillMaxWidth(), shape = RpShape.md, padding = 12.dp) {
                    Column {
                        SwitchRow("Upload on Wi-Fi only", "Uses unmetered networks for new uploads.", wifi) { wifi = it; Prefs.wifiOnly = it }
                        Spacer(Modifier.height(4.dp))
                        ClipRetentionOption()
                        Txt("Large videos may be reduced to 720p for upload. Imported originals outside RoadPulse stay unchanged.", RpT.bodySm, rp.onSurfaceVariant)
                        OutlinePill("Import dashcam video", { importing = true }, Modifier.fillMaxWidth(), icon = R.drawable.ic_download)
                    }
                }
            }
            if (overCap) item {
                Txt("Storage cap reached. Delete or upload old bump clips to free space.", RpT.bodySm, rp.warning)
            }
            if (rows.isEmpty()) item {
                EmptyState(R.drawable.ic_folder_open, "No recordings yet",
                    "Record a road segment from your windshield mount, or import a dashcam video, to send video and GPS for pothole detection.") {
                    PillButton("Go to Record", onGoRecord, icon = R.drawable.ic_videocam)
                }
            }
            items(rows, key = { it.trip.name }) { r ->
                RecCard(r, onPlay = { playing = r.trip.video }, onUpload = { Uploader.enqueue(ctx, r.trip) }, onRetry = { Uploader.retry(ctx, r.trip) },
                    onDelete = { deleting = r }, onView = { onOpenTrip(r.st.tripId) })
            }
        }
    }

    playing?.let { Player(it) { playing = null } }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null }, containerColor = rp.surfaceHigh, shape = RpShape.dialog,
            title = { Txt("Delete this recording?", RpT.headlineSm) },
            text = { Txt("The video and GPS file are removed from this phone${if (r.st.status == "done") "" else " and it will not be analysed"}.", RpT.bodyMd, rp.onSurfaceVariant) },
            confirmButton = { TextButton({
                WorkManager.getInstance(ctx).cancelUniqueWork("upload_${r.trip.dir.name}_${r.trip.name}")
                r.trip.delete(); deleting = null
            }) { Text("Delete", color = rp.error) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel", color = rp.onSurfaceVariant) } },
        )
    }
    if (importing) ImportDialog(onDismiss = { importing = false })
}

@Composable
private fun RecCard(r: RecRow, onPlay: () -> Unit, onUpload: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit, onView: () -> Unit) {
    val st = r.st
    val vname = r.meta.vehicleName.ifBlank { VehicleType.fromId(r.meta.vehicle).label }
    val when_ = Fmt.date(if (r.meta.startEpoch > 0) r.meta.startEpoch else r.trip.video.lastModified())
    Card1(Modifier.fillMaxWidth(), shape = RpShape.xl) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(r.meta.title, RpT.titleMd, maxLines = 2)
            val origin = when (r.meta.source) {
                "dashcam" -> "Dashcam import"
                "demo" -> "Admin demo"
                else -> "${r.meta.bumps} bumps felt"
            }
            Txt("$vname · $origin", RpT.bodySm, rp.onSurfaceVariant)
            Txt("${Fmt.size(r.size)} · ${Fmt.minutes(r.meta.durationS.toLong())} · $when_", RpT.bodySm, rp.onSurfaceVariant)
            Box(Modifier.fillMaxWidth().height(1.dp).background(rp.outlineVariant))
            when (st.status) {
                "not_uploaded" -> Tag("Not uploaded", rp.surfaceHigh, rp.onSurfaceVariant)
                "queued" -> StatusRow(R.drawable.ic_schedule, "Queued", st.error.ifEmpty { if (Prefs.wifiOnly) "Waiting for Wi-Fi" else "Waiting in upload queue" }, null, rp.onSurfaceVariant)
                "uploading" -> if (st.error == PREPARING_COPY) Tag(PREPARING_COPY, rp.surfaceHigh, rp.onSurfaceVariant)
                    else StatusRow(R.drawable.ic_cloud_upload, "Uploading", "Uploading video & GPS track", st.progress, rp.secondary)
                "analysing" -> StatusRow(R.drawable.ic_hourglass_top, "Analysing", "${st.found} potholes found so far", st.progress, rp.warning)
                "done" -> StatusRow(R.drawable.ic_check_circle, "Done", "${st.potholes} potholes detected", 1f, rp.success)
                else -> StatusRow(R.drawable.ic_error, "Failed", st.error, null, rp.error)
            }
            if (r.trip.video.isFile) Row(verticalAlignment = Alignment.CenterVertically) {
                TextAction("Play", onPlay)
                val marker = r.trip.protectionFile
                var marked by remember(r) { mutableStateOf(marker.exists()) }
                var failed by remember { mutableStateOf(false) }
                TextAction(if (marked) "Unprotect" else "Protect", {
                    failed = !runCatching { synchronized(ClipRetention) {
                        if (marked) marker.delete() else r.trip.video.isFile && marker.createNewFile()
                    } }.getOrDefault(false)
                    marked = marker.exists()
                })
                if (failed) Txt("Change failed", RpT.labelSm, rp.error)
                else if (r.meta.bumps > 0) Txt("Bump clip", RpT.labelSm, rp.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextAction("Delete", onDelete, color = rp.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                when (st.status) {
                    "not_uploaded" -> PillButton("Upload", onUpload, height = 40.dp)
                    "error" -> PillButton("Retry", onRetry, icon = R.drawable.ic_refresh, height = 40.dp)
                    "done" -> if (st.tripId > 0) OutlinePill("View trip", onView)
                }
            }
        }
    }
}

@Composable
private fun StatusRow(icon: Int, label: String, detail: String, progress: Float?, color: androidx.compose.ui.graphics.Color) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ic(icon, color, 18.dp); Spacer(Modifier.width(6.dp))
            Txt(label, RpT.titleSm, color)
            if (progress != null) { Spacer(Modifier.weight(1f)); Txt("${(progress * 100).toInt()}%", RpT.labelSm, rp.onSurfaceVariant) }
        }
        if (detail.isNotEmpty()) Txt(detail, RpT.labelSm, rp.onSurfaceVariant)
        if (progress != null) Bar(progress, color)
    }
}

// ---------------------------------------------------------------- dashcam import
private fun nameOf(ctx: Context, uri: Uri): String = try {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
} catch (_: Exception) { null } ?: "video.mp4"

private fun copyIn(ctx: Context, uri: Uri, to: File) {
    ctx.contentResolver.openInputStream(uri)!!.use { i -> to.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
}

private fun importDashcam(ctx: Context, video: Uri, gps: Uri?, title: String, demo: Boolean): LocalTrip {
    val dir = tripsDir(ctx)
    val name = "import_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val t = LocalTrip(dir, name)
    copyIn(ctx, video, t.video)
    if (gps != null) {
        val ext = nameOf(ctx, gps).substringAfterLast('.', "csv").lowercase().let { if (it in listOf("csv", "gpx", "nmea", "txt", "log", "kml")) it else "txt" }
        copyIn(ctx, gps, File(dir, "$name.$ext"))
    }
    var dur = 0
    try {
        val mmr = MediaMetadataRetriever(); mmr.setDataSource(t.video.absolutePath)
        dur = ((mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000).toInt(); mmr.release()
    } catch (_: Exception) { }
    t.writeMeta(TripMeta(0L, dur, Prefs.vehicle, Prefs.vehicleName, if (demo) "demo" else "dashcam", title.ifBlank { nameOf(ctx, video).substringBeforeLast('.') }, 0))
    Bus.changed()
    return t
}

@Composable
internal fun ImportDialog(demo: Boolean = false, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var video by remember { mutableStateOf<Uri?>(null) }
    var gps by remember { mutableStateOf<Uri?>(null) }
    var title by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { video = u; if (title.isBlank()) title = nameOf(ctx, u).substringBeforeLast('.') } }
    val pickGps = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) gps = u }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() }, containerColor = rp.surfaceHigh, shape = RpShape.dialog,
        title = { Txt(if (demo) "Analyse a demo clip" else "Import dashcam video", RpT.headlineSm) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Txt(if (demo) "Choose a road video to upload to Azure. The trip and snapshots are saved without map pins. A copy appears in Uploads. Your Wi-Fi settings apply."
                    else "Pick the video from your dashcam. If the dashcam saves GPS in a separate file (.gpx, .nmea or .csv), pick that too; if the GPS is stored inside the video, leave it empty.", RpT.bodySm, rp.onSurfaceVariant)
                OutlinePill(if (video == null) "Choose video" else "Video: ${nameOf(ctx, video!!)}", { pickVideo.launch(arrayOf("video/*")) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_videocam)
                if (!demo) OutlinePill(if (gps == null) "Choose GPS file (optional)" else "GPS: ${nameOf(ctx, gps!!)}", { pickGps.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_my_location)
                Field("Title", title, { title = it })
                if (err != null) Txt(err!!, RpT.bodySm, rp.error)
            }
        },
        confirmButton = {
            TextButton(enabled = video != null && !busy, onClick = {
                busy = true; err = null
                scope.launch {
                    try {
                        val t = withContext(Dispatchers.IO) { importDashcam(ctx, video!!, gps, title, demo) }
                        if (demo || Prefs.autoUpload) Uploader.enqueue(ctx, t)
                        onDismiss()
                    } catch (e: Exception) { err = "Could not import: ${e.message}"; busy = false }
                }
            }) { if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(if (demo) "Upload and analyse" else "Import", color = rp.secondary) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel", color = rp.onSurfaceVariant) } },
    )
}

// =====================================================================================================  TRIPS
private sealed interface TripsLoad {
    object Loading : TripsLoad
    class Ok(val trips: List<Api.Trip>, val stats: Api.Stats?) : TripsLoad
    class Err(val msg: String) : TripsLoad
}

private fun milestone(v: Double, steps: List<Double>) = steps.firstOrNull { it > v } ?: (Math.ceil(v / 1000) * 1000 + 1000)

@Composable
fun TripsScreen(serverOk: Boolean?, onBell: () -> Unit, onOpenTrip: (Int) -> Unit, onOpenMap: () -> Unit, onGoRecord: () -> Unit, onGoUpload: () -> Unit,
                theme: Int, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    var all by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<TripsLoad>(TripsLoad.Loading) }
    var expanded by remember { mutableStateOf(false) }

    LaunchedEffect(all, reload, Bus.tick) {
        if (load !is TripsLoad.Ok) load = TripsLoad.Loading
        load = try {
            withContext(Dispatchers.IO) {
                val t = Api.trips(all)
                val s = try { Api.stats() } catch (e: ApiException) { if (e.code == 401) throw e else null } catch (e: Exception) { null }
                TripsLoad.Ok(t, s)
            }
        } catch (e: ApiException) {
            if (e.code == 401) Session.signOut()
            TripsLoad.Err(friendlyError(e))
        } catch (e: Exception) { TripsLoad.Err(friendlyError(e)) }
    }

    Column(Modifier.fillMaxSize().background(rp.background)) {
        TopBar("Trips", serverOk, onBell)
        val l = load
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (Session.isAdmin) item {
                ChipRow { Chip("My trips", !all, { all = false }); Chip("All users", all, { all = true }, icon = R.drawable.ic_verified_user) }
            }
            when (l) {
                is TripsLoad.Loading -> {
                    item { Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = rp.outline); Spacer(Modifier.width(8.dp))
                        Txt("Syncing trips from the server…", RpT.bodySm, rp.onSurfaceVariant) } }
                    item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Skeleton(Modifier.weight(1f).height(110.dp)); Skeleton(Modifier.weight(1f).height(110.dp)) } }
                    items(3) { Skeleton(Modifier.fillMaxWidth().height(96.dp)) }
                }
                is TripsLoad.Err -> item {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Banner(l.msg, rp.errorContainer, rp.onErrorContainer, R.drawable.ic_error, "Could not load trips")
                        Spacer(Modifier.height(12.dp))
                        PillButton("Try again", { reload++ }, icon = R.drawable.ic_refresh)
                    }
                }
                is TripsLoad.Ok -> {
                    val s = l.stats
                    if (l.trips.isEmpty() && !all) item {
                        EmptyState(R.drawable.ic_route, "No trips yet", "Record a road trip, or import a dashcam video, to see analysed routes and pothole counts here.") {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                PillButton("Record trip", onGoRecord, Modifier.fillMaxWidth(), icon = R.drawable.ic_videocam)
                                OutlinePill("Upload video", onGoUpload, Modifier.fillMaxWidth(), icon = R.drawable.ic_cloud_upload)
                            }
                        }
                    } else {
                        if (s != null) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Txt("Total trips: ${s.myTrips}", RpT.labelMd, rp.onSurfaceVariant, modifier = Modifier.weight(1f))
                                        Tag(Prefs.vehicleName.ifBlank { VehicleType.fromId(Prefs.vehicle).label }, rp.surfaceHigh, rp.onSurfaceVariant, R.drawable.ic_directions_car)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        StatTile(Modifier.weight(1f), "Total mapped", "%.1f km".format(s.myKm), "+%.1f km this week".format(s.kmWeek),
                                            s.myKm / milestone(s.myKm, listOf(10.0, 25.0, 50.0, 100.0, 200.0, 500.0, 1000.0)),
                                            "Next: ${milestone(s.myKm, listOf(10.0, 25.0, 50.0, 100.0, 200.0, 500.0, 1000.0)).toInt()} km")
                                        StatTile(Modifier.weight(1f), "Potholes logged", "${s.myPotholes}", "+${s.potholesWeek} this week",
                                            s.myPotholes / milestone(s.myPotholes.toDouble(), listOf(10.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1000.0)),
                                            "Next: ${milestone(s.myPotholes.toDouble(), listOf(10.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1000.0)).toInt()} potholes")
                                    }
                                }
                            }
                        }
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Ic(R.drawable.ic_route, rp.secondary, 20.dp); Spacer(Modifier.width(8.dp))
                                Txt(if (all) "All users' trips" else "Trips on the server", RpT.titleMd); Spacer(Modifier.width(8.dp))
                                Tag("${l.trips.size}", rp.secondaryContainer, rp.onSecondaryContainer)
                                Spacer(Modifier.weight(1f))
                                if (l.trips.size > 3) TextAction(if (expanded) "Show less" else "Explore", { expanded = !expanded }, icon = if (expanded) null else R.drawable.ic_arrow_forward)
                            }
                        }
                        if (l.trips.isEmpty()) item { Txt("No trips here yet.", RpT.bodyMd, rp.onSurfaceVariant) }
                        items(if (expanded) l.trips else l.trips.take(3), key = { it.id }) { t -> TripCard(t, all) { onOpenTrip(t.id) } }

                        item {
                            Card1(Modifier.fillMaxWidth(), container = rp.surfaceContainer, onClick = onOpenMap) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Ic(R.drawable.ic_map, rp.secondary, 28.dp); Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Txt("Community map", RpT.titleMd)
                                        Txt(if (s != null) "${s.commPotholes} potholes from ${s.commTrips} trips by ${s.commUsers} users" else "See potholes reported by everyone", RpT.bodySm, rp.onSurfaceVariant)
                                    }
                                    Ic(R.drawable.ic_chevron_right, rp.onSurfaceVariant)
                                }
                            }
                        }
                        if (l.trips.isNotEmpty()) item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Txt("Activity", RpT.titleMd, modifier = Modifier.weight(1f)); Txt("Recent events", RpT.labelSm, rp.onSurfaceVariant) }
                                l.trips.take(3).forEach { t ->
                                    Row(Modifier.fillMaxWidth().clip(RpShape.md).clickable { onOpenTrip(t.id) }.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                                        Box(Modifier.padding(top = 6.dp).size(8.dp).clip(RpShape.full).background(rp.secondary)); Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Txt("${if (all && t.username.isNotBlank()) t.username + ": " else ""}trip analysed · ${t.potholes} potholes", RpT.titleSm)
                                            Txt(t.title, RpT.bodySm, rp.onSurfaceVariant, maxLines = 1)
                                        }
                                        Txt(Fmt.ago(t.createdAt), RpT.labelSm, rp.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {   // account + appearance
                Card1(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Ic(R.drawable.ic_person, rp.onSurfaceVariant); Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Txt(Session.username, RpT.titleSm)
                                Txt(if (Session.isAdmin) "Admin · can see all users' trips" else "Your trips are private to you", RpT.bodySm, rp.onSurfaceVariant)
                            }
                            TextAction("Sign out", { Session.signOut() }, icon = R.drawable.ic_logout, color = rp.error)
                        }
                        PrivacyActions()
                        AppearanceOptions(theme, onTheme)
                        Txt("RoadPulse ${AppConfig.VERSION_LABEL}", RpT.labelSm, rp.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun Skeleton(modifier: Modifier) { Box(modifier.clip(RpShape.xl).background(rp.surfaceHigh)) }

@Composable
private fun StatTile(modifier: Modifier, label: String, value: String, delta: String, progress: Double, target: String) {
    Card1(modifier, shape = RpShape.xl, padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Txt(label, RpT.labelMd, rp.onSurfaceVariant)
            Txt(value, RpT.headlineSm)
            Txt(delta, RpT.labelSm, rp.secondary)
            Spacer(Modifier.height(4.dp))
            Bar(progress.toFloat(), rp.secondary)
            Txt(target, RpT.labelSm, rp.onSurfaceVariant)
        }
    }
}

@Composable
internal fun TripCard(t: Api.Trip, showUser: Boolean, onClick: () -> Unit) {
    Card1(Modifier.fillMaxWidth(), onClick = onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Txt(t.title, RpT.titleMd, maxLines = 2)
                    val who = if (showUser && t.username.isNotBlank()) "by ${t.username} · " else ""
                    Txt(who + VehicleType.fromId(t.vehicle).label.takeIf { t.vehicle.isNotBlank() }.orEmpty().ifEmpty { "Trip" }, RpT.bodySm, rp.onSurfaceVariant)
                }
                Ic(R.drawable.ic_chevron_right, rp.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Tag("Analysed", rp.successContainer, rp.onSuccessContainer, R.drawable.ic_verified)
                Tag("${t.potholes} potholes", rp.warningContainer, rp.onWarningContainer, R.drawable.ic_warning)
                if (t.imuMatched > 0) Tag("${t.imuMatched} nearby bumps", rp.secondaryContainer, rp.onSecondaryContainer)
            }
            Txt("%.1f km · %s".format(t.km, Fmt.dateShort((t.createdAt * 1000).toLong())), RpT.bodySm, rp.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ClipRetentionOption() {
    val owner = tripOwner(Session.token) ?: return
    var enabled by remember(owner) { mutableStateOf(Prefs.deleteUploaded(owner)) }
    var confirm by remember(owner) { mutableStateOf(false) }
    fun update(value: Boolean) {
        synchronized(ClipRetention) { Prefs.setDeleteUploaded(owner, value) }
        enabled = value
        confirm = false
    }
    SwitchRow("Delete phone copy after upload",
        if (enabled) "New uploads are removed locally after successful analysis. Protected clips stay."
        else "Keep uploads on this phone, subject to the dashcam storage limit.", enabled) {
        if (it) confirm = true else update(false)
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Remove uploaded clips from this phone?") },
        text = { Text("For newly queued uploads, RoadPulse will delete its local video, GPS and bump files after analysis succeeds. Protected clips and failed uploads stay. Azure trip results remain. Masked playback may still be processing or unavailable.") },
        confirmButton = { TextButton(onClick = { update(true) }) { Text("Enable deletion") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep copies") } }
    )
}
