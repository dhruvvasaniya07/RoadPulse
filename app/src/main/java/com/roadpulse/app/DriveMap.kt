package com.roadpulse.app

import androidx.compose.foundation.shape.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.*
import android.Manifest.permission.*
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.*
import java.util.concurrent.TimeUnit
import kotlin.math.*

internal data class Guide(val line: RouteLine, val turns: List<Pair<Double,String>>, val seconds: Double, val adjusted:Boolean=false) {
    init { require(seconds.isFinite() && seconds>0) }
    val minutes get()=ceil(seconds/60).toInt()
}
private val routingClient = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
    .callTimeout(18,TimeUnit.SECONDS).build()
private val throttle = kotlinx.coroutines.sync.Mutex()
private var lastCall = -2000L
private suspend fun alternatives(start: NavPoint, end: NavPoint): List<Guide> = withContext(Dispatchers.IO) {
    throttle.lock()
    try {
        delay((1100 - (SystemClock.elapsedRealtime()-lastCall)).coerceAtLeast(0))
        lastCall = SystemClock.elapsedRealtime()
        val coords = listOf(start,end).joinToString(";") { "${it.lon},${it.lat}" }
        val request = Request.Builder().url("https://routing.openstreetmap.de/routed-car/route/v1/driving/$coords?steps=true&geometries=geojson&overview=false&alternatives=true&radiuses=100;150")
            .header("User-Agent","RoadPulse/2.3 (Android; ${BuildConfig.APPLICATION_ID})").build()
        routingClient.newCall(request).execute().use { response ->
            require(response.isSuccessful)
            val routes = JSONObject(response.body!!.string()).getJSONArray("routes")
            require(routes.length()>0)
            List(min(3,routes.length())) { n ->
            val r=routes.getJSONObject(n)
            val steps = r.getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
            val path = mutableListOf<NavPoint>()
            val turns = mutableListOf<Pair<Int,String>>()
            for (i in 0 until steps.length()) {
                val s = steps.getJSONObject(i)
                val m = s.getJSONObject("maneuver")
                val type = m.getString("type")
                val action = when (type) {
                    "arrive" -> "Destination"
                    "roundabout","rotary" -> "Roundabout" + if (m.has("exit")) " exit ${m.getInt("exit")}" else ""
                    "exit roundabout","exit rotary" -> "Exit roundabout"
                    "fork" -> "Keep"
                    "new name" -> "Continue"
                    "on ramp" -> "Take ramp"
                    "off ramp" -> "Take exit"
                    else -> type.replaceFirstChar { it.uppercase() }
                }
                val direction = if (type == "arrive" || type.contains("roundabout")) "" else m.optString("modifier").replace("uturn","U-turn")
                val road = s.optString("name").take(35)
                if (i > 0) turns.add(path.size to (action+" "+direction+if (road.isBlank()) "" else " · "+road).trim())
                val pts = s.getJSONObject("geometry").getJSONArray("coordinates")
                for (j in 0 until pts.length()) {
                    val xy = pts.getJSONArray(j)
                    path.add(NavPoint(xy.getDouble(1),xy.getDouble(0)))
                }
            }
            val line = RouteLine(path)
            require(line.lengths.last() > 0)
            Guide(line, turns.map { line.lengths[it.first] to it.second }, r.getDouble("duration"))
            }
        }
    } finally { throttle.unlock() }
}
private fun NavPoint.geo() = GeoPoint(lat,lon)
private fun distance(m: Double) = if (m < 1000) "${m.roundToInt()} m" else "%.1f km".format(m/1000)

