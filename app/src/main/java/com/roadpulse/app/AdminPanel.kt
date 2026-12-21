package com.roadpulse.app

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*

private enum class Panel { Overview, Users, Trips, Detections, Live }
private data class Inventory(val users: List<Api.Account>, val trips: List<Api.Trip>) {
    val byUser = trips.groupBy { it.username }
    val count = trips.sumOf { it.potholes }
}

internal fun adminError(error: Exception, token: String): String {
    if (error is CancellationException) throw error
    if (error is ApiException && error.code in listOf(401, 403) && token == Session.token) Session.signOut()
    return friendlyError(error)
}

@Composable
internal fun AdminPanel(onDriver: () -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = (ctx as LifecycleOwner).lifecycle
    val token = Session.token
    var tab by rememberSaveable { mutableStateOf(Panel.Overview) }
    var trip by rememberSaveable { mutableStateOf<Int?>(null) }
    var map by remember { mutableStateOf<MapRequest?>(null) }
    var data by remember { mutableStateOf<Inventory?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var query by rememberSaveable { mutableStateOf("") }
    var owner by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<AccountEditor?>(null) }
    val messages = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    editor?.let { edit ->
        AccountDialog(edit, { editor = null }) { message ->
            editor = null
            if (edit.account == null) query = ""
            refresh++
            scope.launch { messages.showSnackbar(message) }
        }
    }
    fun navigate(next: Panel, filter: String? = null) {
        query = ""
        owner = filter
        tab = next
    }
    val open: (Int) -> Unit = { trip = it }
    val bell: () -> Unit = {
        ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
    }
    val showLive = tab == Panel.Live
    LaunchedEffect(token, refresh, showLive) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            busy = true
            error = null
            try {
                withContext(Dispatchers.IO) { Api.refreshMe() }
                if (!Session.isAdmin || !Session.consentOk || token != Session.token) return@repeatOnLifecycle
                data = withContext(Dispatchers.IO) { Inventory(Api.accounts(), Api.trips(true)) }
            } catch (e: Exception) {
                error = adminError(e, token)
            } finally {
                busy = false
            }
        }
    }
    BackHandler(map != null || trip != null || tab != Panel.Overview) {
        when {
            map != null -> map = null
            trip != null -> trip = null
            else -> navigate(Panel.Overview)
        }
    }
    val state = key(tab, owner) { rememberLazyListState() }
    val connected = if (busy) null else error == null
    val request = map
    val detail = trip
    if (request != null) {
        MapScreen(request, connected, bell) { map = null }
        return
    }
    if (detail != null) {
        TripDetailScreen(detail, connected, bell, { trip = null; refresh++ }, { map = it }, adminReview = true)
        return
    }
    Column(Modifier.fillMaxSize().background(rp.background).safeDrawingPadding().imePadding()
        .padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Logo(36.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Txt("Admin panel", RpT.headlineSm)
                Txt(Session.username, RpT.labelMd, rp.onSurfaceVariant, maxLines = 1)
            }
            TextAction("Sign out", { Session.signOut() }, icon = R.drawable.ic_logout)
        }
        ChipRow {
            Panel.entries.forEach { page -> Chip(page.name, tab == page, { navigate(page) }) }
        }
        if (showLive) {
            LivePanel(open)
            return@Column
        }
        val current = data
        LazyColumn(state = state, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(if (tab == Panel.Overview) "RoadPulse on Azure" else owner ?: tab.name,
                        RpT.titleMd, modifier = Modifier.weight(1f), maxLines = 1)
                    if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = rp.secondary, strokeWidth = 2.dp)
                    else TextAction("Refresh", { refresh++ }, icon = R.drawable.ic_refresh)
                }
            }
            error?.let { message ->
                item { Banner(message, rp.errorContainer, rp.onErrorContainer, R.drawable.ic_error,
                    if (current == null) "Could not load server data" else "Showing earlier results") }
            }
            if (current == null) return@LazyColumn
            if (tab == Panel.Overview) {
                item {
                    Card1(Modifier.fillMaxWidth(), container = rp.primary, border = null) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Txt("%.1f km recorded".format(current.trips.sumOf { it.km }), RpT.headlineMd, rp.onPrimary)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                listOf(Panel.Users to current.users.size, Panel.Trips to current.trips.size,
                                    Panel.Detections to current.count).forEach { (page, total) ->
                                    Column(Modifier.clickable { navigate(page) }) {
                                        Txt(total.toString(), RpT.headlineSm, rp.onPrimary)
                                        Txt(page.name, RpT.labelMd, rp.onPrimary)
                                    }
                                }
                            }
                        }
                    }
                }
                item { PillButton("Watch live processing", { navigate(Panel.Live) }, Modifier.fillMaxWidth(), R.drawable.ic_videocam) }
                item {
                    OutlinePill("Community map", { map = MapRequest("Community map", null) },
                        Modifier.fillMaxWidth(), icon = R.drawable.ic_map)
                }
                item { Section("Recent trips") }
                if (current.trips.isEmpty()) item { Txt("No trips yet.", RpT.bodyMd) }
                items(current.trips.take(4), key = { it.id }) { t -> TripCard(t, true) { open(t.id) } }
            } else {
                if (tab == Panel.Users) item {
                    PillButton("Create account", { editor = AccountEditor(null) }, Modifier.fillMaxWidth(),
                        icon = R.drawable.ic_add_circle, enabled = !busy && error == null)
                }
                item { Field(if (tab == Panel.Users) "Find a username" else "Find a trip or username", query, { query = it }) }
                val term = query.trim()
                if (tab == Panel.Users) {
                    val users = current.users.filter { it.username.contains(term, ignoreCase = true) }
                    if (users.isEmpty()) item { Txt("No matching users.", RpT.bodyMd) }
                    items(users, key = { it.id }) { user ->
                        val records = current.byUser[user.username].orEmpty()
                        Card1(Modifier.fillMaxWidth()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Txt(user.username, RpT.titleMd, modifier = Modifier.weight(1f))
                                    Tag(if (user.active) user.role else "${user.role} · disabled", rp.surfaceHigh, rp.onSurfaceVariant)
                                }
                                Txt("${records.size} trips  ·  ${records.sumOf { it.potholes }} detections", RpT.bodyMd)
                                Txt("Account #${user.id}  ·  Joined ${Fmt.date((user.created * 1000).toLong())}", RpT.bodySm, rp.onSurfaceVariant)
                                Txt(user.consentAt?.let { "Consent ${user.consent.orEmpty()}  ·  ${Fmt.date((it * 1000).toLong())}" }
                                    ?: "No consent recorded", RpT.bodySm, rp.onSurfaceVariant)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextAction("View trips", { navigate(Panel.Trips, user.username) })
                                    OutlinePill("Manage", { editor = AccountEditor(user) }, enabled = !busy && error == null)
                                }
                            }
                        }
                    }
                } else {
                    if (owner != null) item { TextAction("Show all accounts", { owner = null }) }
                    val records = current.trips.filter { t ->
                        (owner == null || t.username == owner) && (tab == Panel.Trips || t.potholes > 0) &&
                            (t.title.contains(term, true) || t.username.contains(term, true))
                    }
                    if (records.isEmpty()) item { Txt("No matching ${tab.name.lowercase()}.", RpT.bodyMd) }
                    items(records, key = { it.id }) { t ->
                        if (tab == Panel.Trips) TripCard(t, true) { open(t.id) }
                        else DetectionGroup(t, refresh) { open(t.id) }
                    }
                }
            }
        }
        SnackbarHost(messages)
        OutlinePill("Driver mode", onDriver, Modifier.fillMaxWidth().padding(bottom = 8.dp), R.drawable.ic_directions_car)
    }
}

