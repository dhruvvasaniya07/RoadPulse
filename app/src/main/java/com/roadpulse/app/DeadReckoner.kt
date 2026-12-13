package com.roadpulse.app

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One estimated position made while the satellites were not available. */
data class DrFix(val timeMs: Long, val lat: Double, val lon: Double, val speedMs: Float, val accM: Float)

/**
 * Dead reckoning for short GPS gaps (tunnel, flyover, tall buildings).
 *
 * Idea: when the last satellite fix is 2.5 s old, keep moving the position forward using
 *   - the last known speed (held constant), and
 *   - the heading: the last GPS direction of travel, then turned by the gyroscope.
 * The gyroscope turn is measured around the *vertical* axis (found from the gravity vector), so it does not
 * matter how the phone is mounted (landscape, portrait, tilted on the dash).
 *
 * Honest limits: speed is not measured (a vehicle that brakes in the tunnel drifts ahead of the estimate) and
 * the gyroscope has a small bias, so the error grows with time. The reported accuracy grows with it, and the
 * app stops after [maxMs] (30 s). The server treats these fixes as weak: they never count as a satellite fix.
 *
 * No Android classes here, so it can be unit-tested on a normal JVM.
 */
class DeadReckoner(
    private val startAfterMs: Long = 2_500,       // GPS silent this long -> start emitting estimates
    private val maxMs: Long = 30_000,             // ... and give up after this long
    private val minSpeedMs: Float = 1.5f,         // below ~5 km/h the vehicle is standing: no estimate needed
) {
    private var haveFix = false
    private var fixLat = 0.0
    private var fixLon = 0.0
    private var fixAcc = 0f
    private var fixMs = 0L
    private var speed = 0f
    private var heading = 0.0            // radians, clockwise from north
    private var hasHeading = false
    private var prevLat = Double.NaN
    private var prevLon = Double.NaN

    private var estLat = 0.0
    private var estLon = 0.0
    private var lastTickMs = 0L
    private var travelled = 0.0          // metres since the last satellite fix
    private var headingAtTick = 0.0
    private var lastGyroMs = 0L

    val active: Boolean get() = haveFix && lastEmitMs > 0 && lastEmitMs >= fixMs
    private var lastEmitMs = 0L

    /** A real satellite fix arrived: it replaces the estimate. bearingDeg = direction of travel if the phone reports it. */
    fun onFix(timeMs: Long, lat: Double, lon: Double, speedMs: Float, bearingDeg: Float?, accM: Float) {
        if (bearingDeg != null && speedMs > 2f) {
            heading = Math.toRadians(bearingDeg.toDouble()); hasHeading = true
        } else if (!prevLat.isNaN()) {
            val moved = distanceM(prevLat, prevLon, lat, lon)
            if (moved > 4.0) { heading = bearingRad(prevLat, prevLon, lat, lon); hasHeading = true }
        }
        prevLat = lat; prevLon = lon
        haveFix = true; fixLat = lat; fixLon = lon; fixAcc = accM; fixMs = timeMs; speed = max(speedMs, 0f)
        estLat = lat; estLon = lon; lastTickMs = timeMs; travelled = 0.0; headingAtTick = heading
        lastEmitMs = 0L
    }

    /**
     * Gyroscope sample (rad/s, device axes) and the gravity vector (device axes; points "up" as Android reports it).
     * The turn rate around the vertical is the gyro vector projected on the gravity direction.
     */
    fun onGyro(timeMs: Long, wx: Float, wy: Float, wz: Float, gx: Float, gy: Float, gz: Float) {
        val dt = (timeMs - lastGyroMs) / 1000.0
        lastGyroMs = timeMs
        if (dt <= 0.0 || dt > 0.5) return                       // first sample, or a gap: do not integrate
        val g = sqrt((gx * gx + gy * gy + gz * gz).toDouble())
        if (g < 5.0) return                                     // no usable gravity vector
        val yawUp = (wx * gx + wy * gy + wz * gz) / g          // counter-clockwise (seen from above) is positive
        heading -= yawUp * dt                                  // a left turn decreases a clockwise-from-north heading
        heading = wrapPi(heading)
    }

    /** Call about once a second. Returns an estimate while the GPS is silent, otherwise null. */
    fun tick(nowMs: Long): DrFix? {
        if (!haveFix || !hasHeading) return null
        val dt = (nowMs - lastTickMs) / 1000.0
        if (dt <= 0.0) return null
        val hMid = headingAtTick + wrapPi(heading - headingAtTick) / 2.0     // average heading over this step
        if (speed >= minSpeedMs) {
            val d = speed * dt
            val north = d * cos(hMid)
            val east = d * sin(hMid)
            estLat += north / 111_320.0
            estLon += east / (111_320.0 * cos(Math.toRadians(estLat)))
            travelled += d
        }
        lastTickMs = nowMs
        headingAtTick = heading
        val silent = nowMs - fixMs
        if (silent < startAfterMs || silent > maxMs || speed < minSpeedMs) return null
        // Accuracy grows with time (speed may change) and quadratically with time for the heading error of a gyro that is
        // assumed to be off by up to 0.6 deg/s: position error ~ speed * bias * t^2 / 2.
        val ts = silent / 1000f
        val acc = fixAcc + 3f + 0.5f * ts + speed * 0.0105f * ts * ts / 2f
        lastEmitMs = nowMs
        return DrFix(nowMs, estLat, estLon, speed, min(acc, 80f))
    }

    private fun wrapPi(a: Double): Double {
        var x = a
        while (x > Math.PI) x -= 2 * Math.PI
        while (x < -Math.PI) x += 2 * Math.PI
        return x
    }

    companion object {
        fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dy = (lat2 - lat1) * 111_320.0
            val dx = (lon2 - lon1) * 111_320.0 * cos(Math.toRadians((lat1 + lat2) / 2))
            return hypot(dx, dy)
        }

        fun bearingRad(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dy = (lat2 - lat1) * 111_320.0
            val dx = (lon2 - lon1) * 111_320.0 * cos(Math.toRadians((lat1 + lat2) / 2))
            return atan2(dx, dy)                                   // clockwise from north
        }
    }
}
