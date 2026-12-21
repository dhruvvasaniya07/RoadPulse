package com.roadpulse.app

import ai.onnxruntime.*
import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.*
import java.nio.FloatBuffer
import kotlin.math.*

private data class Hit(val rect: RectF, val score: Float)
private data class SampleFrame(val bitmap: Bitmap, val seconds: Float, val progress: Float, val count: Int, val score: Float, val events: Int)

private fun overlaps(a: RectF, b: RectF): Boolean {
    val width = min(a.right, b.right) - max(a.left, b.left)
    val height = min(a.bottom, b.bottom) - max(a.top, b.top)
    if (width <= 0 || height <= 0) return false
    val intersection = width * height
    return intersection > .7f * (a.width()*a.height() + b.width()*b.height() - intersection)
}

private class PhoneDetector(val env: OrtEnvironment, val session: OrtSession) {
    private val side = 640
    private val area = side * side
    private val rgb = IntArray(area)
    private val channels = FloatArray(area * 3)
    private val input = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun predict(frame: Bitmap): List<Hit> {
        val scale = side.toFloat() / max(frame.width, frame.height)
        val w = frame.width * scale
        val h = frame.height * scale
        val x = (side - w) / 2
        val y = (side - h) / 2
        input.eraseColor(Color.rgb(114,114,114))
        Canvas(input).drawBitmap(frame, null, RectF(x, y, x+w, y+h), brush)
        input.getPixels(rgb, 0, side, 0, 0, side, side)
        for (i in rgb.indices) {
            channels[i] = Color.red(rgb[i]) / 255f
            channels[i+area] = Color.green(rgb[i]) / 255f
            channels[i+2*area] = Color.blue(rgb[i]) / 255f
        }
        val data = OnnxTensor.createTensor(env, FloatBuffer.wrap(channels), longArrayOf(1,3,640,640)).use { tensor ->
            session.run(mapOf("images" to tensor)).use { result ->
                val output = result[0] as OnnxTensor
                val floats = output.floatBuffer
                FloatArray(floats.remaining()).also { floats.get(it) }
            }
        }
        val n = data.size / 5
        val hits = mutableListOf<Hit>()
        for (i in (0 until n).filter { data[4*n+it] >= .25f }.sortedByDescending { data[4*n+it] }) {
            val cx = (data[i]-x)/scale
            val cy = (data[n+i]-y)/scale
            val dx = data[2*n+i]/(2*scale)
            val dy = data[3*n+i]/(2*scale)
            val rect = RectF(cx-dx,cy-dy,cx+dx,cy+dy)
            if (rect.intersect(0f,0f,frame.width.toFloat(),frame.height.toFloat()) &&
                hits.none { overlaps(it.rect,rect) }) hits.add(Hit(rect,data[4*n+i]))
            if (hits.size == 300) break
        }
        return hits
    }
}

private suspend fun analyse(ctx: Context, uri: Uri, show: (SampleFrame) -> Unit) {
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(ctx,uri)
        val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        require(duration > 0)
        val env = OrtEnvironment.getEnvironment()
        val session = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            ctx.assets.open("pothole.onnx").use { env.createSession(it.readBytes(), options) }
        }
        session.use {
            val model = PhoneDetector(env, it)
            var last = -2000L
            var hits = 0
            var events = 0
            for (ms in 0L until duration step 200L) {
                currentCoroutineContext().ensureActive()
                val frame = (if (android.os.Build.VERSION.SDK_INT >= 27)
                    reader.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 960, 960)
                    else reader.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
                    ?: error("Cannot decode frame")
                val boxes = model.predict(frame)
                if (boxes.isNotEmpty()) {
                    hits = if (ms - last > 1500) 1 else hits+1
                    last = ms
                    if (hits == 2) events++
                }
                val image = frame.copy(Bitmap.Config.ARGB_8888, true)
                frame.recycle()
                val canvas = Canvas(image)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 4f; textSize = 26f }
                for (box in boxes) {
                    paint.color = Color.rgb(205,32,42)
                    paint.style = Paint.Style.STROKE
                    canvas.drawRect(box.rect,paint)
                    val label = "Pothole ${(box.score*100).roundToInt()}%"
                    val width = paint.measureText(label)+12f
                    val left = min(box.rect.left,image.width-width).coerceAtLeast(0f)
                    val top = (box.rect.top-36f).coerceAtLeast(0f)
                    paint.style = Paint.Style.FILL
                    canvas.drawRect(left,top,left+width,top+36f,paint)
                    paint.color = Color.WHITE
                    canvas.drawText(label,left+6f,top+27f,paint)
                }
                val sample = SampleFrame(image,ms/1000f,min(1f,(ms+200f)/duration),boxes.size,boxes.firstOrNull()?.score ?: 0f,events)
                withContext(Dispatchers.Main) { show(sample) }
                delay(50)
            }
        }
    } finally { reader.release() }
}

@Composable
internal fun BoxDemo() {
    val ctx = LocalContext.current
    val lifecycle = (ctx as LifecycleOwner).lifecycle
    var uri by remember { mutableStateOf<Uri?>(null) }
    var run by remember { mutableStateOf(false) }
    var sample by remember { mutableStateOf<SampleFrame?>(null) }
    var status by remember { mutableStateOf("Choose a road clip to begin.") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) { uri = it; sample = null; status = "Clip ready" }
    }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && run) { run = false; status = "Stopped" }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(run, uri) {
        val video = uri ?: return@LaunchedEffect
        if (!run) return@LaunchedEffect
        status = "Loading YOLOv8s…"
        sample = null
        var best: SampleFrame? = null
        try {
            withContext(Dispatchers.Default) {
                analyse(ctx,video) { next ->
                    sample = next
                    if (next.score > (best?.score ?: 0f)) best = next
                    status = "Analysing"
                }
            }
            val final = sample
            best?.let { sample = it.copy(progress=1f,events=final?.events ?: 0) }
            status = if (best == null) "Finished · no boxes" else "Finished · highest scoring frame"
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { status = "Could not analyse this clip. Try an H.264 MP4." }
        run = false
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Txt("Live box detection", RpT.headlineSm)
        Txt("YOLOv8s checks five samples per video second on this phone. No upload or saved trip.", RpT.bodySm, rp.onSurfaceVariant)
        if (!run) OutlinePill("Choose video", { picker.launch(arrayOf("video/*")) }, Modifier.fillMaxWidth())
        if (uri != null) PillButton(if (run) "Stop" else "Start detection", {
            if (run) status = "Stopped"
            run = !run
        }, Modifier.fillMaxWidth())
        Txt(status, RpT.titleMd)
        sample?.let {
            Image(it.bitmap.asImageBitmap(),"Pothole predictions",Modifier.fillMaxWidth().heightIn(max=340.dp))
            Bar(it.progress,rp.secondary)
            Txt("%.1f s  ·  %d boxes  ·  %d events".format(it.seconds,it.count,it.events),RpT.titleSm)
            Txt("Threshold 25% · Two hits within 1.5 seconds count as an event. Processing speed depends on the phone.",RpT.bodySm,rp.onSurfaceVariant)
        }
    }
}
