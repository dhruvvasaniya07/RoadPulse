package com.roadpulse.app

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.effect.GlEffect
import androidx.media3.effect.PassthroughShaderProgram
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.EncoderUtil
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import java.io.File
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val PREPARING_COPY = "Preparing upload copy"
internal class ShrinkFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

// A process owns one namespace. A restart can reclaim interrupted exports without racing other workers.
private val processId = UUID.randomUUID().toString()
private fun root(ctx: Context) = File(ctx.cacheDir, "roadpulse-upload-copies")

internal fun clearAbandonedCopies(ctx: Context) {
    root(ctx).listFiles()?.filter { it.name != processId }?.forEach { it.deleteRecursively() }
}

private data class Video(val width: Int, val height: Int, val durationUs: Long)

// Container duration can include a longer audio track. Use the video track's own end time.
private fun videoDurationUs(file: File, converted: Boolean, trace: CopyTrace): Long {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        trace.log("tracks=" + extractor.trackCount)
        if (converted && extractor.trackCount != 1) throw ShrinkFailure("The copy contains unexpected tracks. Nothing was uploaded.")
        val track = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            .first { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
        val mime = track.getString(MediaFormat.KEY_MIME)!!
        val width = track.getInteger(MediaFormat.KEY_WIDTH)
        val height = track.getInteger(MediaFormat.KEY_HEIGHT)
        val fps = try {
            if (track.containsKey(MediaFormat.KEY_FRAME_RATE)) track.getInteger(MediaFormat.KEY_FRAME_RATE).toString()
            else "unknown"
        } catch (_: ClassCastException) { track.getFloat(MediaFormat.KEY_FRAME_RATE).toString() }
        trace.log("mime=$mime coded=" + width + "x" + height + " fps=$fps")
        if (!converted) trace.codecs(mime, width, height, false)
        if (converted && mime != MimeTypes.VIDEO_H264) throw ShrinkFailure("The copy is not H.264. Nothing was uploaded.")
        return track.getLong(MediaFormat.KEY_DURATION)
    } finally {
        extractor.release()
    }
}

private fun inspect(file: File, trace: CopyTrace, converted: Boolean = false): Video {
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(file.absolutePath)
        val w = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
        val h = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
        val rotation = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0
        trace.log("dimensions=" + w + "x" + h + " rotation=$rotation bytes=" + file.length())
        require(w > 0 && h > 0)
        val duration = if (!converted && copySize(w, h) == null) {
            // Bypass must not require an extractor, encoder or temporary space.
            0L
        } else {
            videoDurationUs(file, converted, trace).also {
                trace.log("durationUs=$it")
                require(it > 0)
            }
        }
        return if (rotation % 180 == 0) Video(w, h, duration) else Video(h, w, duration)
    } finally {
        reader.release()
    }
}