@Composable
fun BoxScope.DriveMap(map: MapView, reports: List<MapPt>?, error: String?, primary: Boolean, back: ()->Unit, dark: Boolean, appearance: ()->Unit, legend: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val owner = ctx as LifecycleOwner
    var active by remember { mutableStateOf(ctx.checkSelfPermission(ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED) }
    var fix by remember { mutableStateOf<Location?>(null) }
    var pin by remember { mutableStateOf<NavPoint?>(null) }
    var guide by remember { mutableStateOf<Guide?>(null) }
    var message by remember { mutableStateOf("") }
    var follow by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<Match?>(null) }
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        active = it[ACCESS_FINE_LOCATION] == true
        if (!active) message = "Enable precise location in app settings."
    }
    if (!active) {
        IconButton(onClick=back,modifier=Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).background(Color.White,CircleShape)){MapGlyph("Back",Color.Black)}
        legend()
        AppearanceButton(Modifier.align(Alignment.CenterEnd).padding(16.dp),dark,appearance)
        Column(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(10.dp).background(rp.surfaceContainer,RpShape.md)) {
            Button(onClick = {
                message = ""
                if (ctx.checkSelfPermission(ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED) active = true
                else ask.launch(arrayOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION))
            }) { Text("Navigate") }
            if (message.isNotEmpty()) Txt(message,RpT.bodySm)
        }
        return
    }
    val layer = remember { FolderOverlay() }
    val dot = remember { Marker(map).apply {
        icon = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            val d = (20*ctx.resources.displayMetrics.density).toInt()
            setSize(d,d); setColor(0xff1464ed.toInt()); setStroke(d/7,-1)
        }
        setAnchor(.5f,.5f); title = "Your location"; isEnabled = false
    } }
    DisposableEffect(map) {
        map.overlays.add(layer); map.overlays.add(dot)
        val client = LocationServices.getFusedLocationProviderClient(ctx)
        val callback = object: LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                fix = result.lastLocation?.takeIf { it.hasAccuracy() && it.accuracy <= 25 &&
                    SystemClock.elapsedRealtimeNanos()-it.elapsedRealtimeNanos < 8_000_000_000L }
            }
        }
        val observer = LifecycleEventObserver { _,event ->
            when(event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (ctx.checkSelfPermission(ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED) {
                        client.requestLocationUpdates(com.google.android.gms.location.LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY,1000L).build(),callback,Looper.getMainLooper())
                            .addOnFailureListener { message = "Location unavailable. Check GPS." }
                    } else active = false
                }
                Lifecycle.Event.ON_PAUSE -> { client.removeLocationUpdates(callback); fix = null }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            client.removeLocationUpdates(callback); owner.lifecycle.removeObserver(observer)
            map.overlays.remove(layer); map.overlays.remove(dot); map.invalidate()
            request?.cancel(); fix = null; guide = null; pin = null; progress = null; loading = false; follow = true
        }
    }
    LaunchedEffect(fix) {
        val f = fix ?: return@LaunchedEffect
        delay((8000-(SystemClock.elapsedRealtimeNanos()-f.elapsedRealtimeNanos)/1000000).coerceAtLeast(0))
        fix = null
    }
    var query by remember { mutableStateOf("") }
    var places by remember { mutableStateOf(emptyList<Place>()) }
    var searching by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val gate=remember { RerouteGate() }
    var choices by remember { mutableStateOf<List<Pair<Guide,RouteScore>>>(emptyList()) }
    var compared by remember { mutableStateOf(false) }
    val profilePrefs=remember { ctx.getSharedPreferences("routing20",0) }
    var vehicle by remember { mutableStateOf(NavigationProfile.restore(profilePrefs.getString("profile",null))) }
    val wet = RecState.wetRoad
    var chooseProfile by remember { mutableStateOf(false) }
    var preferProfile by remember { mutableStateOf(false) }
    var preferFewer by remember { mutableStateOf(false) }
    var automatic by remember { mutableStateOf(true) }
    var origin by remember { mutableStateOf<NavPoint?>(null) }
    var joined by remember { mutableStateOf(false) }
    var cachedOnly by remember { mutableStateOf(false) }
    var itinerary by remember { mutableStateOf(false) }
    val g = guide
    DisposableEffect(map,cachedOnly,g!=null) {
        if(cachedOnly && g!=null) map.setUseDataConnection(false)
        onDispose { if(cachedOnly) map.setUseDataConnection(true) }
    }
    val dest = pin
    LaunchedEffect(g,dest) {
        layer.items.clear()
        if (g != null) layer.add(Polyline(map).apply {
            setPoints(g.line.path.map { it.geo() })
            outlinePaint.color = 0xff2979ff.toInt(); outlinePaint.strokeWidth = 6*ctx.resources.displayMetrics.density
        })
        if (dest != null) layer.add(Marker(map).apply { position = dest.geo(); title = "Destination" })
        map.invalidate()
    }
    DisposableEffect(map, g) {
        val old = map.keepScreenOn
        if (g != null) map.keepScreenOn = true
        onDispose { map.keepScreenOn = old }
    }
    var centered by remember { mutableStateOf(false) }
    LaunchedEffect(fix,g,follow,preview) {
        val f = fix
        dot.isEnabled = f != null
        if (f != null) {
            val here = NavPoint(f.latitude,f.longitude)
            dot.position = here.geo()
            if (!preview && follow && (!centered || g != null)) {
                if (!centered) map.controller.setZoom(17.0)
                map.controller.setCenter(here.geo()); centered = true
            }
            progress = g?.line?.match(here, if (f.hasBearing() && f.speed>2) f.bearing.toDouble() else null,progress?.along)
        } else progress = null
        map.invalidate()
    }
    val hazards by produceState<List<Double>?>(null,g,reports) {
        value = null
        if (g != null && reports != null) value = withContext(Dispatchers.Default) {
            reports.mapNotNull {
                ensureActive()
                if (it.radiusM>25) null else g.line.match(NavPoint(it.lat,it.lon)).takeIf { p -> p.gap<=14 }?.along
            }.sorted()
        }
    }
    val zones=remember(hazards) { hazardZones(hazards.orEmpty()) }
    val pos = progress?.takeIf { fix != null && g != null && !preview }
    val remaining = if (g!=null && pos!=null) (g.line.lengths.last()-pos.along).coerceAtLeast(0.0) else 0.0
    val outside = pos!=null && pos.gap>22
    val moving = (fix?.speed ?: 0f)>=2f
    val off = outside && (moving || joined)
    val waiting = outside && !off
    LaunchedEffect(pos) { if(pos!=null && !outside) joined=true }
    val pace = remember(g,preview) { RoutePace() }
    var clock by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(g) {
        while(g!=null) { clock=System.currentTimeMillis(); delay(5000) }
    }
    var factor by remember(g,preview) { mutableStateOf(1.0) }
    LaunchedEffect(fix,pos,g,preview) {
        val f=fix
        if(g!=null && pos!=null && !outside && f!=null && f.hasSpeed() && f.accuracy<=20f) {
            factor=pace.sample(f.elapsedRealtimeNanos/1000000L,f.speed.toDouble(),g.line.lengths.last()/g.seconds)
        } else if(outside || f==null) { pace.clear(); factor=1.0 }
    }
    val eta = when {
        g==null -> null
        preview -> g.seconds
        pos==null || outside || loading -> null
        else -> secondsLeft(g.seconds,g.line.lengths.last(),remaining,factor)
    }
    val arrival=eta?.let { android.text.format.DateFormat.getTimeFormat(map.context).format(java.util.Date(clock+(it*1000).toLong())) }
    val health by produceState<Int?>(null,g,reports) {
        value=null
        if(g!=null && reports!=null) value=withContext(Dispatchers.Default) {
            roadIndex(g.line.lengths.last(),reports.filter {
                ensureActive()
                it.radiusM<=25 && g.line.match(NavPoint(it.lat,it.lon)).gap<=14
            }.map { it.evidence })
        }
    }
    val warning = pos?.let { ahead(it,hazards.orEmpty(),fix?.speed?.toDouble() ?: 0.0,vehicle.warningLead(wet)) }
    var voice by remember { mutableStateOf(0) }
    val alertAt = if (warning != null && remaining > 20)
        hazards.orEmpty().firstOrNull { it >= pos.along + 5 } else null
    val voiceState = hazardVoice(voice, g, alertAt)
    val nearby=if(pos!=null && !outside) zones.firstOrNull { it.first-pos.along in 0.0..500.0 } else null
    val turn = g?.turns?.firstOrNull { it.first > (pos?.along ?: 0.0)+4 }
    val blue = if(dark) Color(0xff86baff) else Color(0xff125ddd)
    val ink = if(dark) Color(0xfff2f6ff) else Color(0xff14253d)
    val muted = if(dark) Color(0xffb1c1d6) else Color(0xff50617a)
    val panel = if(dark) Color(0xff182332) else Color.White
    val accentSoft = if(dark) Color(0xff253d5e) else Color(0xffeaf2ff)
    val card = if(dark) Color(0xff233143) else Color(0xfff1f5fa)
    val danger = if(dark) Color(0xffffa49b) else Color(0xffad291e)
    var info by remember { mutableStateOf(false) }
    val latestTap by rememberUpdatedState<(GeoPoint)->Boolean>({ pt ->
        if (g!=null || loading || searching) false else {
            pin=NavPoint(pt.latitude,pt.longitude)
            centered=true; follow=false; query=""; places=emptyList(); message=""
            focus.clearFocus()
            true
        }
    })
    DisposableEffect(map,layer) {
        val events=MapEventsOverlay(object: org.osmdroid.events.MapEventsReceiver {
            override fun singleTapConfirmedHelper(p:GeoPoint)=latestTap(p)
            override fun longPressHelper(p:GeoPoint)=latestTap(p)
        })
        map.overlays.add(0,events)
        onDispose { map.overlays.remove(events) }
    }
    fun reset() {
        request?.cancel()
        cachedOnly=false; itinerary=false
        gate.reset(); choices=emptyList(); origin=null; joined=false; compared=false; preferFewer=false; preferProfile=false
        guide=null; pin=null; progress=null; preview=false; query=""; places=emptyList()
        message=""; loading=false; searching=false; follow=true; centered=false
        focus.clearFocus()
    }
    fun search() {
        val text=query.trim().replace("%20"," ")
        if(!primary || text.length<3 || searching || loading) return
        focus.clearFocus(); searching=true; message=""
        request=scope.launch {
            try {
                places=findPlaces(text)
                if(places.isEmpty()) message="No results. Add a city or tap the map."
            } catch(e:CancellationException){ throw e }
            catch(_:Exception){ message="Search unavailable. Tap the map instead." }
            finally { searching=false }
        }
    }
    fun fit(result:Guide) {
        if(map.width>0 && map.height>0) {
            val box=org.osmdroid.util.BoundingBox.fromGeoPoints(result.line.path.map { it.geo() })
            map.zoomToBoundingBox(box,false,min((100*ctx.resources.displayMetrics.density).toInt(),min(map.width,map.height)/3))
        }
    }
    suspend fun rank(options:List<Guide>,spots:List<MapPt>):List<Pair<Guide,RouteScore>> = withContext(Dispatchers.Default) {
        val points=spots.filter { it.radiusM<=25 }
        options.distinctBy { it.line.path }.map { option ->
            ensureActive()
            val hits=points.filter { option.line.match(NavPoint(it.lat,it.lon)).gap<=14 }
            option to RouteScore(hits.size,option.minutes,hits.sumOf { it.evidence.weight })
        }
    }
    fun recommended(options:List<Pair<Guide,RouteScore>>) = options.minBy {
        profileCost(it.first.seconds,it.second.risk,vehicle,wet)
    }
    fun directions(compare:Boolean=false) {
        if(loading || cachedOnly) return
        val f=fix ?: return
        val target=dest ?: return
        val rerouting=g!=null && !preview
        if(rerouting) gate.requested(SystemClock.elapsedRealtime())
        loading=true; message=""; focus.clearFocus()
        request=scope.launch {
            try {
                val start=if(compare && origin!=null) origin!! else NavPoint(f.latitude,f.longitude)
                if(compare && g!=null && reports!=null) {
                    val options=rank((listOf(g)+alternatives(start,target)).distinctBy { it.line.path },reports)


                    choices=options
                    compared=true
                    preferFewer=false
                    preferProfile=true
                    val pick=recommended(options)
                    guide=pick.first
                    fit(pick.first)
                    message=if(options.size==1) "Only one route available" else ""
                    return@launch
                }
                val options=if(primary) {
                    try { listOf(primaryRoute(start,target)) }
                    catch(e:CancellationException){ throw e }
                    catch(_:Exception){ message="Using OSRM fallback"; alternatives(start,target) }
                } else alternatives(start,target)
                var result=options.first()
                if(rerouting && compared && reports!=null) {
                    val extra=if(primary && options.size==1) try { alternatives(start,target) }
                        catch(e:CancellationException){ throw e }
                        catch(_:Exception){ message="Using available route"; emptyList() } else emptyList()
                    val ranked=rank(options+extra,reports)
                    result=if(preferProfile) recommended(ranked).first else if(preferFewer) ranked[bestChoice(ranked.map { it.second })].first else ranked.minBy { it.first.seconds }.first
                }
                origin=start; preview=!rerouting; choices=emptyList(); joined=false
                if(!rerouting) fit(result)
                progress=null; guide=result; follow=true; centered=false
            } catch(e:CancellationException){ throw e }
            catch(_:Exception){ message=if(compare) "Cannot compare right now. Original route kept." else "Route unavailable. Try a nearby road." }
            finally { loading=false }
        }
    }
    LaunchedEffect(fix,automatic,preview,g,loading,cachedOnly) {
        val f=fix
        if(cachedOnly || !automatic || f==null || g==null || preview || loading) {
            gate.reset()
        } else {
            val heading=if(f.hasBearing() && f.speed>2) f.bearing.toDouble() else null
            val m=g.line.match(NavPoint(f.latitude,f.longitude),heading,progress?.along)
            if(gate.update(SystemClock.elapsedRealtime(),m.gap,f.speed.toDouble(),f.accuracy.toDouble())) directions()
        }
    }
    androidx.activity.compose.BackHandler(enabled=dest!=null || query.isNotEmpty() || loading) { reset() }
    val driving=g!=null && !preview
    if(chooseProfile) CategoryDialog(vehicle,wet,{chooseProfile=false}) { option ->
        vehicle=option
        profilePrefs.edit().putString("profile",option.name).apply()
        chooseProfile=false
    }
    if(info) AlertDialog(onDismissRequest={info=false},title={Text("RoadPulse map")},text={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("Orange dots are reports. Red dots have independent confirmation. A shaded area shows uncertain position.")
            Text("Search and directions use Azure and Geoapify. OSRM fallback logs route endpoints. Traffic estimates are approximate, not live. Speed adjustments stay on this phone. Compare uses your navigation category to rank routes. Emergency selects the shortest estimated time. These are driving routes without vehicle access or clearance checks. Tap Voice to cycle English, Hindi, Gujarati and off. Install speech voices in Android settings if unavailable. Alerts require this map to stay open.")
            Text("Use while parked. Locations and reports may be inaccurate.")
        }
    },confirmButton={TextButton(onClick={info=false}){Text("Got it")}})
    Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal=14.dp,vertical=12.dp).fillMaxWidth()) {
        if(!driving && !preview) {
            Surface(shape=RoundedCornerShape(28.dp),color=panel,shadowElevation=7.dp) {
                Row(Modifier.fillMaxWidth().height(56.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick={ if(dest!=null || query.isNotBlank()) reset() else back() }) { MapGlyph("Back",ink) }
                    if(query.isEmpty() && dest==null) {
                        MapGlyph("Search",blue)
                        Spacer(Modifier.width(10.dp))
                    }
                    if(primary) {
                        BasicTextField(value=query,onValueChange={ query=it.take(140); places=emptyList(); pin=null; message="" },
                            enabled=!searching && !loading,singleLine=true,
                            cursorBrush=androidx.compose.ui.graphics.SolidColor(blue),modifier=Modifier.weight(1f),textStyle=MaterialTheme.typography.bodyLarge.copy(color=ink),
                            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                            keyboardActions=KeyboardActions(onSearch={search()}),
                            decorationBox={field -> Box {
                                if(query.isEmpty()) Text(if(dest==null) "Where to?" else "Dropped pin",color=muted)
                                field()
                            }})
                        if(searching) CircularProgressIndicator(Modifier.padding(16.dp).size(22.dp),strokeWidth=2.dp,color=blue)
                        else IconButton(onClick={if(query.trim().length>=3) search() else info=true}) {
                            MapGlyph(if(query.trim().length>=3) "Search" else "Info",blue)
                        }
                    } else {
                        Text("Tap a destination",Modifier.weight(1f),color=ink)
                        IconButton(onClick={info=true}){ MapGlyph("Info",blue) }
                    }
                }
            }
            if(places.isNotEmpty()) Surface(Modifier.padding(top=8.dp).fillMaxWidth(),shape=RoundedCornerShape(22.dp),color=panel,shadowElevation=6.dp) {
                Column(Modifier.heightIn(max=260.dp).verticalScroll(rememberScrollState())) {
                    places.forEach { place ->
                        Row(Modifier.fillMaxWidth().clickable {
                            pin=place.point; places=emptyList(); query=place.name; centered=true; follow=false
                            map.controller.setZoom(16.0); map.controller.setCenter(place.point.geo())
                        }.padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                            MapGlyph("Place",blue)
                            Text(place.name,Modifier.padding(start=12.dp),color=ink,maxLines=2,style=MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        if(driving) {
            Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(22.dp),color=Color(0xff006553),shadowElevation=6.dp) {
                Text(when {
                    fix==null -> "Waiting for GPS"
                    loading -> "Finding a new route…"
                    waiting -> "Join the highlighted road"
                    off -> if(cachedOnly) "Off route · reconnect for directions" else if(automatic && moving) "Checking your position…" else "Off route"
                    pos==null -> "Locating on route…"
                    remaining<=20 -> "Near destination"
                    turn!=null -> distance(turn.first-pos.along)+"  ·  "+turn.second
                    else -> distance(remaining)+" to destination"
                },Modifier.padding(18.dp),color=Color.White,style=MaterialTheme.typography.titleLarge,maxLines=3)
            }
        }
        if(nearby!=null && warning==null && pos!=null)
            Text("Rough stretch in "+distance(nearby.first-pos.along)+" · "+nearby.second+" reports within 150 m",
                Modifier.fillMaxWidth().background(Color(0xff754800),RoundedCornerShape(16.dp)).padding(12.dp),color=Color.White)
        if(warning!=null && remaining>20) Text(if(wet) "Wet road · possible hidden hazard $warning m" else "Possible pothole ahead · $warning m",Modifier.padding(top=8.dp).fillMaxWidth().background(Color(0xffaf2818),RoundedCornerShape(18.dp)).padding(16.dp),color=Color.White,style=MaterialTheme.typography.titleMedium)
        if(message.isNotBlank()) Text(message,Modifier.padding(top=8.dp).background(panel,RoundedCornerShape(12.dp)).padding(10.dp),color=danger)
    }
    if(places.isEmpty()) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding(),horizontalAlignment=Alignment.End) {
        AppearanceButton(Modifier.padding(end=16.dp,bottom=10.dp),dark,appearance)
        if(!preview) Surface(Modifier.padding(end=16.dp,bottom=12.dp),shape=CircleShape,color=panel,shadowElevation=5.dp) {
            IconButton(onClick={
                fix?.let { map.controller.setZoom(17.0); map.controller.setCenter(GeoPoint(it.latitude,it.longitude)) }
                follow=if(driving) !follow else true
            }) { MapGlyph(if(driving && follow) "Explore" else "Locate",blue) }
        }
        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(topStart=26.dp,topEnd=26.dp),color=panel,shadowElevation=10.dp) {
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()).padding(horizontal=18.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(dest==null && reports!=null && error==null) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(Color(0xffe45e4d),CircleShape))
                        Text("  ${reports.count { it.kind==2 }} confirmed",color=muted,style=MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(20.dp))
                        Box(Modifier.size(8.dp).background(Color(0xffe7a334),CircleShape))
                        Text("  ${reports.count { it.kind!=2 }} to verify",color=muted,style=MaterialTheme.typography.labelMedium)
                    }
                }
                if(g==null && !loading) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        TextButton(onClick={chooseProfile=true},modifier=Modifier.weight(1f)) {
                            Text(vehicle.title+"  ▾",color=blue,style=MaterialTheme.typography.titleSmall)
                        }
                        Text("Monsoon",color=ink)
                        Switch(checked=wet,onCheckedChange={RecState.wetRoad=it})
                    }
                    Text(vehicle.summary+" · ${vehicle.warningLead(wet)} s alert target",color=muted,style=MaterialTheme.typography.bodySmall)
                    if(wet) Text("Earlier alerts and wet-impact checks while recording. No flood detection.",color=muted,style=MaterialTheme.typography.bodySmall)
                }
                if(preview && g!=null) {
                    if(zones.isNotEmpty()) Text("Rough stretches · "+zones.size+" · First at "+distance(zones.first().first),color=ink,style=MaterialTheme.typography.bodyMedium)
                    Text("Road Health Index · "+(health?.let { "$it/100" } ?: "Insufficient data"),color=ink,style=MaterialTheme.typography.titleMedium)
                    Text("Based on reports, not surveyed coverage. Higher means fewer weighted reports per km.",color=muted,style=MaterialTheme.typography.labelSmall)
                    if(choices.isNotEmpty()) {
                        val best=choices[bestChoice(choices.map { it.second })]
                        val first=choices.minBy { it.first.seconds }
                        val pick=recommended(choices)
                        Text("${vehicle.title} pick · ${pick.second.minutes} min · ${pick.second.reports} reports",color=muted,style=MaterialTheme.typography.bodySmall)
                        if(choices.size>1) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                listOf(first,best,pick).forEachIndexed { n,choice ->
                                    if(n==1 && best.second.reports>=first.second.reports && best.first===first.first) return@forEachIndexed
                                    val selected=when(n) { 2 -> preferProfile; 1 -> preferFewer; else -> !preferFewer && !preferProfile }
                                    Surface(Modifier.width(158.dp).clickable {
                                        guide=choice.first; preferProfile=n==2; preferFewer=n==1; fit(choice.first)
                                    },color=if(selected) accentSoft else card,shape=RoundedCornerShape(16.dp)) {
                                        Column(Modifier.padding(10.dp)) {
                                            Text(when(n){0->"Fastest";1->"Fewest reports";else->vehicle.title},color=if(selected) blue else ink,style=MaterialTheme.typography.titleSmall)
                                            Text("${choice.second.minutes} min · ${choice.second.reports} reports",color=muted,style=MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    } else if(reports!=null && !cachedOnly) {
                        TextButton(onClick={directions(true)},enabled=!loading,colors=ButtonDefaults.textButtonColors(contentColor=blue)) {
                            Text("Compare for ${vehicle.title}")
                        }
                    }
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                        TextButton(onClick={ voice=(voice+1)%4 },colors=ButtonDefaults.textButtonColors(contentColor=blue)) { Text(voiceState) }
                        Text("Auto reroute",color=ink,style=MaterialTheme.typography.bodyMedium)
                        Switch(enabled=!cachedOnly,checked=automatic && !cachedOnly,onCheckedChange={automatic=it})
                    }
                    Text("Standard driving routes · No vehicle restriction checks or emergency access. OSRM logs endpoints.",color=muted,style=MaterialTheme.typography.labelSmall)
                }
                if(g!=null) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        TextButton(enabled=!loading,onClick={cachedOnly=!cachedOnly}) {
                            Text(if(cachedOnly) "Resume online" else "Use cached route",color=blue)
                        }
                        TextButton(onClick={itinerary=!itinerary}) {
                            Text(if(itinerary) "Hide turns" else "Upcoming turns",color=blue)
                        }
                    }
                    if(cachedOnly) Text("This session only · GPS and loaded alerts · Tiles may be missing · Rerouting off",color=muted,style=MaterialTheme.typography.labelSmall)
                    if(itinerary) {
                        val travelled=pos?.along ?: 0.0
                        val steps=g.turns.filter { it.first>travelled+4 }.take(6)
                        if(steps.isEmpty()) Text("No more turn cues",color=muted)
                        steps.forEach { Text(distance(it.first-travelled)+" · "+it.second,color=ink,style=MaterialTheme.typography.bodySmall) }
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(when {
                            preview && g!=null -> durationLabel(g.seconds)+" · "+distance(g.line.lengths.last())
                            driving -> if(waiting) "Waiting to join" else if(off) "Off route" else if(pos==null) "Locating…" else if(eta!=null) durationLabel(eta)+" · "+distance(remaining) else "Updating…"
                            dest!=null -> query.ifBlank { "Dropped pin" }.substringBefore(",")
                            else -> "Road conditions"
                        },color=if(preview) (if(dark) Color(0xff6ae4bd) else Color(0xff006553)) else ink,style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(when {
                            loading -> "Finding route…"
                            fix==null -> "Waiting for precise GPS"
                            eta!=null && g!=null -> "Arrive $arrival · "+(if(g.adjusted) "Typical traffic" else "Base estimate")+
                                (if(error!=null) "\nReports unavailable" else "\n${hazards?.size ?: "…"} reports along route")
                            error!=null -> "Pothole reports unavailable"
                            g!=null -> "${hazards?.size ?: "…"} reports along route"
                            dest==null -> "Tap map to drop a pin"
                            else -> "Ready for directions"
                        },color=muted,style=MaterialTheme.typography.bodySmall)
                    }
                    if(dest==null) TextButton(onClick={info=true},colors=ButtonDefaults.textButtonColors(containerColor=accentSoft,contentColor=blue)) {
                        Text("${reports?.size ?: "…"} reports")
                    } else if(driving && !off) TextButton(onClick={voice=(voice+1)%4},colors=ButtonDefaults.textButtonColors(contentColor=blue)) {Text(voiceState)}
                    else Button(onClick={ if(preview){ itinerary=false; gate.reset(); preview=false; centered=false; follow=true } else directions() },
                        enabled=fix!=null && !loading && !searching && (preview || !cachedOnly),colors=ButtonDefaults.buttonColors(containerColor=blue,contentColor=panel,disabledContainerColor=card,disabledContentColor=muted)) {
                        Text(if(preview) "Start" else if(off) "Reroute" else "Directions")
                    }
                    if(g!=null) IconButton(onClick={reset()}){MapGlyph("End",danger)}
                }
                if(g==null && dest!=null) Text("Route requests share GPS and pin with Geoapify via Azure or OSRM, which logs them.",style=MaterialTheme.typography.labelSmall,color=muted)
                MapCredits(primary,dark)
            }
        }
    }
}

