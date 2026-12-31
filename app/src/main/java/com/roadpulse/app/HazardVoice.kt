package com.roadpulse.app

import android.speech.tts.TextToSpeech
import android.media.AudioAttributes
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

@Composable
internal fun hazardVoice(language: Int, route: Any?, at: Double?): String {
    val context = LocalContext.current.applicationContext
    val announced = remember(route) { mutableSetOf<Double>() }
    if (language == 0) return "Voice off"
    val (tag, label, startup, warning) = when(language) {
        2 -> listOf("hi-IN","हिन्दी","चेतावनी चालू है","आगे गड्ढा हो सकता है")
        3 -> listOf("gu-IN","ગુજરાતી","ચેતવણી ચાલુ છે","આગળ ખાડો હોઈ શકે છે")
        else -> listOf("en","English","Pothole alerts on","Possible pothole ahead")
    }
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var status by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(context) {
        val tts = TextToSpeech(context) { status = it }
        engine = tts
        onDispose { tts.stop(); tts.shutdown() }
    }
    val speech = engine
    val ready = remember(speech,status,language) {
        if (speech == null || status != TextToSpeech.SUCCESS) false else {
            speech.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            speech.stop()
            speech.setLanguage(Locale.forLanguageTag(tag)) >= TextToSpeech.LANG_AVAILABLE
        }
    }
    LaunchedEffect(ready,language) {
        if (ready && speech!=null && at==null &&
            speech.speak(startup,TextToSpeech.QUEUE_FLUSH,null,"voice-enabled")==TextToSpeech.ERROR)
            status=TextToSpeech.ERROR
    }
    LaunchedEffect(ready,language,route,at) {
        if (ready && speech != null && at != null && at !in announced) {
            if (speech.speak(warning,TextToSpeech.QUEUE_FLUSH,null,"hazard") == TextToSpeech.SUCCESS)
                announced.add(at)
            else status = TextToSpeech.ERROR
        }
    }
    return when {
        ready -> label
        status == null -> "Starting…"
        else -> "$label unavailable"
    }
}
