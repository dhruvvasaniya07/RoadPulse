package com.roadpulse.app

import android.content.Context
import org.json.JSONObject
import java.io.File

// Only for local partitioning. The server verifies the signature on every request.
fun tripOwner(token: String): String? = runCatching {
    val payload = java.util.Base64.getUrlDecoder().decode(token.substringBefore('.'))
    "user_" + String(payload, Charsets.UTF_8).substringBefore(':').toLong()
}.getOrNull()

fun tripsDir(ctx: Context, owner: String = tripOwner(Session.token) ?: "offline"): File =
    File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "trips/$owner").apply { mkdirs() }

data class TripMeta(val startEpoch: Long, val durationS: Int, val vehicle: String, val vehicleName: String,
                    val source: String, val title: String, val bumps: Int)

/** status: not_uploaded | queued | uploading | analysing | done | error */
data class TripState(val status: String = "not_uploaded", val progress: Float = 0f, val jobId: String = "",
                     val found: Int = 0, val potholes: Int = 0, val error: String = "", val tripId: Int = 0)

/**
 * One recording on the phone. Files sharing the same name:
 *   name.mp4        the video (no audio)
 *   name.csv        GPS fixes, one per second (time = epoch ms)     [dashcam imports may use .gpx / .nmea instead]
 *   name.bumps.csv  bumps felt by the phone's motion sensor
 *   name.json       what the recording is (start moment, vehicle, duration ...)
 *   name.state.json what happened to it since (queued, uploading, analysing, done ...)
 */
class LocalTrip(val dir: File, val name: String) {
    val video get() = File(dir, "$name.mp4")
    val bumps get() = File(dir, "$name.bumps.csv")
    val metaFile get() = File(dir, "$name.json")
    val stateFile get() = File(dir, "$name.state.json")

    fun gpsFile(): File? = listOf("csv", "gpx", "nmea", "txt", "log", "kml").map { File(dir, "$name.$it") }
        .firstOrNull { it.exists() && it.length() > 0 }

    fun meta(): TripMeta = try {
        val j = JSONObject(metaFile.readText())
        TripMeta(j.optLong("start_epoch", 0L), j.optInt("duration_s"), j.optString("vehicle", "car"), j.optString("vehicle_name"),
            j.optString("source", "phone"), j.optString("title", name), j.optInt("bumps"))
    } catch (e: Exception) { TripMeta(0, 0, "car", "", "phone", name, 0) }

    fun writeMeta(m: TripMeta) {
        metaFile.writeText(JSONObject().put("start_epoch", m.startEpoch).put("duration_s", m.durationS).put("vehicle", m.vehicle)
            .put("vehicle_name", m.vehicleName).put("source", m.source).put("title", m.title).put("bumps", m.bumps).toString())
    }

    fun state(): TripState = try {
        val j = JSONObject(stateFile.readText())
        TripState(j.optString("status", "not_uploaded"), j.optDouble("progress", 0.0).toFloat(), j.optString("job_id"),
            j.optInt("found"), j.optInt("potholes"), j.optString("error"), j.optInt("trip_id"))
    } catch (e: Exception) { TripState() }

    fun saveState(s: TripState) {
        stateFile.writeText(JSONObject().put("status", s.status).put("progress", s.progress.toDouble()).put("job_id", s.jobId)
            .put("found", s.found).put("potholes", s.potholes).put("error", s.error).put("trip_id", s.tripId).toString())
        Bus.changed()
    }

    val sizeBytes: Long get() = video.length()

    fun delete() {
        dir.listFiles { f -> f.name.startsWith("$name.") }?.forEach { it.delete() }
        Bus.changed()
    }
}

/** Finished recordings (video + info file exist), newest first. A recording still being written has no info file yet. */
fun localTrips(ctx: Context): List<LocalTrip> {
    val dir = tripsDir(ctx)
    return (dir.listFiles { f -> f.extension == "mp4" } ?: emptyArray())
        .map { LocalTrip(dir, it.nameWithoutExtension) }
        .filter { it.metaFile.exists() }
        .sortedByDescending { it.name }
}