@Composable
private fun MapGlyph(label:String,tint:Color) {
    Canvas(Modifier.size(24.dp).semantics { contentDescription=label }) {
        val u=size.width/24f
        fun p(x:Int,y:Int)=Offset(x*u,y*u)
        fun line(a:Int,b:Int,c:Int,d:Int)=drawLine(tint,p(a,b),p(c,d),2*u,cap=StrokeCap.Round)
        fun ring(x:Int,y:Int,r:Int)=drawCircle(tint,r*u,p(x,y),style=Stroke(2*u))
        when(label) {
            "Map appearance" -> {
                line(2,8,12,3); line(12,3,22,8); line(22,8,12,13); line(12,13,2,8)
                line(2,12,12,17); line(12,17,22,12); line(2,16,12,21); line(12,21,22,16)
            }
            "Back" -> {line(4,12,20,12);line(4,12,11,5);line(4,12,11,19)}
            "Search" -> {ring(10,10,7);line(15,15,21,21)}
            "Info" -> {ring(12,12,9);line(12,11,12,16);drawCircle(tint,1.3f*u,p(12,7))}
            "End" -> {line(5,5,19,19);line(5,19,19,5)}
            "Place" -> {ring(12,9,6);drawCircle(tint,2*u,p(12,9));line(7,13,12,21);line(17,13,12,21)}
            else -> {ring(12,12,8);line(12,1,12,4);line(12,20,12,23);line(1,12,4,12);line(20,12,23,12);if(label=="Locate")drawCircle(tint,4*u,p(12,12))}
        }
    }
}