@Composable
private fun DetectionGroup(trip: Api.Trip, refresh: Int, open: () -> Unit) {
    val token = Session.token
    var rows by remember { mutableStateOf<List<Api.Pothole>?>(null) }
    var selected by remember { mutableStateOf<Api.Pothole?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(trip.id, refresh) {
        error = null
        try {
            rows = withContext(Dispatchers.IO) { Api.tripDetail(trip.id).potholes }
        } catch (e: Exception) {
            error = adminError(e, token)
        }
    }
    selected?.let { FullscreenImage(trip.id, it) { selected = null } }
    Card1(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt("${trip.username}  ·  ${trip.title}", RpT.titleMd)
            val detections = rows
            if (error != null) Txt(error.orEmpty(), RpT.bodySm, rp.error)
            else if (detections == null) Txt("Loading detections…", RpT.bodySm)
            detections.orEmpty().take(3).forEach { p ->
                Row(Modifier.fillMaxWidth().clickable { selected = p }, verticalAlignment = Alignment.CenterVertically) {
                    Snapshot(trip.id, p.n, Modifier.size(108.dp, 74.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Txt("#${p.n}  ·  ${p.videoTime}", RpT.titleSm)
                        Txt("%.1f%% confidence".format(p.confidence * 100), RpT.bodyMd, rp.secondary)
                        Txt(if (p.lat == null || p.lon == null) "No GPS" else Fmt.coord(p.lat, p.lon),
                            RpT.bodySm, rp.onSurfaceVariant)
                    }
                }
            }
            TextAction("View all ${trip.potholes} and map", open, icon = R.drawable.ic_arrow_forward)
        }
    }
}
