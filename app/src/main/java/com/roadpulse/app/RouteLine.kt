package com.roadpulse.app

import kotlin.math.*

internal data class NavPoint(val lat: Double, val lon: Double)
internal data class Match(val along: Double, val gap: Double)
internal class RouteLine(val path: List<NavPoint>) {
    private val scale = 111195 * cos(Math.toRadians(path.first().lat))
    private fun x(p: NavPoint) = p.lon * scale
    private fun y(p: NavPoint) = p.lat * 111195
    val lengths = DoubleArray(path.size)
    init {
        for (i in 1..path.lastIndex) {
            val a = path[i-1]; val b = path[i]
            lengths[i] = lengths[i-1] + hypot(x(b)-x(a), y(b)-y(a))
        }
    }
    fun match(p: NavPoint, heading: Double? = null, previous: Double? = null): Match {
        var best = Match(0.0, Double.POSITIVE_INFINITY)
        var score = Double.POSITIVE_INFINITY
        for (i in 1..path.lastIndex) {
            val a = path[i-1]; val b = path[i]
            val dx = x(b)-x(a); val dy = y(b)-y(a)
            val len = lengths[i]-lengths[i-1]
            if (len < .01) continue
            if (heading != null && cos(atan2(dx,dy)-Math.toRadians(heading)) < 0.0) continue
            val px = x(p)-x(a); val py = y(p)-y(a)
            val t = ((px*dx+py*dy)/(len*len)).coerceIn(0.0,1.0)
            val gap = hypot(px-t*dx,py-t*dy)
            val along = lengths[i-1]+len*t
            val cost = gap + min(20.0, abs(along-(previous ?: 0.0))*.02)
            if (cost < score) { score = cost; best = Match(along,gap) }
        }
        return best
    }
}
internal fun hazardZones(offsets:List<Double>):List<Pair<Double,Int>> {
    val zones=mutableListOf<Pair<Double,Int>>()
    for (point in offsets.sorted()) {
        val prior=zones.lastOrNull()
        if(prior!=null && point-prior.first<=150.0)
            zones[zones.lastIndex]=prior.first to prior.second+1
        else zones.add(point to 1)
    }
    return zones.filter { it.second>=2 }
}

internal fun ahead(fix: Match, hazards: List<Double>, speed: Double, lead:Int=8): Int? {
    if (fix.gap > 22 || speed < 1.5) return null
    val limit = (speed*lead).coerceIn(if(lead>11) 90.0 else 60.0,if(lead>11) 350.0 else 250.0)
    return hazards.firstOrNull { it-fix.along in 5.0..limit }?.let { (it-fix.along).roundToInt() }
}


// Require sustained motion away from the route. A stopped vehicle can be far
// from the snapped road (a car park, building, or private driveway).
internal class RerouteGate {
    private var since = -1L
    private var last = -1L
    private var retryAt = 0L
    fun reset() { since = -1L; last = -1L }
    fun requested(now:Long) { reset(); retryAt = now + 45000L }
    fun update(now:Long,gap:Double,speed:Double,accuracy:Double):Boolean {
        if (speed < 2.0 || accuracy > 20.0 || gap <= 30.0 || now < retryAt) {
            reset()
            return false
        }
        if (last < 0 || now-last>3500 || now<last) since=now
        last=now
        return now-since>=6000
    }
}
internal fun RouteLine.reportOffsets(points:List<NavPoint>) =
    points.mapNotNull { match(it).takeIf { m -> m.gap<=14 }?.along }.sorted()

internal data class RouteScore(val reports:Int,val minutes:Int,val risk:Double=0.0)
internal fun bestChoice(scores:List<RouteScore>):Int =
    scores.indices.minWithOrNull(compareBy<Int>({scores[it].reports},{scores[it].minutes})) ?: 0

internal fun mapNight(mode:String,systemDark:Boolean)=when(mode){ "Dark"->true; "Light"->false; else->systemDark }
