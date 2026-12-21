package com.roadpulse.app

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.FormBody

class ApiException(val code: Int, message: String) : Exception(message)

/** Turns any network failure into a sentence a driver can understand. */
fun friendlyError(e: Throwable): String = when (e) {
    is ApiException -> e.message ?: "Server error"
    is UnknownHostException -> "Can't find the server. Check the address and your internet connection."
    is SocketTimeoutException -> "The server took too long to answer."
    is ConnectException -> "Can't reach the server. Is it running, and are you on the right network?"
    is IOException -> "Connection problem: ${e.message ?: "network error"}"
    else -> e.message ?: e.javaClass.simpleName
}

/** All calls are blocking: run them inside withContext(Dispatchers.IO) or a worker. */
object Api {
    data class Trip(val id: Int, val title: String, val createdAt: Double, val km: Double, val potholes: Int, val durationS: Int,
                    val vehicle: String, val imuBumps: Int, val imuMatched: Int, val source: String, val username: String)
    data class Pothole(val n: Int, val lat: Double?, val lon: Double?, val videoTime: String, val localTime: String,
                       val confidence: Double, val source: String, val imuConfirmed: Boolean, val severity: Double?, val gpsQuality: String,
                       val locClass: String = "", val locRadiusM: Double? = null)
    data class TripDetail(val trip: Trip, val potholes: List<Pothole>)
    data class CommunityPoint(val lat: Double, val lon: Double, val confidence: Double, val reports: Int, val imu: Boolean, val severity: Double,
                           val confirmed: Boolean = false, val users: Int = 1, val radiusM: Double = 0.0, val locClass: String = "")
    data class Stats(val myTrips: Int, val myKm: Double, val myPotholes: Int, val kmWeek: Double, val potholesWeek: Int,
                     val commPotholes: Int, val commTrips: Int, val commUsers: Int, val commKm: Double)
    data class Job(val status: String, val progress: Double, val found: Int, val tripId: Int?, val potholes: Int?, val error: String)

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.MINUTES)      // big videos on slow Wi-Fi
        .readTimeout(5, TimeUnit.MINUTES)
        .build()
    private val quick = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS).writeTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()

    private fun url(path: String) = Prefs.baseUrl.trim().trimEnd('/') + path
    private fun authed(path: String) = Request.Builder().url(url(path)).header("Authorization", "Bearer ${Session.token}")

    private fun check(r: Response) {
        if (r.isSuccessful) return
        val txt = r.body?.string().orEmpty()
        val msg = if (r.code >= 500 || r.code == 422) "Request failed (HTTP ${r.code})" else try { JSONObject(txt).getString("detail") } catch (e: Exception) { "Server error (HTTP ${r.code})" }
        throw ApiException(r.code, msg)
    }

    private fun getJson(path: String, c: OkHttpClient = quick): String {
        c.newCall(authed(path).build()).execute().use { r -> check(r); return r.body!!.string() }
    }

    private fun JSONObject.dbl(k: String): Double? = if (isNull(k) || !has(k)) null else optDouble(k)

    // ---------------------------------------------------------------- account
    fun health(): Boolean = try {
        quick.newCall(Request.Builder().url(url("/api/health")).build()).execute().use { it.isSuccessful }
    } catch (e: Exception) { false }

    fun login(user: String, pass: String) {
        val body = FormBody.Builder().add("username", user.trim()).add("password", pass).build()
        quick.newCall(Request.Builder().url(url("/api/login")).post(body).build()).execute().use { r ->
            check(r)
            val j = JSONObject(r.body!!.string())
            Session.signIn(j.getString("token"), j.optString("username", user.trim()), j.optString("role", "user"))
            Session.setConsent(j.optBoolean("consent_ok", false), j.optString("consent_version", ""))
        }
    }

    /** Asks the server whether this user has accepted the CURRENT privacy notice (it changes when the notice text changes). */
    fun refreshMe() {
        val token = Session.token
        val j = JSONObject(getJson("/api/me"))
        if (Session.token != token) return
        Session.role = j.getString("role")
        Prefs.role = Session.role
        Session.setConsent(j.optBoolean("consent_ok", false), j.optString("consent_version", ""))
    }

    /** The user pressed "I agree" on the privacy notice. */
    fun acceptConsent() {
        refreshMe()
        if (Session.consentVersion != Session.NOTICE) throw ApiException(409, "Update RoadPulse to review the latest notice.")
        val body = FormBody.Builder().add("version", Session.NOTICE).build()
        quick.newCall(authed("/api/consent").post(body).build()).execute().use { check(it) }
        Session.setConsent(true, Session.consentVersion)
    }

    /** "Delete my data": the server erases the account, all trips, all detections and all snapshots. */
    fun deleteAccount() {
        quick.newCall(authed("/api/me").delete().build()).execute().use { check(it) }
    }

    fun register(user: String, pass: String) {
        val body = FormBody.Builder().add("username", user.trim()).add("password", pass).build()
        quick.newCall(Request.Builder().url(url("/api/register")).post(body).build()).execute().use { check(it) }
    }

    // ---------------------------------------------------------------- upload
    private class ProgressBody(val file: File, val type: MediaType, val onSent: (Long, Long) -> Unit) : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = file.length()
        override fun writeTo(sink: BufferedSink) {
            val total = file.length()
            file.inputStream().use { ins ->
                val buf = ByteArray(64 * 1024)
                var sent = 0L
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    sink.write(buf, 0, n)
                    sent += n
                    onSent(sent, total)
                }
            }
        }
    }

    /** Sends one recording. Returns the server's job id. onProgress gets 0..1 for the video part. */
    fun upload(t: LocalTrip, token: String, onProgress: (Float) -> Unit): String {
        val m = t.meta()
        val gps = t.gpsFile()
        val bumps = t.bumps
        val b = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("title", m.title)
            .addFormDataPart("start_epoch", if (m.startEpoch > 0) m.startEpoch.toString() else "")
            .addFormDataPart("vehicle", m.vehicle)
            .addFormDataPart("client_id", t.name)
            .addFormDataPart("source", m.source)
        if (bumps.exists() && bumps.length() > 40) b.addFormDataPart("imu_file", bumps.name, bumps.asRequestBody("text/csv".toMediaType()))
        if (gps != null) b.addFormDataPart("gps", gps.name, gps.asRequestBody("text/csv".toMediaType()))
        b.addFormDataPart("video", t.video.name, ProgressBody(t.video, "video/mp4".toMediaType()) { s, tot -> onProgress(s.toFloat() / tot) })
        val req = authed("/api/trips").header("Authorization", "Bearer $token").post(b.build()).build()
        client.newCall(req).execute().use { r -> check(r); return JSONObject(r.body!!.string()).getString("job_id") }
    }

    fun job(id: String, token: String): Job {
        val request = authed("/api/jobs/$id").header("Authorization", "Bearer $token").build()
        val j = quick.newCall(request).execute().use { check(it); JSONObject(it.body!!.string()) }
        return Job(j.optString("status"), j.optDouble("progress", 0.0), j.optInt("found"),
            if (j.isNull("trip_id")) null else j.optInt("trip_id"), if (j.isNull("potholes")) null else j.optInt("potholes"),
            if (j.isNull("error")) "" else "Analysis failed. Check the video and GPS data.")
    }

    // ---------------------------------------------------------------- read
    data class Account(val id: Int, val username: String, val role: String, val active: Boolean,
                       val created: Double, val consent: String?, val consentAt: Double?)

    private fun submitAccount(path: String, fields: FormBody.Builder, token: String) {
        val request = authed("/api/admin/users$path").header("Authorization", "Bearer $token")
            .post(fields.build()).build()
        quick.newCall(request).execute().use { check(it) }
    }

    fun createAccount(username: String, password: String, role: String, token: String) {
        submitAccount("", FormBody.Builder().add("username", username.trim())
            .add("password", password).add("role", role), token)
    }

    fun changeAccount(id: Int, action: String, password: String, currentPassword: String, token: String) {
        val form = FormBody.Builder().add("action", action)
        if (action == "reset_password") {
            form.add("password", password)
            if (currentPassword.isNotEmpty()) form.add("current_password", currentPassword)
        }
        submitAccount("/$id", form, token)
    }

    fun accounts(): List<Account> {
        val rows = JSONArray(getJson("/api/admin/users"))
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            Account(row.getInt("id"), row.getString("username"), row.getString("role"),
                row.getBoolean("active"), row.getDouble("created_at"),
                if (row.isNull("consent_version")) null else row.getString("consent_version"), row.dbl("consent_at"))
        }
    }

    data class Sample(val frame: Int, val seconds: Double, val boxes: Int, val confidence: Double,
                      val image: android.graphics.Bitmap)
    data class AdminJob(val id: String, val username: String, val state: String, val progress: Float,
                        val found: Int, val total: Int?, val tripId: Int?, val created: Double, val sample: Sample?)
    data class Live(val jobs: List<AdminJob>, val confidence: Double, val stride: Int, val cooldown: Double, val hits: Int)

    fun live(): Live {
        val feed = JSONObject(getJson("/api/admin/live"))
        val rows = feed.getJSONArray("jobs")
        val jobs = List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val frame = row.optJSONObject("preview")?.let { p ->
                val jpg = android.util.Base64.decode(p.getString("jpeg"), android.util.Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(jpg, 0, jpg.size)?.let {
                    Sample(p.getInt("frame"), p.getDouble("seconds"), p.getInt("boxes"), p.getDouble("confidence"), it)
                }
            }
            AdminJob(row.getString("id"), row.getString("username"), row.getString("status"),
                row.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f), row.optInt("found"),
                if (row.isNull("potholes")) null else row.getInt("potholes"),
                if (row.isNull("trip_id")) null else row.getInt("trip_id"), row.getDouble("created_at"), frame)
        }
        return Live(jobs, feed.getDouble("confidence"), feed.getInt("stride"), feed.getDouble("cooldown"), feed.getInt("min_hits"))
    }

    private fun trip(o: JSONObject) = Trip(o.getInt("id"), o.optString("title"), o.getDouble("created_at"), o.optDouble("km", 0.0),
        o.optInt("potholes"), o.optInt("duration_s"), o.optString("vehicle"), o.optInt("imu_bumps"), o.optInt("imu_matched"),
        o.optString("source"), o.optString("username"))

    fun trips(all: Boolean): List<Trip> {
        val arr = JSONArray(getJson(if (all) "/api/trips?scope=all" else "/api/trips"))
        return List(arr.length()) { trip(arr.getJSONObject(it)) }
    }

    fun tripDetail(id: Int): TripDetail {
        val o = JSONObject(getJson("/api/trips/$id"))
        val arr = o.getJSONArray("potholes_list")
        val ps = List(arr.length()) { i ->
            val p = arr.getJSONObject(i)
            Pothole(p.getInt("n"), p.dbl("lat"), p.dbl("lon"), p.optString("video_time"), p.optString("local_time"),
                p.optDouble("confidence"), p.optString("source"), p.optInt("imu_confirmed") == 1, p.dbl("severity"), p.optString("gps_quality"),
                p.optString("loc_class"), p.dbl("loc_radius_m"))
        }
        return TripDetail(trip(o), ps)
    }

    fun snapshot(tripId: Int, n: Int): ByteArray? = try {
        quick.newCall(authed("/api/trips/$tripId/snapshots/$n").build()).execute().use { r -> if (r.isSuccessful) r.body!!.bytes() else null }
    } catch (e: Exception) { null }

    fun deleteTrip(id: Int) {
        quick.newCall(authed("/api/trips/$id").delete().build()).execute().use { check(it) }
    }

    fun deleteDetection(id: Int, n: Int) {
        quick.newCall(authed("/api/admin/trips/$id/detections/$n").delete().build()).execute().use { check(it) }
    }

    fun deleteUser(id: Int, token: String) {
        val request = authed("/api/admin/users/$id").header("Authorization", "Bearer $token").delete().build()
        quick.newCall(request).execute().use { check(it) }
    }

    fun community(): List<CommunityPoint> {
        val arr = JSONArray(getJson("/api/community"))
        return List(arr.length()) { val o = arr.getJSONObject(it)
            CommunityPoint(o.getDouble("lat"), o.getDouble("lon"), o.optDouble("confidence"), o.optInt("reports", 1), o.optBoolean("imu"), o.optDouble("severity", 0.0),
                o.optBoolean("confirmed"), o.optInt("users", 1), o.optDouble("radius_m", 0.0), o.optString("loc_class")) }
    }

    fun stats(): Stats {
        val j = JSONObject(getJson("/api/stats"))
        val me = j.getJSONObject("me"); val c = j.getJSONObject("community")
        return Stats(me.optInt("trips"), me.optDouble("km"), me.optInt("potholes"), me.optDouble("km_week"), me.optInt("potholes_week"),
            c.optInt("potholes"), c.optInt("trips"), c.optInt("users"), c.optDouble("km"))
    }
}
