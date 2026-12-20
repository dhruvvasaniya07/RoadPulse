package com.roadpulse.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun decodeSnapshot(bytes: ByteArray, w: Int, h: Int): ImageBitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
    opts.inJustDecodeBounds = false
    opts.inSampleSize = 1
    while (opts.outWidth / opts.inSampleSize > w * 2 || opts.outHeight / opts.inSampleSize > h * 2) {
        opts.inSampleSize *= 2
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
}

@Composable
internal fun FullscreenImage(tripId: Int, p: Api.Pothole, close: () -> Unit) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            val w = constraints.maxWidth.coerceAtLeast(1)
            val h = constraints.maxHeight.coerceAtLeast(1)
            var image by remember { mutableStateOf<ImageBitmap?>(null) }
            var loading by remember { mutableStateOf(true) }
            LaunchedEffect(tripId, p.n, w, h) {
                image = withContext(Dispatchers.IO) {
                    runCatching { Api.snapshot(tripId, p.n)?.let { decodeSnapshot(it, w, h) } }.getOrNull()
                }
                loading = false
            }
            val bitmap = image
            if (bitmap == null) {
                Text(if (loading) "Loading…" else "Snapshot unavailable.", color = Color.White)
            } else {
                var zoom by remember { mutableFloatStateOf(1f) }
                var offset by remember { mutableStateOf(Offset.Zero) }
                val fit = minOf(w.toFloat() / bitmap.width, h.toFloat() / bitmap.height)
                Image(bitmap, "Pothole ${p.n}", Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            zoom = if (zoom > 1f) 1f else 2.5f
                            offset = Offset.Zero
                        })
                    }
                    .pointerInput(bitmap, w, h) {
                        detectTransformGestures { center, pan, factor, _ ->
                            val next = (zoom * factor).coerceIn(1f, 5f)
                            val focus = center - Offset(w / 2f, h / 2f)
                            val moved = focus + (offset - focus) * (next / zoom) + pan
                            val x = ((bitmap.width * fit * next - w) / 2).coerceAtLeast(0f)
                            val y = ((bitmap.height * fit * next - h) / 2).coerceAtLeast(0f)
                            offset = Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y))
                            zoom = next
                        }
                    }
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = offset.x
                        translationY = offset.y
                    }, contentScale = ContentScale.Fit)
            }
            val caption = listOfNotNull("Confidence ${(p.confidence * 100).toInt()}%",
                p.localTime.ifBlank { p.videoTime }.takeIf { it.isNotBlank() },
                if (p.lat != null && p.lon != null) Fmt.coord(p.lat, p.lon) else null)
            val label = Modifier.padding(12.dp).background(Color.Black.copy(alpha = 0.7f), RpShape.md)
            Text(caption.joinToString(" · "), label.align(Alignment.BottomCenter).padding(8.dp), color = Color.White)
            TextAction("Close", close, label.align(Alignment.TopEnd), color = Color.White)
        }
    }
}
