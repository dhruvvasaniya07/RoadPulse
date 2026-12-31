package com.roadpulse.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Live numbers of the trip being recorded. Written by RecordingService, read by the screens. */
object RecState {
    var recording by mutableStateOf(false)
    var elapsedSec by mutableLongStateOf(0)
    var fixes by mutableIntStateOf(0)
    var accuracyM by mutableFloatStateOf(-1f)          // -1 = no fix yet
    var speedKmh by mutableFloatStateOf(0f)
    var wetRoad by mutableStateOf(false)
    var batteryStart by mutableIntStateOf(-1)
    var batteryNow by mutableIntStateOf(-1)
    var bumps by mutableIntStateOf(0)
    var part by mutableIntStateOf(0)
    var calibrationPct by mutableIntStateOf(0)
    var calibrated by mutableStateOf(false)
    var vehicle by mutableStateOf(VehicleType.CAR)
    var error by mutableStateOf<String?>(null)
    var drActive by mutableStateOf(false)               // true while the position is being estimated (GPS silent)

    // read by the video overlay thread, so plain volatile fields
    @Volatile var lat: Double = Double.NaN
    @Volatile var lon: Double = Double.NaN
    @Volatile var speedMs: Float = 0f

    fun reset(v: VehicleType) {
        // Monsoon mode is shared with navigation until switched off or the app exits.
        batteryStart = -1
        batteryNow = -1
        elapsedSec = 0; fixes = 0; accuracyM = -1f; speedKmh = 0f; bumps = 0; part = 0
        calibrationPct = 0; calibrated = false; vehicle = v; error = null; drActive = false
        lat = Double.NaN; lon = Double.NaN; speedMs = 0f
    }

    /** Text burned into the video, like a dashcam: time, position, speed. */
    fun stampText(): String {
        val t = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return if (lat.isNaN()) "$t   GPS: searching"
        else "$t   %.5f, %.5f   %d km/h".format(Locale.US, lat, lon, (speedMs * 3.6f).toInt())
    }
}
