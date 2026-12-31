package com.roadpulse.app

import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File

// =====================================================================================================  TRIP DETAIL
private sealed interface DetailLoad {
    object Loading : DetailLoad
    class Ok(val d: Api.TripDetail) : DetailLoad
    class Err(val msg: String) : DetailLoad
}

@Composable
internal fun Snapshot(tripId: Int, n: Int, modifier: Modifier) {
    var bmp by remember(tripId, n) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(tripId, n) {
        bmp = withContext(Dispatchers.IO) {
            Api.snapshot(tripId, n)?.let { b ->
                BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap()
            }
        }
    }
    Box(modifier.clip(RpShape.md).background(rp.surfaceHigh), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Ic(R.drawable.ic_photo_camera, rp.outline)
    }
}

@Composable
fun TripDetailScreen(id: Int, serverOk: Boolean?, onBell: () -> Unit, onBack: () -> Unit, onMap: (MapRequest) -> Unit) {
    val scope = rememberCoroutineScope()
    var load by remember { mutableStateOf<DetailLoad>(DetailLoad.Loading) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(id, reload) {
        load = DetailLoad.Loading
        load = try { DetailLoad.Ok(withContext(Dispatchers.IO) { Api.tripDetail(id) }) } catch (e: Exception) {
            if (e is ApiException && e.code == 401) Session.signOut(); DetailLoad.Err(friendlyError(e)) }
    }

    Column(Modifier.fillMaxSize().background(rp.background)) {
        TopBar("Trip", serverOk, onBell, onBack)
        when (val l = load) {
            is DetailLoad.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = rp.secondary) }
            is DetailLoad.Err -> Column(Modifier.padding(16.dp)) {
                Banner(l.msg, rp.errorContainer, rp.onErrorContainer, R.drawable.ic_error, "Could not load this trip")
                Spacer(Modifier.height(12.dp)); PillButton("Try again", { reload++ }, icon = R.drawable.ic_refresh)
            }
            is DetailLoad.Ok -> {
                val t = l.d.trip
                val ps = l.d.potholes
                var selected by remember(t.id) { mutableStateOf<Api.Pothole?>(null) }
                selected?.let { FullscreenImage(t.id, it) { selected = null } }
                val pins = ps.filter { it.lat != null && it.lon != null }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Txt(t.title, RpT.headlineSm)
                            val who = if (Session.isAdmin && t.username.isNotBlank()) "Recorded by ${t.username} · " else ""
                            Txt(who + Fmt.dateTime((t.createdAt * 1000).toLong()) + if (t.vehicle.isNotBlank()) " · " + VehicleType.fromId(t.vehicle).label else "", RpT.bodySm, rp.onSurfaceVariant)
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Mini(Modifier.weight(1f), "Potholes", "${t.potholes}")
                            Mini(Modifier.weight(1f), "Distance", "%.1f km".format(t.km))
                            Mini(Modifier.weight(1f), "Duration", Fmt.minutes(t.durationS.toLong()))
                        }
                    }
                    if (l.d.analysis.isNotBlank()) item {
                        Txt(l.d.analysis, RpT.bodySm, rp.onSurfaceVariant)
                    }
                    if (t.imuBumps > 0) item {
                        Banner("The phone felt ${t.imuBumps} bumps; ${t.imuMatched} occurred near a camera detection.", rp.secondaryContainer, rp.onSecondaryContainer, R.drawable.ic_sensors)
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton("Show on map", {
                                onMap(MapRequest(t.title, pins.map { MapPt(it.lat!!, it.lon!!, if (it.imuConfirmed) 1 else 0, "Pothole ${it.n}", "Confidence ${(it.confidence * 100).toInt()}%") }))
                            }, icon = R.drawable.ic_map, enabled = pins.isNotEmpty(), height = 40.dp)
                            OutlinePill("Delete trip", { confirm = true }, color = rp.error, icon = R.drawable.ic_delete)
                        }
                    }
                    if (err != null) item { Banner(err!!, rp.errorContainer, rp.onErrorContainer, R.drawable.ic_error) }
                    if (l.d.impacts.isNotEmpty()) {
                        item {
                            Txt("Unverified impacts · ${l.d.impacts.size}", RpT.titleMd)
                            Txt("No camera match. Water may hide damage. Speed breakers and joints also cause bumps. These stay off the community map.", RpT.bodySm, rp.onSurfaceVariant)
                        }
                        items(l.d.impacts) { b ->
                            Card1(Modifier.fillMaxWidth(), shape = RpShape.xl, padding = 12.dp) {
                                if (b.hint.isNotBlank()) Txt(b.hint, RpT.bodySm, rp.onSurfaceVariant)
                                Txt("Bump at ${b.time} · ${b.peak} m/s² · ${b.speed} km/h", RpT.titleSm)
                                Txt(if (b.lat != null && b.lon != null) Fmt.coord(b.lat, b.lon) else "No reliable GPS", RpT.monoSm, rp.onSurfaceVariant)
                            }
                        }
                    }
                    item { Txt("Potholes", RpT.titleMd) }
                    if (ps.any { it.sizeBand.isNotBlank() }) item {
                        Txt("Experimental size estimate. Camera angle and distance affect the rating. Hazardous means review needed. Depth and danger are unknown.", RpT.bodySm, rp.onSurfaceVariant)
                    }
                    if (ps.isEmpty()) item { Txt("No camera detections. Hidden damage is still possible.", RpT.bodyMd, rp.onSurfaceVariant) }
                    items(ps, key = { it.n }) { p ->
                        Card1(Modifier.fillMaxWidth(), shape = RpShape.xl, padding = 12.dp) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Snapshot(t.id, p.n, Modifier.size(width = 112.dp, height = 84.dp).clickable { selected = p })
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Txt("Pothole ${p.n} · ${p.videoTime}", RpT.titleSm)
                                    Txt(if (p.lat != null && p.lon != null) Fmt.coord(p.lat, p.lon) else "No GPS position", RpT.monoSm, rp.onSurfaceVariant)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Tag("${(p.confidence * 100).toInt()}%", rp.warningContainer, rp.onWarningContainer)
                                        if (p.imuConfirmed) Tag(if (p.source == "imu+vision") "Bump + video" else "Nearby bump", rp.secondaryContainer, rp.onSecondaryContainer)
                                        if (p.locClass.isNotBlank()) Tag(locLabel(p.locClass, p.locRadiusM), if (p.locClass == "good") rp.surfaceHigh else rp.warningContainer, if (p.locClass == "good") rp.onSurfaceVariant else rp.onWarningContainer)
                                    }
                                    if (p.sizeBand.isNotBlank()) Txt("Apparent size · ${p.sizeBand}", RpT.bodySm, rp.onSurfaceVariant)
                                    if (p.localTime.isNotBlank()) Txt(p.localTime, RpT.labelSm, rp.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                if (confirm) AlertDialog(
                    onDismissRequest = { if (!busy) confirm = false }, containerColor = rp.surfaceHigh, shape = RpShape.dialog,
                    title = { Txt("Delete this trip?", RpT.headlineSm) },
                    text = {
                        val what = "the trip, archived video, detections and snapshots"
                        Txt("${t.username} · ${t.title}\nRemove $what from Azure and update the map? This cannot be undone.", RpT.bodyMd, rp.onSurfaceVariant)
                    },
                    confirmButton = { TextButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {

                            try {
                                withContext(Dispatchers.IO) { Api.deleteTrip(id) }
                                Bus.changed()
                                busy = false
                                confirm = false
                                err = null
                                onBack()
                            }
                            catch (e: Exception) { err = friendlyError(e); busy = false; confirm = false }
                        }
                    }) { Text("Delete", color = rp.error) } },
                    dismissButton = { TextButton(enabled = !busy, onClick = { confirm = false }) { Text("Cancel", color = rp.onSurfaceVariant) } },
                )
            }
        }
    }
}

