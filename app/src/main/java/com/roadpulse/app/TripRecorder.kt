package com.roadpulse.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Looper
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun tripsDir(ctx: Context): File = File(ctx.getExternalFilesDir(null), "trips").apply { mkdirs() }

/** Finished recordings (video + GPS + start-time file all present), newest first. */
fun localTrips(ctx: Context): List<File> =
    (tripsDir(ctx).listFiles { f ->
        f.extension == "mp4" &&
            File(f.parentFile, f.nameWithoutExtension + ".json").exists() &&
            File(f.parentFile, f.nameWithoutExtension + ".csv").exists()
    } ?: emptyArray()).sortedByDescending { it.name }

fun deleteTrip(video: File) {
    val b = video.nameWithoutExtension
    listOf("mp4", "csv", "json").forEach { File(video.parentFile, "$b.$it").delete() }
}

/** Records the road video and, once per second, the GPS position into a CSV (time = epoch milliseconds). */
class TripRecorder(private val ctx: Context) {
    private val fused = LocationServices.getFusedLocationProviderClient(ctx)
    private var recording: Recording? = null
    private var writer: BufferedWriter? = null
    private var startEpoch = 0L

    var videoCapture: VideoCapture<Recorder>? = null
    val fixes = mutableIntStateOf(0)

    private val callback = object : LocationCallback() {
        override fun onLocationResult(res: LocationResult) {
            for (l in res.locations) {
                writer?.write("${l.time},${l.latitude},${l.longitude},${l.speed},${l.accuracy}\n")
                fixes.intValue++
            }
            writer?.flush()
        }
    }

    @SuppressLint("MissingPermission")   // we only call this after the permission screen succeeded
    fun start(): Boolean {
        val vc = videoCapture ?: return false
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val dir = tripsDir(ctx)
        val csv = File(dir, "trip_$stamp.csv")
        val json = File(dir, "trip_$stamp.json")
        writer = BufferedWriter(FileWriter(csv)).also { it.write("time,lat,lon,speed,accuracy\n") }
        fixes.intValue = 0
        fused.requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L).build(),
            callback, Looper.getMainLooper()
        )
        val out = FileOutputOptions.Builder(File(dir, "trip_$stamp.mp4")).build()
        recording = vc.output.prepareRecording(ctx, out)      // no .withAudioEnabled(): road video needs no sound
            .start(ContextCompat.getMainExecutor(ctx)) { ev ->
                if (ev is VideoRecordEvent.Start) startEpoch = System.currentTimeMillis()
                if (ev is VideoRecordEvent.Finalize && !ev.hasError()) {
                    json.writeText(JSONObject().put("start_epoch", startEpoch).toString())
                }
            }
        return true
    }

    fun stop() {
        recording?.stop(); recording = null
        fused.removeLocationUpdates(callback)
        writer?.close(); writer = null
    }
}

/** The live camera picture. Also hands the recorder its VideoCapture. */
@Composable
fun CameraPreview(rec: TripRecorder, modifier: Modifier = Modifier) {
    val owner = LocalContext.current as LifecycleOwner
    AndroidView(modifier = modifier, factory = { c ->
        val view = PreviewView(c)
        val future = ProcessCameraProvider.getInstance(c)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                .build()
            val vc = VideoCapture.withOutput(recorder)
            rec.videoCapture = vc
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, vc)
        }, ContextCompat.getMainExecutor(c))
        view
    })
}
