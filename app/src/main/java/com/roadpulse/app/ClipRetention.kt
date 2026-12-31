package com.roadpulse.app

internal object ClipRetention {
    fun shouldDelete(optedInAtQueue: Boolean, stillEnabled: Boolean, isProtected: Boolean,
                     sameSession: Boolean, status: String, tripId: Int?): Boolean =
        optedInAtQueue && stillEnabled && !isProtected && sameSession &&
            status == "done" && (tripId ?: 0) > 0
}
