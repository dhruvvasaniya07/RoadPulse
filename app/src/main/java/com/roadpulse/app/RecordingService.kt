package com.roadpulse.app

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

internal val LocalTrip.protectionFile get() = File(dir, "$name.protected")

/**
 * Records a trip as a foreground service, so it keeps going when the screen turns off or you switch apps.
 * The trip is cut into parts (default 1 minute). Each part is its own set of files:
 * video + GPS track + bumps felt by the phone + info file. In Loop mode, parts in which the phone felt no bump
 * are thrown away (the one right before a bump part is kept for context).
 */
class RecordingService : LifecycleService() {

    companion object {
        const val ACTION_START = "com.roadpulse.app.START"
        const val ACTION_STOP = "com.roadpulse.app.STOP"
        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, RecordingService::class.java).setAction(ACTION_START))
        }
        fun stop(ctx: Context) { ctx.startService(Intent(ctx, RecordingService::class.java).setAction(ACTION_STOP)) }
    }

    private class Seg(val name: String, val gps: BufferedWriter, val bumps: BufferedWriter) {
        var startEpoch = 0L
        var bumpCount = 0
    }

    private val handler = Handler(Looper.getMainLooper())
    private fun batteryPercent(): Int =
        (getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager)
            ?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 } ?: -1

    private var cur: Seg? = null
    private var recording: Recording? = null
    private var stopping = false
    private var rollover = false
    private var finished = false
    private var segIndex = 0
    private var segTicks = 0
    private var segLenSec = 120
    private lateinit var recordingDir: File
    private var session = ""
    private var keptParts = 0
    private var detector = BumpDetector(VehicleType.CAR)
    private var pendingUnflagged: LocalTrip? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var lastFixLine: String? = null
    private var lastLocation: Location? = null
    private var lastFixElapsed = 0L
    private var lastSpeedMs = 0f

    private val sm by lazy { getSystemService(SensorManager::class.java) }
    private val gravity = FloatArray(3)
    private var rotatingUntilNs = 0L

    // dead reckoning: keeps the track going for up to 30 s when the satellites drop out (tunnel, flyover, tall buildings)
    private var dr = DeadReckoner()
    private val drGrav = FloatArray(3)
    private var haveGrav = false

    // ------------------------------------------------------------------ lifecycle
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) stopSession() else startSession()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (RecState.recording && !finished) cleanup()
        super.onDestroy()
    }

    private fun startSession() {
        if (RecState.recording) return
        if (!Session.loggedIn || !Session.consentOk || tripOwner(Session.token) == null) {
            stopSelf()
            return
        }
        recordingDir = tripsDir(this)
        val v = VehicleType.fromId(Prefs.vehicle)
        RecState.reset(v)
        Notifs.channels(this)
        val n = Notifs.recording(this, "Starting…")
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(Notifs.ID_REC, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else if (Build.VERSION.SDK_INT == 29) {
                startForeground(Notifs.ID_REC, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else startForeground(Notifs.ID_REC, n)
        } catch (e: Exception) {
            RecState.error = "Could not start recording: ${e.message}"
            stopSelf(); return
        }
        RecState.batteryStart = batteryPercent()
        RecState.batteryNow = RecState.batteryStart
        RecState.recording = true            // from now on the screen stops using the camera; this service owns it
        detector = BumpDetector(v)
        dr = DeadReckoner(); haveGrav = false
        gravity.fill(0f)
        rotatingUntilNs = 0L
        segLenSec = Prefs.segmentMinutes.coerceIn(1, 10) * 60
        stopping = false; rollover = false; finished = false; segIndex = 0; keptParts = 0
        session = "trip_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "roadpulse:rec")
            .apply { acquire(12 * 3600 * 1000L) }
        startLocation(); startSensors()
        handler.postDelayed(tick, 1000)
        CameraController.bind(this, this) { startSegment() }
    }

    private fun stopSession() {
        if (!RecState.recording) { stopSelf(); return }
        if (stopping) return
        stopping = true
        val r = recording
        if (r != null) r.stop() else finishSession()
        handler.postDelayed({ if (!finished) finishSession() }, 8000)      // safety net if the camera never reports back
    }

    private fun finishSession() {
        if (finished) return
        finished = true
        cleanup()
        pendingUnflagged?.takeUnless { it.protectionFile.exists() }?.delete(); pendingUnflagged = null                   // loop mode: unflagged tail is dropped
        val kept = keptParts
        RecState.recording = false                                             // after unbind: the screen may take the camera back
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        if (kept > 0) Notifs.result(this, 2001, "Trip saved",
            if (Prefs.autoUpload) "$kept part(s) will upload ${if (Prefs.wifiOnly) "on Wi-Fi" else "automatically"}." else "Open RoadPulse > Upload to send it.")
        Bus.changed()
    }

    private fun cleanup() {
        handler.removeCallbacksAndMessages(null)
        stopLocation(); stopSensors()
        try { cur?.gps?.close(); cur?.bumps?.close() } catch (_: Exception) { }
        cur = null
        CameraController.unbind()
        try { wakeLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) { }
    }

    // ------------------------------------------------------------------ one-second clock, notification, part rollover
    private val tick = object : Runnable {
        override fun run() {
            if (!RecState.recording || finished) return
            if (!Session.consentOk || tripOwner(Session.token) != recordingDir.name) { stopSession(); return }
            if (RecState.elapsedSec % 10L == 0L) RecState.batteryNow = batteryPercent()
            RecState.elapsedSec++; segTicks++
            RecState.calibrationPct = detector.calibrationPercent
            RecState.calibrated = detector.calibrated
            emitDeadReckoning()
            if (segIndex == 0 && RecState.elapsedSec > 12) {              // the camera never started
                RecState.error = RecState.error ?: "The camera did not start."
                stopSession(); return
            }
            if (segTicks >= segLenSec && !rollover && !stopping && recording != null) { rollover = true; recording?.stop() }
            if (RecState.elapsedSec % 5L == 0L) {
                getSystemService(NotificationManager::class.java).notify(Notifs.ID_REC,
                    Notifs.recording(this@RecordingService, "${Fmt.duration(RecState.elapsedSec)} · ${RecState.bumps} bumps · ${RecState.fixes} GPS fixes" + if (RecState.drActive) " · GPS weak, estimating" else ""))
            }
            handler.postDelayed(this, 1000)
        }
    }

    // ------------------------------------------------------------------ parts
    private fun startSegment() {
        if (finished || stopping) return
        if (recordingDir.usableSpace < 500L * 1024 * 1024) {
            RecState.error = "Recording stopped: phone storage is almost full."
            pendingUnflagged = null // Preserve the loop tail on a storage stop.
            finishSession()
            return
        }
        val vc = CameraController.videoCapture
        if (vc == null) { RecState.error = "Camera not ready."; finishSession(); return }
        segIndex++; RecState.part = segIndex; segTicks = 0
        val name = "${session}_p${"%02d".format(segIndex)}"
        val dir = recordingDir
        val gps = BufferedWriter(FileWriter(File(dir, "$name.csv"))).also { it.write("time,lat,lon,speed,accuracy,src\n") }
        val bw = BufferedWriter(FileWriter(File(dir, "$name.bumps.csv"))).also { it.write("time_ms,peak,sigma,speed_kmh,span_ms,wet\n") }
        lastFixLine?.let { gps.write(it) }                                    // the track starts at the last known position
        val seg = Seg(name, gps, bw)
        cur = seg
        val out = FileOutputOptions.Builder(File(dir, "$name.mp4")).apply { lastLocation?.let { setLocation(it) } }.build()
        recording = vc.output.prepareRecording(this, out)                     // no audio: road video needs no sound
            .start(ContextCompat.getMainExecutor(this)) { ev ->
                when (ev) {
                    is VideoRecordEvent.Start -> seg.startEpoch = System.currentTimeMillis()
                    is VideoRecordEvent.Finalize -> onFinalize(seg, ev)
                    else -> {}
                }
            }
    }

    private fun onFinalize(seg: Seg, ev: VideoRecordEvent.Finalize) {
        recording = null
        try { seg.gps.close(); seg.bumps.close() } catch (_: Exception) { }
        cur = null
        val trip = LocalTrip(recordingDir, seg.name)
        val playable = trip.video.exists() && trip.video.length() > 50_000
        if (ev.hasError() && !playable) {
            trip.delete()
            if (RecState.error == null) RecState.error = "A recording part could not be saved."
        } else {
            val durS = (ev.recordingStats.recordedDurationNanos / 1_000_000_000L).toInt()
            val base = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(if (seg.startEpoch > 0) seg.startEpoch else System.currentTimeMillis()))
            val title = if (segIndex > 1) "Trip $base · part $segIndex" else "Trip $base"
            trip.writeMeta(TripMeta(seg.startEpoch, durS, RecState.vehicle.id, Prefs.vehicleName, "phone", title, seg.bumpCount))
            keep(trip, seg.bumpCount > 0)
        }
        Bus.changed()
        if (stopping) finishSession()
        else if (rollover) { rollover = false; startSegment() }
    }

    private fun keep(trip: LocalTrip, flagged: Boolean) {
        if (Prefs.dashcamMode) {
            if (flagged) queue(trip)
            trimDashcam()
            return
        }
        if (Prefs.loopMode) {
            if (!flagged) { pendingUnflagged?.takeUnless { it.protectionFile.exists() }?.delete(); pendingUnflagged = trip; return }
            pendingUnflagged?.let { queue(it) }; pendingUnflagged = null
        }
        queue(trip)
    }

    private fun trimDashcam() {
        val cap = Prefs.storageCapMb * 1024L * 1024
        val files = recordingDir.listFiles()?.groupBy { it.name.substringBefore('.') } ?: return
        val sizes = files.filter { (name, group) ->
            group.any { it.name == "$name.mp4" } && group.any { it.name == "$name.json" }
        }.mapValues { (_, group) -> group.sumOf { it.length() } }
        var total = sizes.values.sum()
        if (total <= cap) return

        val candidates = sizes.keys.map { LocalTrip(recordingDir, it) }
            .filter { it.name.startsWith("trip_") && it.name != cur?.name && !it.protectionFile.exists() }
            .map { it to it.meta() }
            .filter { (_, m) -> m.source == "phone" && m.startEpoch > 0 && m.bumps == 0 }
            .sortedBy { it.second.startEpoch }
        for ((trip, _) in candidates) {
            if (total <= cap) break
            // An unreadable state file also defaults to not_uploaded. Leave it alone.
            if (trip.stateFile.exists() && trip.state().status !in setOf("done", "error")) continue
            trip.delete()
            if (trip.video.exists()) break
            total -= sizes.getValue(trip.name)
        }
    }

    private fun queue(trip: LocalTrip) {
        keptParts++
        if (Prefs.autoUpload) Uploader.enqueue(this, trip)
    }

    // ------------------------------------------------------------------ GPS
    private val locCb = object : LocationCallback() {
        override fun onLocationResult(res: LocationResult) { for (l in res.locations) onFix(l) }
    }

    @SuppressLint("MissingPermission")      // the Record screen only starts this service after the permission screen succeeded
    private fun startLocation() {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L).setMinUpdateIntervalMillis(500L).build()
        fused.requestLocationUpdates(req, locCb, Looper.getMainLooper())
    }

    private fun stopLocation() { try { fused.removeLocationUpdates(locCb) } catch (_: Exception) { } }

    private fun onFix(l: Location) {
        val line = "${l.time},${l.latitude},${l.longitude},${l.speed},${l.accuracy},gps\n"
        dr.onFix(l.time, l.latitude, l.longitude, l.speed, if (l.hasBearing()) l.bearing else null, l.accuracy)
        RecState.drActive = false
        lastFixLine = line; lastLocation = l; lastSpeedMs = l.speed; lastFixElapsed = SystemClock.elapsedRealtime()
        try { cur?.gps?.let { it.write(line); it.flush() } } catch (_: Exception) { }
        RecState.fixes++; RecState.accuracyM = l.accuracy; RecState.speedKmh = l.speed * 3.6f
        RecState.lat = l.latitude; RecState.lon = l.longitude; RecState.speedMs = l.speed
    }

    // ------------------------------------------------------------------ motion sensor (bumps)
    private val sensorCb = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            var x = e.values[0]; var y = e.values[1]; var z = e.values[2]
            if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) {                 // no gravity-free sensor: remove gravity ourselves
                gravity[0] = 0.98f * gravity[0] + 0.02f * x; gravity[1] = 0.98f * gravity[1] + 0.02f * y; gravity[2] = 0.98f * gravity[2] + 0.02f * z
                x -= gravity[0]; y -= gravity[1]; z -= gravity[2]
            }
            if (e.timestamp < rotatingUntilNs) return
            val mag = verticalImpact(x, y, z, if (haveGrav) drGrav else gravity)
            val tMs = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - e.timestamp) / 1_000_000L
            val speed = if (SystemClock.elapsedRealtime() - lastFixElapsed > 3000) 0.0 else lastSpeedMs * 3.6
            detector.feed(tMs, mag, speed)?.let { onBump(it) }
        }
        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
    }

    private fun startSensors() {
        val s = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (s == null) { RecState.error = "This phone has no motion sensor: bump tagging is off."; return }
        sm.registerListener(sensorCb, s, SensorManager.SENSOR_DELAY_GAME, handler)
        startDeadReckoning()
    }

    private fun stopSensors() {
        try { sm.unregisterListener(sensorCb) } catch (_: Exception) { }
        try { sm.unregisterListener(drCb) } catch (_: Exception) { }
    }

    // ------------------------------------------------------------------ dead reckoning
    private val drCb = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            when (e.sensor.type) {
                Sensor.TYPE_GRAVITY -> { drGrav[0] = e.values[0]; drGrav[1] = e.values[1]; drGrav[2] = e.values[2]; haveGrav = true }
                Sensor.TYPE_ACCELEROMETER -> {                                    // only registered when the phone has no gravity sensor
                    for (i in 0..2) drGrav[i] = 0.9f * drGrav[i] + 0.1f * e.values[i]
                    haveGrav = true
                }
                Sensor.TYPE_GYROSCOPE -> {
                    // Suppress rapid phone handling without retaining raw gyroscope samples.
                    val v = e.values
                    if (v[0]*v[0] + v[1]*v[1] + v[2]*v[2] > 2.25f)
                        rotatingUntilNs = e.timestamp + 300_000_000L
                    if (haveGrav) dr.onGyro(System.currentTimeMillis(), e.values[0], e.values[1], e.values[2], drGrav[0], drGrav[1], drGrav[2])
                }
            }
        }
        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
    }

    private fun startDeadReckoning() {
        val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)              // no gyroscope: the gap simply stays a gap
        if (gyro != null) sm.registerListener(drCb, gyro, SensorManager.SENSOR_DELAY_GAME, handler)
        val grav = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (grav != null) sm.registerListener(drCb, grav, SensorManager.SENSOR_DELAY_GAME, handler)
    }

    /** Once a second: if the satellites are silent, write an estimated position marked src=dr (the server treats it as weak). */
    private fun emitDeadReckoning() {
        val f = dr.tick(System.currentTimeMillis())
        RecState.drActive = f != null
        if (f == null) return
        try { cur?.gps?.let { it.write("${f.timeMs},${f.lat},${f.lon},${f.speedMs},${f.accM},dr\n"); it.flush() } } catch (_: Exception) { }
    }

    private fun onBump(b: Bump) {
        try {
            cur?.let {
                it.bumps.write("${b.timeMs},${"%.2f".format(Locale.US, b.peak)},${"%.2f".format(Locale.US, b.sigma)},${"%.1f".format(Locale.US, b.speedKmh)},${b.spanMs},${if (RecState.wetRoad) 1 else 0}\n")
                it.bumps.flush(); it.bumpCount++
            }
        } catch (_: Exception) { }
        RecState.bumps++
    }
}