@Composable
private fun Mini(modifier: Modifier, label: String, value: String) {
    Card1(modifier, shape = RpShape.md, padding = 12.dp) {
        Column { Txt(label, RpT.labelSm, rp.onSurfaceVariant); Txt(value, RpT.titleMd, maxLines = 1) }
    }
}

// =====================================================================================================  MAP
class MapPt(val lat: Double, val lon: Double, val kind: Int, val title: String, val snippet: String, val radiusM: Double = 0.0, val evidence:RoadEvidence=RoadEvidence(false,false,-1.0))   // kind 0 normal, 1 nearby bumps, 2 hot spot
class MapRequest(val title: String, val points: List<MapPt>?)                                           // points == null: load the community map

@Composable
fun MapScreen(req: MapRequest, serverOk: Boolean?, onBell: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val owner = ctx as LifecycleOwner
    var points by remember { mutableStateOf(req.points) }
    var err by remember { mutableStateOf<String?>(null) }
    val settings=remember { ctx.getSharedPreferences("map_display",android.content.Context.MODE_PRIVATE) }
    var mode by remember { mutableStateOf(settings.getString("appearance","Automatic") ?: "Automatic") }
    val systemDark=androidx.compose.foundation.isSystemInDarkTheme()
    val dark=mapNight(mode,systemDark)
    var showAppearance by remember { mutableStateOf(false) }
    val fallbackTone=remember { android.graphics.ColorMatrixColorFilter(floatArrayOf(
        -0.21f,-0.42f,-0.07f,0f,201f,
        -0.21f,-0.42f,-0.07f,0f,213f,
        -0.21f,-0.42f,-0.07f,0f,229f,
        0f,0f,0f,1f,0f)) }
    if(showAppearance) MapAppearance(mode,systemDark,dark,{ selected ->
        mode=selected
        settings.edit().putString("appearance",selected).apply()
        showAppearance=false
    },{ showAppearance=false })

    LaunchedEffect(req) {
        if (req.points == null) {
            try {
                points = withContext(Dispatchers.IO) {
                    Api.community().map {
                        MapPt(it.lat, it.lon, if (it.confirmed) 2 else if (it.imu || it.reports >= 2) 1 else 0,
                            if (it.confirmed) "Confirmed by ${it.users} vehicles" else "${it.reports} report${if (it.reports == 1) "" else "s"} · not yet confirmed",
                            "Confidence ${(it.confidence * 100).toInt()}%" + (if (it.imu) " · nearby bump" else "") +
                                (if (it.locClass.isNotBlank()) " · " + locLabel(it.locClass, it.radiusM) else ""), it.radiusM,
                            RoadEvidence(it.confirmed,it.imu,if(it.observed>0) ((System.currentTimeMillis()/1000-it.observed)/86400.0).coerceAtLeast(0.0) else -1.0))
                    }
                }
            } catch (e: Exception) { err = friendlyError(e); points = emptyList() }
        }
    }

    var primary by remember { mutableStateOf(false) }
    val map = remember {
        Configuration.getInstance().apply {
            userAgentValue = ctx.packageName
            osmdroidBasePath = File(ctx.cacheDir, "osmdroid"); osmdroidTileCache = File(ctx.cacheDir, "osmdroid/tiles")
        }
        MapView(ctx,PilotTiles(ctx)).apply { setTileSource(TileSourceFactory.MAPNIK); zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER); setMultiTouchControls(true); minZoomLevel = 3.0; controller.setZoom(12.0); controller.setCenter(GeoPoint(19.0760, 72.8777)) }
    }
    LaunchedEffect(map) {
        val provider = map.tileProvider as PilotTiles
        provider.onFailure = { map.post {
            primary = false
            map.setTileSource(TileSourceFactory.MAPNIK)
            map.invalidate()
        } }
        val ok = withContext(Dispatchers.IO) { runCatching { Api.mapsAvailable() }.getOrDefault(false) }
        if (ok) {
            primary = true

        }
    }
    LaunchedEffect(primary,dark) {
        val target=if(primary) { if(dark) nightTiles else bright } else TileSourceFactory.MAPNIK
        if(map.tileProvider.tileSource !== target) map.setTileSource(target)
        map.overlayManager.tilesOverlay.setColorFilter(if(dark && !primary) fallbackTone else null)
        map.overlayManager.tilesOverlay.loadingBackgroundColor=if(dark) 0xff121b27.toInt() else 0xffedf1f5.toInt()
        map.invalidate()
    }
    val fitted=remember(map) { java.util.concurrent.atomic.AtomicBoolean(false) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) map.onResume() else if (e == Lifecycle.Event.ON_PAUSE) map.onPause() }
        owner.lifecycle.addObserver(obs); map.onResume()
        onDispose { (map.tileProvider as PilotTiles).onFailure = null; owner.lifecycle.removeObserver(obs); map.onPause(); map.onDetach() }
    }

    Column(Modifier.fillMaxSize().background(rp.background)) {
        if(req.points!=null) TopBar(req.title, serverOk, onBell, onBack)
        Box(Modifier.fillMaxSize()) {
            AndroidView(factory = { map }, modifier = Modifier.fillMaxSize(), update = { m ->

                m.overlays.removeAll { it is Marker || it is Polygon }
                val pts = points.orEmpty()
                val density = ctx.resources.displayMetrics.density
                pts.forEach { p ->                                   // shaded circle = how far the true position may be (only when not "good")
                    if (p.radiusM > 20.0) m.overlays.add(Polygon(m).apply {
                        this.points = Polygon.pointsAsCircle(GeoPoint(p.lat, p.lon), p.radiusM)
                        fillPaint.color = 0x22C77A1E
                        outlinePaint.color = 0x99C77A1E.toInt(); outlinePaint.strokeWidth = 1.5f * density
                    })
                }
                pts.forEach { p ->
                    val d = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        val px = ((if (p.kind == 2) 16 else 11) * density).toInt()
                        setSize(px, px)
                        setColor(when (p.kind) { 2 -> 0xFFBA1A1A.toInt(); 1 -> 0xFFC77A1E.toInt(); else -> 0xFFE3A857.toInt() })
                        setStroke((2 * density).toInt(), 0xFFFFFFFF.toInt())
                    }
                    m.overlays.add(Marker(m).apply {
                        position = GeoPoint(p.lat, p.lon); icon = d; title = p.title; snippet = p.snippet
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    })
                }
                if(pts.isNotEmpty() && fitted.compareAndSet(false,true)) {
                if (pts.size == 1) { m.controller.setZoom(17.0); m.controller.setCenter(GeoPoint(pts[0].lat, pts[0].lon)) }
                else if (pts.size > 1) {
                    val box = BoundingBox.fromGeoPoints(pts.map { GeoPoint(it.lat, it.lon) })
                    m.addOnFirstLayoutListener { _, _, _, _, _ -> m.zoomToBoundingBox(box.increaseByScale(1.3f), false) }
                    if (m.width > 0) m.zoomToBoundingBox(box.increaseByScale(1.3f), false)
                }
                }
                m.invalidate()
            })
            val legend: @Composable () -> Unit = {
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp).clip(RpShape.md).background(rp.surfaceContainer).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (points == null) Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = rp.secondary); Spacer(Modifier.width(8.dp)); Txt("Loading…", RpT.labelMd)
                    } else Txt("${points!!.size} pothole spot${if (points!!.size == 1) "" else "s"}", RpT.titleSm)
                    if (err != null) Txt(err!!, RpT.bodySm, rp.error)
                    LegendDot(0xFFE3A857, "Seen once"); LegendDot(0xFFC77A1E, "Bump-confirmed or reported again"); LegendDot(0xFFBA1A1A, "Confirmed by 2+ vehicles")
                    Txt("Shaded circle: the position is uncertain", RpT.labelSm, rp.onSurfaceVariant)
                    MapCredits(primary,rp.dark)
                }
            }
            if (req.points == null) DriveMap(map, points, err, primary, onBack, dark, { showAppearance=true }, legend) else {
                legend()
                AppearanceButton(Modifier.align(Alignment.TopEnd).padding(14.dp),dark) { showAppearance=true }
            }
        }
    }
}

@Composable
private fun LegendDot(argb: Long, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RpShape.full).background(androidx.compose.ui.graphics.Color(argb)))
        Spacer(Modifier.width(8.dp)); Txt(text, RpT.labelSm, rp.onSurfaceVariant)
    }
}
