package com.roadpulse.app

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Vehicle types. The calibration window is how long the phone listens to a calm road to learn what "normal
 * vibration" is for THIS vehicle; minSpeed is the speed below which readings are ignored (engine idle and
 * hand-carrying the phone are not road bumps); sigma is how many standard deviations above that baseline a jolt
 * must be to count as a bump. Values are a starting point: tune them after real test drives.
 */
enum class VehicleType(val id: String, val label: String, val calibrationSec: Int, val minSpeedKmh: Double, val sigma: Double) {
    TWO_WHEELER("two_wheeler", "Two-wheeler", 60, 10.0, 3.0),
    AUTO("auto", "Auto-rickshaw", 60, 10.0, 3.0),
    CAR("car", "Car / SUV", 90, 10.0, 3.5),
    BUS_TRUCK("bus_truck", "Bus / Truck", 120, 15.0, 4.0);

    companion object {
        fun fromId(id: String?): VehicleType = entries.firstOrNull { it.id == id } ?: CAR
    }
}

data class Bump(val timeMs: Long, val peak: Double, val sigma: Double, val speedKmh: Double, val spanMs: Long = 0)

/**
 * Turns a stream of acceleration magnitudes (gravity already removed, m/s^2) into bump events.
 * Pure Kotlin on purpose: it has no Android dependency, so it can be unit-tested on a laptop.
 *
 * 1. Calibration: while the vehicle moves faster than minSpeed, learn the mean and spread of the vibration.
 *    Outliers (potholes during the calibration drive) are not allowed to pollute the baseline.
 * 2. Detection: a sample more than `sigma` standard deviations above the baseline AND above an absolute floor
 *    starts a 300 ms event window; the strongest sample in the window is reported. After an event the detector
 *    is silent for 1.5 s so one pothole is one bump.
 * 3. The baseline keeps adapting very slowly using normal samples only (road surface changes).
 */
class BumpDetector(val vehicle: VehicleType) {
    private var n = 0L
    private var mean = 0.0
    private var m2 = 0.0
    private var calibratedSec = 0.0
    private var lastMs = -1L

    var calibrated = false
        private set

    val calibrationPercent: Int get() = if (calibrated) 100 else ((calibratedSec / vehicle.calibrationSec) * 100).toInt().coerceIn(0, 99)
    val baselineMean: Double get() = mean
    val baselineStd: Double get() = std()

    private var windowStart = -1L
    private var bestMs = 0L
    private var lastStrongMs = 0L
    private var bestMag = 0.0
    private var bestSigma = 0.0
    private var bestSpeed = 0.0
    private var lockUntil = 0L

    private fun std(): Double = if (n < 2) 0.0 else max(sqrt(m2 / (n - 1)), MIN_STD)

    /** Feed one sample. Returns a Bump when an event window closes, otherwise null. */
    fun feed(timeMs: Long, magnitude: Double, speedKmh: Double): Bump? {
        val dt = if (lastMs < 0) 0.0 else ((timeMs - lastMs).coerceIn(0, 200)) / 1000.0
        lastMs = timeMs
        if (speedKmh < vehicle.minSpeedKmh) {            // too slow: ignore, and close any open window
            return closeIfDue(timeMs, force = true)
        }
        if (!calibrated) {
            val s = std()
            val outlier = n > 100 && magnitude > mean + 6 * s
            if (!outlier) welford(magnitude)
            calibratedSec += dt
            if (calibratedSec >= vehicle.calibrationSec && n > 200) calibrated = true
            return null
        }
        val s = std()
        val sigma = (magnitude - mean) / s
        val isBump = sigma >= vehicle.sigma && magnitude >= ABS_FLOOR && timeMs >= lockUntil
        if (isBump) {
            if (windowStart < 0) { windowStart = timeMs; bestMag = 0.0 }
            lastStrongMs = timeMs
            if (magnitude > bestMag) { bestMag = magnitude; bestMs = timeMs; bestSigma = sigma; bestSpeed = speedKmh }
        } else if (windowStart < 0) {
            adapt(magnitude)
        }
        return closeIfDue(timeMs, force = false)
    }

    private fun closeIfDue(timeMs: Long, force: Boolean): Bump? {
        if (windowStart < 0) return null
        if (!force && timeMs - windowStart < WINDOW_MS) return null
        val b = Bump(bestMs, bestMag, bestSigma, bestSpeed, (lastStrongMs - windowStart).coerceAtLeast(0))
        windowStart = -1
        lockUntil = timeMs + LOCK_MS
        return b
    }

    private fun welford(x: Double) {
        n++
        val d = x - mean
        mean += d / n
        m2 += d * (x - mean)
    }

    private fun adapt(x: Double) {                        // slow exponential update with normal samples only
        val a = ADAPT
        val d = x - mean
        mean += a * d
        val v = m2 / max(n - 1, 1)
        val nv = (1 - a) * (v + a * d * d)
        m2 = nv * max(n - 1, 1)
    }

    companion object {
        const val WINDOW_MS = 300L
        const val LOCK_MS = 1500L
        const val ABS_FLOOR = 2.0        // m/s^2: below this a "bump" is just noise, whatever the sigma says
        const val MIN_STD = 0.05
        const val ADAPT = 0.002
    }
}

// Project linear acceleration onto gravity to reject lateral braking and turning.
internal fun verticalImpact(x: Float, y: Float, z: Float, g: FloatArray): Double {
    val norm = sqrt((g[0]*g[0] + g[1]*g[1] + g[2]*g[2]).toDouble())
    if (norm !in 7.0..13.0) return sqrt((x*x + y*y + z*z).toDouble())
    return kotlin.math.abs(x*g[0] + y*g[1] + z*g[2]) / norm
}
