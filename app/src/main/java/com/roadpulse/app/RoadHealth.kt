package com.roadpulse.app

import kotlin.math.*

internal enum class VehicleProfile(val title:String,val penalty:Int,val lead:Int) {
    Car("Car",12,8), Motorcycle("Motorcycle",45,11), Van("Van",25,10)
}

data class RoadEvidence(val confirmed:Boolean,val impact:Boolean,val ageDays:Double) {
    val weight:Double get() = (if(confirmed) 1.0 else 0.45) * (if(impact) 1.35 else 1.0) *
        (if(ageDays<0) 0.5 else 0.5.pow(ageDays/90))
}

internal fun roadIndex(metres:Double, points:List<RoadEvidence>):Int? {
    if(!metres.isFinite() || metres<100 || points.none { it.ageDays in 0.0..90.0 }) return null
    return (100 / (1+points.sumOf { it.weight } / (5*max(0.5,metres/1000)))).roundToInt().coerceIn(0,99)
}

internal fun profileCost(seconds:Double,risk:Double,profile:VehicleProfile,wet:Boolean) =
    seconds + risk*profile.penalty*(if(wet) 1.7 else 1.0)
