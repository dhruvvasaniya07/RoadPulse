package com.roadpulse.app

import android.app.Application

class RoadPulseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Session.load()
        Notifs.channels(this)
    }
}
