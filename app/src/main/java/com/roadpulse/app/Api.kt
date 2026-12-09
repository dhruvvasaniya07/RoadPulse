package com.roadpulse.app

import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Everything the phone says to the RoadPulse server lives here. Call these from a background Thread. */
object Api {
    var baseUrl = "http://10.0.2.2:8000"   // 10.0.2.2 = your PC, seen from the emulator. Real phone: type your PC's IP on the login screen.
    var token = ""

    data class Trip(val id: Int, val title: String, val potholes: Int, val km: Double, val created: Double)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.MINUTES)     // big videos take a while on slow Wi-Fi
        .readTimeout(2, TimeUnit.MINUTES)
        .build()

    private fun fail(r: Response): Nothing {
        val txt = r.body?.string().orEmpty()
        val msg = try { JSONObject(txt).getString("detail") } catch (e: Exception) { "Server error (HTTP ${r.code})" }
        throw Exception(msg)
    }

    private fun get(path: String): String {
        val req = Request.Builder().url("$baseUrl$path").header("Authorization", "Bearer $token").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) fail(r)
            return r.body!!.string()
        }
    }

    fun login(user: String, pass: String) {
        val body = FormBody.Builder().add("username", user.trim()).add("password", pass).build()
        client.newCall(Request.Builder().url("$baseUrl/api/login").post(body).build()).execute().use { r ->
            if (!r.isSuccessful) fail(r)
            token = JSONObject(r.body!!.string()).getString("token")
        }
    }

    fun register(user: String, pass: String) {
        val body = FormBody.Builder().add("username", user.trim()).add("password", pass).build()
        client.newCall(Request.Builder().url("$baseUrl/api/register").post(body).build()).execute().use { r ->
            if (!r.isSuccessful) fail(r)
        }
    }

    /** Sends video + GPS file. Returns the server's job id. */
    fun upload(video: File): String {
        val base = video.nameWithoutExtension
        val gps = File(video.parentFile, "$base.csv")
        val meta = File(video.parentFile, "$base.json")
        val startEpoch = if (meta.exists()) JSONObject(meta.readText()).optLong("start_epoch", 0L) else 0L
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("title", base)
            .addFormDataPart("start_epoch", if (startEpoch > 0) startEpoch.toString() else "")
            .addFormDataPart("video", video.name, video.asRequestBody("video/mp4".toMediaType()))
            .addFormDataPart("gps", gps.name, gps.asRequestBody("text/csv".toMediaType()))
            .build()
        val req = Request.Builder().url("$baseUrl/api/trips").header("Authorization", "Bearer $token").post(body).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) fail(r)
            return JSONObject(r.body!!.string()).getString("job_id")
        }
    }

    fun jobStatus(jobId: String): JSONObject = JSONObject(get("/api/jobs/$jobId"))

    fun trips(): List<Trip> {
        val arr = JSONArray(get("/api/trips"))
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Trip(o.getInt("id"), o.optString("title"), o.getInt("potholes"), o.optDouble("km", 0.0), o.getDouble("created_at"))
        }
    }
}
