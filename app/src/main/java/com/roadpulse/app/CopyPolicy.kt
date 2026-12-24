package com.roadpulse.app

internal const val COPY_BITRATE = 3_500_000
internal const val FRAME_INTERVAL_US = 40_000L

internal data class CopySize(val width: Int, val height: Int)

internal fun copySize(width: Int, height: Int): CopySize? {
    require(width > 0 && height > 0)
    val scale = minOf(1280.0 / maxOf(width, height), 720.0 / minOf(width, height))
    if (scale >= 1) return null
    fun scaled(n: Int) = ((n * scale / 2 + 0.5).toInt() * 2).coerceAtLeast(2)
    return CopySize(scaled(width), scaled(height))
}

// Estimate from output duration, not input compression. Include mux overhead and sidecars.
internal fun spaceForCopy(durationUs: Long, sidecars: Long): Long {
    require(durationUs > 0 && sidecars >= 0)
    val seconds = 1 + (durationUs - 1) / 1_000_000
    val video = Math.multiplyExact(seconds, COPY_BITRATE.toLong() / 8)
    return Math.addExact(Math.addExact(video, video / 5), Math.addExact(sidecars, 8L shl 20))
}

// The end of the last encoded sample can be rounded to a frame boundary.
// Allow up to two 25 fps intervals, capped at 1% for short clips. Never let
// a long recording accumulate a proportional allowance for clock drift.
internal fun validTiming(sourceUs: Long, outputUs: Long): Boolean {
    if (sourceUs <= 0 || outputUs <= 0) return false
    val tolerance = (sourceUs / 100).coerceIn(1_000L, 2 * FRAME_INTERVAL_US)
    return kotlin.math.abs(sourceUs - outputUs) <= tolerance
}

internal fun codecRetry(code: Int, failedName: String?, attempt: Int) =
    attempt == 0 && !failedName.isNullOrBlank() && code in listOf(3002, 4001, 4002, 4003)
