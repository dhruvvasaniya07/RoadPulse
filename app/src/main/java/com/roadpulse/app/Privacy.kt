package com.roadpulse.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Location good ±8 m", "Location estimated ±31 m", "Location approximate ±140 m" (see server gpsfix.py). */
fun locLabel(cls: String, radiusM: Double?): String {
    val name = when (cls) { "good" -> "Location good"; "estimated" -> "Location estimated"; else -> "Location approximate" }
    return if (radiusM != null && radiusM > 0) "$name ±${radiusM.toInt()} m" else name
}

/**
 * The privacy notice. Shown after sign-in until the user accepts the CURRENT version (the server decides which
 * version is current and this build must contain the matching notice).
 * Draft text: have your team / guide read it and adjust it to what you really do before real users install the app.
 */
@Composable
fun ConsentScreen() {
    val scope = rememberCoroutineScope()
    var agreed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }

    fun accept() {
        busy = true; msg = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    Api.acceptConsent()
                }
            } catch (e: Exception) { msg = friendlyError(e) } finally { busy = false }
        }
    }

    Column(
        Modifier.fillMaxSize().background(rp.background).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(48.dp); Spacer(Modifier.width(12.dp))
            Column {
                Txt("Before you start", RpT.titleMd)
                Txt("Privacy notice", RpT.bodySm, rp.onSurfaceVariant)
            }
        }
        Txt("RoadPulse records video, your location and phone motion while you drive. This is exactly what happens to them.", RpT.bodyMd, rp.onSurfaceVariant)

        NoticeCard("What is collected",
            "The app uses your username and checks GPS accuracy on the Record screen. Recordings include video, location, speed and motion events. Queued uploads can continue in the background. Map tiles are requested from OpenStreetMap.")
        NoticeCard("What the server does",
            "It looks for potholes in the video. It attempts to obscure faces and plates in snapshots, but may miss them.")
        NoticeCard("What is kept",
            "The server keeps a copy of each successfully analysed upload without audio. It also keeps your trip list and the position, time and processed snapshot of each pothole. These stay until you delete the trip or your account.")
        NoticeCard("Who can see it",
            "You and project admins can access your saved videos. Faces and plates may be visible in the saved video. Other users see pothole pins on the community map. Project admins can review accounts, upload progress, trips and saved snapshots. Only an admin uploading their own clip can preview sampled frames during analysis.")
        NoticeCard("Your control",
            "You can delete a single trip, or your whole account with everything attached to it, at any time: Trips tab, Delete my account and data.")
        NoticeCard("Please",
            "Mount the phone and do not touch it while driving. Do not point the camera at private places on purpose.")
        Txt("Questions or requests: ${AppConfig.PRIVACY_CONTACT}", RpT.labelSm, rp.onSurfaceVariant)

        if (msg != null) Banner(msg!!, rp.errorContainer, rp.onErrorContainer, R.drawable.ic_error, "Could not save your choice")
        CheckRow("I have read this and I agree", agreed, enabled = !busy) { agreed = it }
        PillButton("Agree and continue", { accept() }, Modifier.fillMaxWidth(), icon = R.drawable.ic_verified_user,
            container = rp.secondary, content = rp.onSecondary, enabled = agreed, busy = busy)
        if (!busy) TextAction("Decline and sign out", { Session.signOut() }, Modifier.align(Alignment.CenterHorizontally), color = rp.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun NoticeCard(title: String, body: String) {
    Card1(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Txt(title, RpT.titleSm)
            Txt(body, RpT.bodyMd, rp.onSurfaceVariant)
        }
    }
}

/** "Delete my account and data" with a confirmation. Sits in the account card on the Trips tab. */
@Composable
fun PrivacyActions() {
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }

    TextAction("Delete my account and data", { ask = true }, icon = R.drawable.ic_delete, color = rp.error)
    if (msg != null) Txt(msg!!, RpT.bodySm, rp.error)
    if (ask) AlertDialog(
        onDismissRequest = { if (!busy) ask = false }, containerColor = rp.surfaceHigh, shape = RpShape.dialog,
        title = { Txt("Delete everything?", RpT.headlineSm) },
        text = {
            Txt("Your account, all your trips, archived videos, every pothole you reported and their pictures are erased from the server and disappear from the community map. This cannot be undone. Recordings still waiting on this phone are not touched.",
                RpT.bodyMd, rp.onSurfaceVariant)
        },
        confirmButton = {
            TextButton(onClick = {
                busy = true; msg = null
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { Api.deleteAccount() }
                        ask = false; Session.signOut()
                    } catch (e: Exception) { ask = false; msg = friendlyError(e) } finally { busy = false }
                }
            }, enabled = !busy) { Text(if (busy) "Deleting…" else "Delete", color = rp.error) }
        },
        dismissButton = { TextButton(onClick = { ask = false }, enabled = !busy) { Text("Cancel", color = rp.onSurfaceVariant) } },
    )
}