// Keep original presentation timestamps. The stock approximate drop effect can retain 30 fps.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class FrameLimiter : PassthroughShaderProgram() {
    private var nextUs = Long.MIN_VALUE
    override fun queueInputFrame(provider: GlObjectsProvider, texture: GlTextureInfo, timeUs: Long) {
        if (timeUs >= nextUs) {
            nextUs = timeUs + FRAME_INTERVAL_US
            super.queueInputFrame(provider, texture, timeUs)
        } else {
            inputListener.onInputFrameProcessed(texture)
            inputListener.onReadyToAcceptInputFrame()
        }
    }

    override fun flush() {
        nextUs = Long.MIN_VALUE
        super.flush()
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private suspend fun convert(
    ctx: Context, source: File, output: File, width: Int, height: Int, durationUs: Long,
    trace: CopyTrace, rejected: ExportException.CodecInfo?, keepAllFrames: Boolean
) {
    val thread = HandlerThread("RoadPulse-export").apply { start() }
    try {
        withContext(Handler(thread.looper).asCoroutineDispatcher()) {
            val resize = Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)
            val effects = if (keepAllFrames) listOf(resize) else listOf(GlEffect { _, _ -> FrameLimiter() }, resize)
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source)))
                .setRemoveAudio(true).setEffects(Effects(emptyList(), effects)).build()
            // Some phones underreport software AVC limits. Let Media3 actually configure
            // the next decoder when the preferred hardware codec rejects a 4K source.
            val decoder = DefaultDecoderFactory.Builder(ctx)
                .setEnableDecoderFallback(true)
                .setListener { name, failures ->
                    failures.forEach { trace.failure(it) }
                    trace.log("selectedDecoder=$name previousFailures=" + failures.size)
                }
                .setMediaCodecSelector { mime, secure, tunneled ->
                    MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneled)
                        .filterNot { rejected?.isDecoder == true && it.name == rejected.name }
                }.build()
            val loader = DefaultAssetLoaderFactory(ctx, decoder, Clock.DEFAULT, null,
                DataSourceBitmapLoader.Builder(ctx).build())
            val encoder = DefaultEncoderFactory.Builder(ctx)
                .setVideoEncoderSelector { mime ->
                    val candidates = EncoderUtil.getSupportedEncoders(mime)
                        .filterNot { rejected?.isDecoder == false && it.name == rejected.name }
                        .sortedByDescending { EncoderUtil.isHardwareAccelerated(it, mime) }
                    trace.log("eligibleEncoders=" + candidates.joinToString { it.name })
                    ImmutableList.copyOf(candidates)
                }
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(COPY_BITRATE).build())
                .setEnableFallback(true).setEnableFormatFallback(false).build()
            val muxer = InAppMp4Muxer.Factory().setAttemptStreamableOutputEnabled(false)
            // On a timing retry, let the muxer derive the end from the full sequence.
            if (!keepAllFrames) muxer.setVideoDurationUs(durationUs)
            val transformer = Transformer.Builder(ctx).setLooper(thread.looper)
                .setAssetLoaderFactory(loader)
                .setMaxDelayBetweenMuxerSamplesMs(30_000L)
                .setMuxerFactory(muxer)
                .setEncoderFactory(encoder).setVideoMimeType(MimeTypes.VIDEO_H264).build()
            val handler = Handler(thread.looper)
            val progress = ProgressHolder()
            val poll = object : Runnable {
                override fun run() {
                    try {
                        val state = transformer.getProgress(progress)
                        trace.log("progressState=$state percent=" + progress.progress + " bytes=" + output.length())
                        handler.postDelayed(this, 5_000)
                    } catch (e: RuntimeException) { trace.log("progressQuery=" + e.javaClass.name) }
                }
            }
            try {
                suspendCancellableCoroutine<Unit> { continuation ->
                    transformer.addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, result: ExportResult) {
                            trace.log("completed encoder=" + result.videoEncoderName + " bitrate=" +
                                result.averageVideoBitrate + " frames=" + result.videoFrameCount)
                            continuation.resume(Unit)
                        }
                        override fun onError(composition: Composition, result: ExportResult, error: ExportException) {
                            continuation.resumeWithException(error)
                        }
                    })
                    transformer.start(item, output.absolutePath)
                    handler.post(poll)
                }
            } finally {
                handler.removeCallbacks(poll)
                transformer.cancel()
            }
        }
    } finally {
        thread.quitSafely()
    }
}