@Composable
internal fun MapCredits(primary:Boolean,dark:Boolean) {
    val links=LocalUriHandler.current
    val color=if(dark) Color(0xffaabbd0) else Color(0xff526783)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        fun open(url:String) { runCatching { links.openUri(url) } }
        if(primary) Text("Geoapify",Modifier.clickable { open("https://www.geoapify.com/") },style=MaterialTheme.typography.labelSmall,color=color)
        Text("© OpenStreetMap contributors",Modifier.clickable { open("https://www.openstreetmap.org/copyright") },style=MaterialTheme.typography.labelSmall,color=color)
        Text("OSRM · Fix map",Modifier.clickable { open("https://www.openstreetmap.org/fixthemap") },style=MaterialTheme.typography.labelSmall,color=color)
    }
}

@Composable
internal fun AppearanceButton(modifier:Modifier,dark:Boolean,onClick:()->Unit) {
    Surface(modifier,shape=CircleShape,color=if(dark) Color(0xff182332) else Color.White,shadowElevation=5.dp) {
        IconButton(onClick=onClick) { MapGlyph("Map appearance",if(dark) Color(0xff98c5ff) else Color(0xff1d4f9d)) }
    }
}

@Composable
internal fun MapAppearance(mode:String,systemDark:Boolean,dark:Boolean,select:(String)->Unit,dismiss:()->Unit) {
    val bg=if(dark) Color(0xff182332) else Color.White
    val fg=if(dark) Color(0xffeef5ff) else Color(0xff12283f)
    val accent=if(dark) Color(0xff94c4ff) else Color(0xff105dcc)
    androidx.compose.ui.window.Dialog(onDismissRequest=dismiss) {
        Surface(shape=RoundedCornerShape(26.dp),color=bg,contentColor=fg) {
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Map appearance",style=MaterialTheme.typography.titleLarge)
                Text("Automatic follows your phone. Currently "+if(systemDark) "dark." else "light.",
                    color=fg.copy(alpha=.78f),style=MaterialTheme.typography.bodyMedium)
                listOf("Automatic","Light","Dark").forEach { name ->
                    val selected=mode==name
                    Row(Modifier.fillMaxWidth().background(accent.copy(alpha=if(selected) .16f else .04f),RoundedCornerShape(15.dp))
                        .clickable {select(name)}.padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                        Canvas(Modifier.size(52.dp,38.dp)) {
                            val half=if(name=="Automatic") size.width/2 else if(name=="Dark") 0f else size.width
                            drawRect(Color(0xff1b2737))
                            drawRect(Color(0xffe7ecdf),size=androidx.compose.ui.geometry.Size(half,size.height))
                            drawLine(Color(0xff91a1b2),Offset(0f,0f),Offset(size.width,size.height),3.dp.toPx())
                            drawLine(Color(0xff3784ff),Offset(0f,size.height*.8f),Offset(size.width,size.height*.22f),4.dp.toPx())
                            drawCircle(Color.White,5.dp.toPx(),center)
                            drawCircle(Color(0xff2271e4),3.dp.toPx(),center)
                        }
                        Text(name,Modifier.padding(start=12.dp).weight(1f),style=MaterialTheme.typography.titleMedium)
                        RadioButton(selected=selected,onClick=null,colors=RadioButtonDefaults.colors(selectedColor=accent,unselectedColor=fg.copy(alpha=.55f)))
                    }
                }
                TextButton(onClick=dismiss,modifier=Modifier.align(Alignment.End)) {Text("Close",color=accent)}
            }
        }
    }
}

@Composable
internal fun CategoryDialog(vehicle:NavigationProfile, wet:Boolean, dismiss:()->Unit, select:(NavigationProfile)->Unit) {
    AlertDialog(
        onDismissRequest={ dismiss() },
        title={ Text("Navigation category") },
        text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Choose how Compare ranks routes. Your IMU calibration stays separate in Record.",
                    style=MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.selectableGroup()) {
                    NavigationProfile.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().selectable(
                            selected=vehicle==option, role=Role.RadioButton, onClick={
                                select(option)
                            }).padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                            RadioButton(selected=vehicle==option,onClick=null)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(option.title,style=MaterialTheme.typography.titleMedium)
                                Text(option.summary,style=MaterialTheme.typography.bodySmall)
                                Text("Alert target · ${option.warningLead(wet)} s",style=MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                Text("Standard driving routes only. Check road restrictions, height and weight limits. No emergency access or traffic priority.",
                    style=MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton={ TextButton(onClick={dismiss()}) { Text("Close") } }
    )
}
