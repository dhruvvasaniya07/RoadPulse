package com.roadpulse.app

import kotlin.math.*

// Map preferences only. Sensor calibration uses VehicleType and Prefs.vehicle.
internal enum class NavigationProfile(val title:String, val penalty:Int, val lead:Int, val summary:String) {
    TwoWheeler("Two-wheeler",45,11,"Strongest preference for fewer hazards"),
    Car("Car / SUV / Van",12,8,"Balance time and reported hazards"),
    Heavy("Heavy vehicle",25,12,"Prefer smoother routes"),
    Emergency("Emergency vehicle",0,12,"Fastest option with early alerts");

    fun warningLead(wet:Boolean) = lead + if(wet) 5 else 0

    companion object {
        fun restore(saved:String?): NavigationProfile = when(saved) {
            "Motorcycle" -> TwoWheeler
            "Van" -> Car
            else -> entries.firstOrNull { it.name == saved } ?: Car
        }
    }
}

data class RoadEvidence(val confirmed:Boolean,val impact:Boolean,val ageDays:Double) {
    val weight:Double get() = (if(confirmed) 1.0 else 0.45) * (if(impact) 1.35 else 1.0) *
        (if(ageDays<0) 0.5 else 0.5.pow(ageDays/90))
}

internal fun roadIndex(metres:Double, points:List<RoadEvidence>):Int? {
    if(!metres.isFinite() || metres<100 || points.none { it.ageDays in 0.0..90.0 }) return null
    return (100 / (1+points.sumOf { it.weight } / (5*max(0.5,metres/1000)))).roundToInt().coerceIn(0,99)
}

internal fun profileCost(seconds:Double,risk:Double,profile:NavigationProfile,wet:Boolean) =
    seconds + risk*profile.penalty*(if(wet) 1.7 else 1.0)
