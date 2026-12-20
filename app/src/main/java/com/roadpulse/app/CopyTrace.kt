package com.roadpulse.app

import android.media.MediaCodec
import android.media.MediaCodecList
import android.os.Build
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import androidx.media3.transformer.ExportException
import java.io.IOException
import java.util.UUID

internal enum class CopyStage(val failure: String) {
    READ("Cannot read the video's dimensions or timing. Check that it plays to the end."),
    PREPARE("Cannot update the recording status. Check internal storage."),
    CACHE("Cannot create a temporary file. Check internal storage and retry."),
    EXPORT("The phone could not process this video. Close other camera or video apps and retry."),
    VERIFY("The converted video has an invalid format. Nothing was uploaded."),
    ATTACH("Cannot copy recording details, GPS or sensor data. Check storage and retry.")
}

internal class CopyTrace {
    private val id = UUID.randomUUID().toString().take(8)
    var stage = CopyStage.READ
    fun log(detail: String) {
        Log.i("RoadPulseCopy", "id=$id stage=$stage $detail")
    }

    // Do not log paths, file names, original exception text, identifiers or media contents.
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun failure(error: Throwable): ShrinkFailure {
        val chain = generateSequence(error) { it.cause }.take(10).toList()
        val export = chain.filterIsInstance<ExportException>().firstOrNull()
        chain.forEach { cause ->
            val frames = cause.stackTrace.take(6).joinToString(" <- ") {
                it.className + "." + it.methodName + ":" + it.lineNumber
            }
            log("exception=" + cause.javaClass.name + " frames=" + frames)
            if (cause is MediaCodec.CodecException) log("codecDiagnostic=" + cause.diagnosticInfo +
                " recoverable=" + cause.isRecoverable + " transient=" + cause.isTransient)
            if (cause is ErrnoException) log("errno=" + cause.errno)
        }
        if (export != null) log("exportCode=" + export.errorCode + " " + export.errorCodeName +
            " codec=" + export.codecInfo?.name + " decoder=" + export.codecInfo?.isDecoder)
        if (error is ShrinkFailure) return error
        val message = when {
            chain.any { it is LinkageError || it is ReflectiveOperationException } ->
                "A video component could not load. Report this app build and the diagnostic code."
            chain.any { (it is ErrnoException && it.errno == OsConstants.ENOSPC) ||
                (it is IOException && it.message?.contains("ENOSPC") == true) } ->
                "Storage filled up while making the upload copy. Free internal space and retry."
            else -> when (export?.errorCode) {
                3003 -> "No available decoder could open this video. Import a lower-resolution H.264 MP4."
                3001, 3002 -> "This phone could not decode the video. Close other video apps or try a lower-resolution MP4."
                4001, 4002, 4003 -> "The phone could not encode an H.264 copy. Close other camera or video apps and retry."
                5001 -> "The phone could not resize the video frames. Try again after restarting the phone."
                7002 -> "Video conversion stalled. Close other apps and retry."
                7001, 7003 -> "Cannot finish writing the MP4 copy. Check internal storage."
                1001 -> "The video converter encountered an internal error. Report the diagnostic code."
                in 2000..2008 -> "Cannot read the source or write the upload copy. Check the recording and internal storage."
                else -> stage.failure
            }
        }
        return ShrinkFailure(message + " (" + (export?.errorCode ?: stage.name) + " / " + id + ")", error)
    }

    fun codecs(mime: String, width: Int, height: Int, encoding: Boolean) {
        val role = if (encoding) "encoder" else "decoder"
        try {
            val matches = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
                it.isEncoder == encoding && it.supportedTypes.any { type -> type.equals(mime, true) }
            }
            log("$role count=" + matches.size + " mime=" + mime)
            for (codec in matches) {
                val hw = if (Build.VERSION.SDK_INT >= 29) codec.isHardwareAccelerated else null
                val supported = try {
                    val caps = codec.getCapabilitiesForType(mime).videoCapabilities
                    caps?.isSizeSupported(width, height)
                } catch (_: RuntimeException) { null }
                log("$role=" + codec.name + " hardware=" + hw + " sizeSupported=" + supported)
            }
        } catch (e: RuntimeException) { log("codecQuery=" + e.javaClass.name) }
    }
}