// Called on the worker's IO dispatcher. Keep network exceptions outside the conversion error handler.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal suspend fun uploadWithCopy(ctx: Context, trip: LocalTrip, preparing: () -> Unit, upload: (LocalTrip) -> String): String {
    val trace = CopyTrace()
    var temporary: File? = null
    try {
        val ready = try {
            trace.log("sdk=" + Build.VERSION.SDK_INT + " build=" + BuildConfig.BUILD_TYPE)
            val video = inspect(trip.video, trace)
            val size = copySize(video.width, video.height)
            if (size == null) {
                trace.log("bypass within bounds")
                trip
            } else {
                trace.stage = CopyStage.PREPARE
                preparing()
                val companions = listOfNotNull(trip.metaFile, trip.gpsFile(), trip.bumps.takeIf { it.exists() })
                val required = spaceForCopy(video.durationUs, companions.sumOf { it.length() })
                trace.stage = CopyStage.CACHE
                val free = ctx.cacheDir.usableSpace
                trace.log("freeBytes=$free estimatedRequiredBytes=$required")
                if (free < required) throw ShrinkFailure("Not enough internal storage. Free at least " +
                    ((required - free + 1_048_575) / 1_048_576) + " MiB and retry.")
                val dir = File(File(root(ctx), processId), UUID.randomUUID().toString())
                temporary = dir
                val created = dir.mkdirs()
                trace.log("cacheDirectoryCreated=$created writable=" + dir.canWrite())
                check(created && dir.canWrite())
                val copy = LocalTrip(dir, trip.name)
                val (width, height) = size
                trace.codecs(MimeTypes.VIDEO_H264, maxOf(width, height), minOf(width, height), true)
                var rejected: ExportException.CodecInfo? = null
                var keepAllFrames = false
                while (true) {
                    coroutineContext.ensureActive()
                    trace.stage = CopyStage.CACHE
                    val fileCreated = copy.video.createNewFile()
                    trace.log("cacheFileCreated=$fileCreated keepAllFrames=$keepAllFrames")
                    check(fileCreated)
                    trace.stage = CopyStage.EXPORT
                    val timeoutMs = (video.durationUs / 1000 * 5).coerceAtLeast(120_000)
                    trace.log("target=" + width + "x" + height + " timeoutMs=$timeoutMs")
                    try {
                        withTimeoutOrNull(timeoutMs) {
                            convert(ctx, trip.video, copy.video, width, height, video.durationUs, trace, rejected, keepAllFrames)
                        } ?: run {
                            trace.log("timeout")
                            throw ShrinkFailure("Video conversion timed out. Close other apps and retry.")
                        }
                    } catch (e: ExportException) {
                        if (!codecRetry(e.errorCode, e.codecInfo?.name, if (rejected == null) 0 else 1)) throw e
                        trace.failure(e)
                        rejected = e.codecInfo
                        trace.log("retry excluding codec=" + rejected?.name)
                        trace.stage = CopyStage.CACHE
                        if (copy.video.exists()) check(copy.video.delete())
                        continue
                    }
                    coroutineContext.ensureActive()
                    trace.stage = CopyStage.VERIFY
                    val result = inspect(copy.video, trace, converted = true)
                    if (result.width != width || result.height != height)
                        throw ShrinkFailure("The copy has the wrong size or orientation. Nothing was uploaded.")
                    val delta = result.durationUs - video.durationUs
                    trace.log("durationDeltaUs=$delta keepAllFrames=$keepAllFrames")
                    if (validTiming(video.durationUs, result.durationUs)) break
                    if (keepAllFrames) {
                        throw ShrinkFailure("The converted video still differs by ${kotlin.math.abs(delta) / 1000} ms. " +
                            "The original is safe. Try importing a 720p copy with the same timing.")
                    }
                    trace.log("retry preserving every frame")
                    keepAllFrames = true
                    check(copy.video.delete())
                }
                trace.stage = CopyStage.ATTACH
                for (source in companions) {
                    coroutineContext.ensureActive()
                    val dest = source.copyTo(File(dir, source.name))
                    check(dest.length() == source.length())
                }
                trace.log("ready attachments=" + companions.size)
                copy
            }
        } catch (e: CancellationException) {
            trace.log("cancelled")
            throw e
        } catch (e: LinkageError) {
            throw trace.failure(e)
        } catch (e: Exception) {
            throw trace.failure(e)
        }
        coroutineContext.ensureActive()
        return upload(ready)
    } finally {
        temporary?.let { trace.log("cacheRemoved=" + it.deleteRecursively()) }
    }
}
