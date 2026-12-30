package com.roadpulse.app

import kotlin.math.ceil
import kotlin.math.exp

/** Blend recent pace with the provider estimate. Limit how much a single road can change the whole trip. */
internal class RoutePace {
    private var last:Long? = null
    private var elapsed=0.0
    private var average=0.0
    private var factor=1.0
    fun clear() { last=null; elapsed=0.0; average=0.0; factor=1.0 }
    fun sample(ms:Long, speed:Double, baseline:Double):Double {
        if(!speed.isFinite() || speed !in 0.0..65.0 || !baseline.isFinite() || baseline<=0) return factor
        val previous=last
        if(previous!=null && ms<=previous) return factor
        if(previous==null || ms-previous>10000) {
            clear()
            last=ms
            average=baseline
            return factor
        }
        val dt=(ms-previous)/1000.0
        last=ms
        elapsed+=dt
        average+=(speed-average)*(1-exp(-dt/40.0))
        val confidence=((elapsed-10)/60).coerceIn(0.0,1.0)
        val ratio=(baseline/average.coerceAtLeast(0.5)).coerceIn(0.65,1.8)
        factor=1.0+(ratio-1.0)*confidence*0.6
        return factor
    }
}

internal fun secondsLeft(seconds:Double,total:Double,left:Double,factor:Double):Double =
    if(left<=20 || total<=0) 0.0 else seconds*(left/total).coerceIn(0.0,1.0)*factor

internal fun durationLabel(seconds:Double):String {
    val minutes=ceil(seconds/60).toInt()
    return when {
        minutes<=0 -> "Arrived"
        minutes<60 -> "$minutes min"
        minutes%60==0 -> "${minutes/60} hr"
        else -> "${minutes/60} hr ${minutes%60} min"
    }
}
