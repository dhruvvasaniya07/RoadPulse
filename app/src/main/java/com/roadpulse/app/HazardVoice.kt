package com.roadpulse.app

import android.speech.tts.TextToSpeech
import android.media.AudioAttributes
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

@Composable
internal fun hazardVoice(enabled: Boolean, route: Any?, at: Double?): String {
    val context = LocalContext.current.applicationContext
    val announced = remember(route) { mutableSetOf<Double>() }
    if (!enabled) return "Voice off"
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var status by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(context) {
        val tts = TextToSpeech(context) { status = it }
        engine = tts
        onDispose { tts.stop(); tts.shutdown() }
    }
    val speech = engine
    val ready = remember(speech,status) {
        if (speech == null || status != TextToSpeech.SUCCESS) false else {
            speech.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            speech.setLanguage(Locale.ENGLISH) >= TextToSpeech.LANG_AVAILABLE
        }
    }
    LaunchedEffect(ready) {
        if (ready && speech!=null && at==null &&
            speech.speak("Pothole alerts on",TextToSpeech.QUEUE_FLUSH,null,"voice-enabled")==TextToSpeech.ERROR)
            status=TextToSpeech.ERROR
    }
    LaunchedEffect(ready,route,at) {
        if (ready && speech != null && at != null && at !in announced) {
            if (speech.speak("Possible pothole ahead",TextToSpeech.QUEUE_FLUSH,null,"hazard") == TextToSpeech.SUCCESS)
                announced.add(at)
            else status = TextToSpeech.ERROR
        }
    }
    return when {
        ready -> "Voice on"
        status == null -> "Starting…"
        else -> "No voice"
    }
}
