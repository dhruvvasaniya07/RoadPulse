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
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

@Composable
internal fun Player(file: File, close: () -> Unit) {
    var failed by remember(file) { mutableStateOf(false) }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (failed) Text("Could not play this recording.", color = Color.White)
            else AndroidView(factory = { context ->
                VideoView(context).apply {
                    setMediaController(MediaController(context))
                    setOnErrorListener { _, _, _ -> failed = true; true }
                    setVideoURI(Uri.fromFile(file))
                    start()
                }
            }, onRelease = { it.stopPlayback() })
            TextAction("Close", close, Modifier.align(Alignment.TopEnd).padding(12.dp), color = Color.White)
        }
    }
}
