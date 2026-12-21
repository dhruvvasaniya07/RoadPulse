package com.roadpulse.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*

@Composable
internal fun LivePanel(open: (Int) -> Unit) {
    var demo by remember { mutableStateOf(true) }
    ChipRow {
        Chip("Live boxes", demo, { demo = true })
        Chip("Azure processing", !demo, { demo = false })
    }
    if (demo) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { BoxDemo() }
        return
    }
    val ctx = LocalContext.current
    val lifecycle = (ctx as LifecycleOwner).lifecycle
    val token = Session.token
    var feed by remember { mutableStateOf<Api.Live?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf(false) }
    var mine by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf<List<Pair<String, TripState>>>(emptyList()) }
    LaunchedEffect(Bus.tick) {
        local = withContext(Dispatchers.IO) {
            localTrips(ctx).mapNotNull { t ->
                val state = t.state()
                if (state.status in listOf("queued", "uploading", "error")) t.meta().title to state else null
            }
        }
    }
    LaunchedEffect(retry, token) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                while (isActive && Session.token == token) {
                    try {
                        feed = withContext(Dispatchers.IO) { Api.live() }
                        message = null
                    } catch (e: Exception) {
                        feed = null
                        if (e is ApiException && e.code == 404) {
                            message = "Azure needs the live processing update. Saved trips and snapshots are available under Detections."
                            break
                        }
                        message = adminError(e, token)
                        if (e is ApiException && e.code in listOf(401, 403)) break
                    }
                    delay(if (feed == null) 5000L else 1000L)
                }
            } finally {
                feed = null
            }
        }
    }
    if (picker) ImportDialog(demo = true) { picker = false }
    val live = feed
    val jobs = live?.jobs.orEmpty().filter { !mine || it.username == Session.username }
    val active = jobs.filter { it.state == "processing" || it.state == "queued" }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ChipRow {
                Chip("All uploads", !mine, { mine = false })
                Chip("My uploads", mine, { mine = true })
            }
        }
        message?.let { text ->
            item {
                Column {
                    Banner(text, rp.warningContainer, rp.onWarningContainer, R.drawable.ic_cloud_off, "Live feed unavailable")
                    TextAction("Retry", { retry++ }, icon = R.drawable.ic_refresh)
                }
            }
        }
        if (live == null && message == null) item { Txt("Connecting to Azure…", RpT.bodyMd) }
        if (live != null && active.isEmpty()) item {
            Txt("Ready for an upload", RpT.headlineSm)
        }
        items(active, key = { it.id }) { job -> JobCard(job, open) }
        items(local) { (title, state) ->
            Card1(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt(title, RpT.titleSm)
                    when (state.status) {
                        "queued" -> Txt(if (Prefs.wifiOnly) "Queued on this phone · Wi-Fi only" else "Waiting to upload", RpT.bodySm)
                        "error" -> Txt(state.error.ifBlank { "Upload failed. Retry in Driver mode." }, RpT.bodySm, rp.error)
                        else -> {
                            Txt(if (state.error == PREPARING_COPY) "Preparing video…" else "Uploading · ${(state.progress * 100).toInt()}%", RpT.bodySm)
                            Bar(state.progress, rp.secondary)
                        }
                    }
                }
            }
        }
        if (live != null) {
            item { PillButton("Choose a demo clip", { picker = true }, Modifier.fillMaxWidth(), R.drawable.ic_upload_file) }
            item {
                Txt("Keep Live open to see sampled frames from your own uploads. Other accounts show job progress and saved results.", RpT.bodySm, rp.onSurfaceVariant)
            }
            item {
                Card1(Modifier.fillMaxWidth(), container = rp.surfaceContainer) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Txt("How a detection becomes a report", RpT.titleMd)
                        Txt("Azure runs YOLO on one of every ${live.stride} frames. Each rectangle shows the predicted pothole and its score. The threshold is ${(live.confidence * 100).toInt()}%.", RpT.bodyMd)
                        Txt("A group needs ${live.hits} hits. A gap over ${live.cooldown} seconds starts another group. The strongest frame becomes the snapshot. A map pin needs GPS.", RpT.bodyMd)
                    }
                }
            }
            item { Section("Recent results") }
            items(jobs.filter { it.state == "done" || it.state == "error" }, key = { it.id }) { job -> JobCard(job, open) }
        }
    }
}

@Composable
private fun JobCard(job: Api.AdminJob, open: (Int) -> Unit) {
    Card1(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt("${job.username}  ·  ${Fmt.dateTime((job.created * 1000).toLong())}", RpT.titleSm)
            when (job.state) {
                "processing" -> {
                    job.sample?.let { sample ->
                        Image(sample.image.asImageBitmap(), "Azure detection preview", Modifier.fillMaxWidth()
                            .aspectRatio(sample.image.width.toFloat() / sample.image.height).heightIn(max = 360.dp))
                        Txt("Frame ${sample.frame}  ·  ${sample.seconds} s  ·  ${sample.boxes} boxes", RpT.monoSm)
                        if (sample.boxes > 0) Tag("Top score %.1f%%".format(100 * sample.confidence),
                            rp.warningContainer, rp.onWarningContainer)
                    }
                    Txt("Analysing ${(job.progress * 100).toInt()}%  ·  ${job.found} events", RpT.titleMd)
                    Bar(job.progress, rp.secondary, height = 8.dp)
                }
                "queued" -> Txt("Queued on Azure", RpT.titleMd)
                "error" -> Txt("Analysis failed", RpT.titleMd, rp.error)
                "done" -> {
                    Txt("Trip saved  ·  ${job.total ?: job.found} detections", RpT.titleMd)
                    job.tripId?.let { id -> TextAction("Open results", { open(id) }, icon = R.drawable.ic_arrow_forward) }
                }
            }
        }
    }
}
