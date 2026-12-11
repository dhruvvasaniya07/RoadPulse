package com.roadpulse.app

import android.content.Context
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCaseGroup
import androidx.camera.effects.OverlayEffect
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executor

/**
 * The one place that owns the camera. Idle (Record screen open): bound to the Activity so the driver sees a
 * live preview. Recording: the foreground service binds it to ITSELF, so it keeps running with the screen off.
 * Either way a dashcam-style stamp (time, GPS position, speed) is burned into the recorded video only.
 */
object CameraController {
    @Volatile var videoCapture: VideoCapture<Recorder>? = null
        private set
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var overlayThread: HandlerThread? = null
    private var viewRef: PreviewView? = null
    private val direct = Executor { it.run() }

    /** The picture on screen. Pass null when the screen is gone: a dummy surface keeps the camera session healthy. */
    fun attach(view: PreviewView?) {
        viewRef = view
        val p = preview ?: return
        if (view != null) p.setSurfaceProvider(view.surfaceProvider) else p.setSurfaceProvider(direct, ::dummySurface)
    }

    private fun dummySurface(req: SurfaceRequest) {
        val tex = SurfaceTexture(0)
        tex.setDefaultBufferSize(req.resolution.width, req.resolution.height)
        val s = Surface(tex)
        req.provideSurface(s, direct) { s.release(); tex.release() }
    }

    fun bind(ctx: Context, owner: LifecycleOwner, onBound: (() -> Unit)? = null) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val pv = Preview.Builder().build()
                val recorder = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                    .build()
                val vc = VideoCapture.withOutput(recorder)

                overlayThread?.quitSafely()
                val thread = HandlerThread("rp-overlay").apply { start() }
                overlayThread = thread
                val fx = OverlayEffect(CameraEffect.VIDEO_CAPTURE, 0, Handler(thread.looper)) { it.printStackTrace() }
                val paint = Paint().apply { color = AColor.WHITE; isAntiAlias = true; setShadowLayer(4f, 2f, 2f, AColor.BLACK) }
                fx.setOnDrawListener { frame ->
                    val c = frame.overlayCanvas
                    c.drawColor(AColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    paint.textSize = frame.size.width / 28f
                    c.drawText(RecState.stampText(), 24f, frame.size.height - 24f, paint)
                    true
                }
                val group = UseCaseGroup.Builder().addUseCase(pv).addUseCase(vc).addEffect(fx).build()
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, group)
                preview = pv
                videoCapture = vc
                attach(viewRef)
                onBound?.invoke()
            } catch (e: Exception) {
                RecState.error = "Camera problem: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    fun unbind() {
        try { provider?.unbindAll() } catch (_: Exception) { }
        videoCapture = null
        preview = null
        overlayThread?.quitSafely(); overlayThread = null
    }
}
