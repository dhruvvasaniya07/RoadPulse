package com.roadpulse.app

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object AppConfig {
    /** Fixed RoadPulse cloud endpoint for every installation. */
    const val DEFAULT_SERVER = "https://roadpulse-dhruv.indiasouthcentral.cloudapp.azure.com"
    val VERSION_LABEL = "v" + BuildConfig.VERSION_NAME
    /** Shown on the privacy notice. Put a real address your team reads before you give the app to other people. */
    val PRIVACY_CONTACT = BuildConfig.PRIVACY_CONTACT.ifBlank { "Contact pending (test build)" }
}

internal fun openCreateAccount(hasSignedIn: Boolean, username: String) = !hasSignedIn && username.isBlank()

/** Small settings store (SharedPreferences). */
object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(ctx: Context) {
        sp = ctx.applicationContext.getSharedPreferences("roadpulse", Context.MODE_PRIVATE)
        kotlin.concurrent.thread(name = "RoadPulse-cache") { clearAbandonedCopies(ctx.applicationContext) }
        if (!sp.contains("hasSignedIn") && (token.isNotBlank() || username.isNotBlank())) hasSignedIn = true
        if (!sp.contains("defaultsMigratedV2")) {
            // Preserve implicit old settings on update. Mark fresh installs too so they keep the new defaults.
            val edit = sp.edit()
            if (sp.all.isNotEmpty()) {
                if (!sp.contains("loopMode")) edit.putBoolean("loopMode", false)
                if (!sp.contains("segmentMinutes")) edit.putInt("segmentMinutes", 2)
            }
            edit.putBoolean("defaultsMigratedV2", true).apply()
        }
    }

    private fun str(k: String, d: String) = sp.getString(k, d) ?: d
    private fun put(k: String, v: String) = sp.edit().putString(k, v).apply()
    private fun bool(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun put(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()

    // Ignore legacy saved server addresses so app updates also use the cloud endpoint.
    val baseUrl: String get() = AppConfig.DEFAULT_SERVER
    var hasSignedIn: Boolean get() = bool("hasSignedIn", false); set(v) = put("hasSignedIn", v)
    var token: String get() = str("token", ""); set(v) = put("token", v)
    var username: String get() = str("username", ""); set(v) = put("username", v)
    var role: String get() = str("role", "user"); set(v) = put("role", v)
    var notice: String get() = str("notice", ""); set(v) = put("notice", v)
    var consentOk: Boolean get() = bool("consentOk", false); set(v) = put("consentOk", v)   // accepted the current privacy notice
    var vehicle: String get() = str("vehicle", VehicleType.CAR.id); set(v) = put("vehicle", v)
    var vehicleName: String get() = str("vehicleName", ""); set(v) = put("vehicleName", v)
    var segmentMinutes: Int get() = sp.getInt("segmentMinutes", 1); set(v) = sp.edit().putInt("segmentMinutes", v).apply()
    var loopMode: Boolean get() = bool("loopMode", true); set(v) = put("loopMode", v)
    var wifiOnly: Boolean get() = bool("wifiOnly", true); set(v) = put("wifiOnly", v)
    var autoUpload: Boolean get() = bool("autoUpload", true); set(v) = put("autoUpload", v)
    val dashcamMode: Boolean get() = true
    var storageCapMb: Int get() = sp.getInt("storageCapMb", 4096); set(v) = sp.edit().putInt("storageCapMb", v).apply()
    // Account-scoped opt-in. Never inherit the old pre-dashcam freeSpace flag.
    fun deleteUploaded(owner: String) = bool("deleteUploaded27_$owner", false)
    fun setDeleteUploaded(owner: String, enabled: Boolean) = put("deleteUploaded27_$owner", enabled)
    /** 0 = follow the phone, 1 = light, 2 = dark */
    var theme: Int get() = sp.getInt("theme", 0); set(v) = sp.edit().putInt("theme", v).apply()
}

/** Who is signed in. Compose reads these, so screens update when they change. */
object Session {
    var token by mutableStateOf("")
    var username by mutableStateOf("")
    var role by mutableStateOf("user")
    var consentOk by mutableStateOf(false)
    var consentVersion by mutableStateOf("")
    val loggedIn: Boolean get() = token.isNotEmpty()
    val isAdmin: Boolean get() = role == "admin"

    fun load() { token = Prefs.token; username = Prefs.username; role = Prefs.role; consentVersion = Prefs.notice; consentOk = Prefs.consentOk && consentVersion == NOTICE }
    const val NOTICE = "2026-12-video-retention"
    fun setConsent(ok: Boolean, version: String) {
        consentVersion = version
        consentOk = ok && version == NOTICE
        Prefs.notice = version
        Prefs.consentOk = consentOk
    }
    fun signIn(t: String, u: String, r: String) {
        setConsent(false, "")
        Prefs.hasSignedIn = true
        Prefs.token = t; Prefs.username = u; Prefs.role = r
        token = t; username = u; role = r
    }
    fun signOut() { Prefs.token = ""; token = ""; setConsent(false, ""); username = ""; Prefs.username = ""; role = "user"; Prefs.role = "user" }
}

/** One counter the screens watch: it goes up whenever a recording or its upload state changes on disk. */
object Bus {
    var tick by mutableIntStateOf(0)
        private set
    private val main = Handler(Looper.getMainLooper())
    fun changed() { main.post { tick++ } }
}

object Fmt {
    fun duration(sec: Long): String { val s = sec.coerceAtLeast(0); return "%02d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) }
    fun minutes(sec: Long): String = if (sec < 60) "$sec s" else "${(sec + 30) / 60} min"
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> "%.2f GB".format(bytes / 1e9)
        bytes >= 1_000_000L -> "${bytes / 1_000_000} MB"
        else -> "${bytes / 1000} KB"
    }
    fun date(epochMs: Long): String = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(epochMs))
    fun dateShort(epochMs: Long): String = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(epochMs))
    fun dateTime(epochMs: Long): String = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(epochMs))
    fun ago(epochSec: Double): String {
        val d = (System.currentTimeMillis() / 1000.0 - epochSec).toLong().coerceAtLeast(0)
        return when { d < 60 -> "just now"; d < 3600 -> "${d / 60}m ago"; d < 86400 -> "${d / 3600}h ago"; else -> "${d / 86400}d ago" }
    }
    fun coord(lat: Double, lon: Double): String =
        "%.4f° %s, %.4f° %s".format(abs(lat), if (lat >= 0) "N" else "S", abs(lon), if (lon >= 0) "E" else "W")
}
