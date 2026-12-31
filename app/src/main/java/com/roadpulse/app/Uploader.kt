package com.roadpulse.app

import android.content.Context
import android.os.SystemClock
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

object Uploader {
    fun enqueue(ctx: Context, trip: LocalTrip, replace: Boolean = false) {
        val owner = tripOwner(Session.token) ?: return
        if (!Session.consentOk || trip.dir.name != owner) return
        val st = trip.state()
        if (st.status == "done") return
        if (st.status == "not_uploaded" || st.status == "error") trip.saveState(st.copy(status = "queued", error = ""))
        val net = if (Prefs.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val req = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(workDataOf("owner" to owner, "name" to trip.name,
                "deleteUploaded27" to (Prefs.deleteUploaded(owner) && !trip.protectionFile.exists())))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(net).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag("upload").build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("upload_${owner}_${trip.name}", if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
    }

    /** Try again from scratch (after a failure the server already reported). */
    fun retry(ctx: Context, trip: LocalTrip) {
        trip.saveState(TripState(status = "queued"))
        enqueue(ctx, trip, replace = true)
    }

    fun syncAll(ctx: Context) {
        localTrips(ctx).filter { it.state().status != "done" }.forEach { t ->
            val s = t.state().status
            if (s == "error") retry(ctx, t) else enqueue(ctx, t, replace = false)
        }
    }
}

class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo = Notifs.uploadInfo(applicationContext, "Preparing upload…")

    override suspend fun doWork(): Result {
        val name = inputData.getString("name") ?: return Result.failure()
        val token = Session.token
        val owner = tripOwner(token) ?: return Result.failure()
        if (owner != inputData.getString("owner") || !Session.consentOk) return Result.failure()
        val trip = LocalTrip(tripsDir(applicationContext, owner), name)
        if (!trip.video.exists()) return Result.success()
        if (!Session.loggedIn) {
            trip.saveState(trip.state().copy(status = "error", error = "Sign in to upload this trip."))
            return Result.failure()
        }
        try { setForeground(Notifs.uploadInfo(applicationContext, "Uploading ${trip.meta().title}")) } catch (_: Exception) { /* allowed to fail in the background */ }

        var st = trip.state()
        return try {
            withContext(Dispatchers.IO) {
                if (st.jobId.isEmpty() || st.status == "queued" || st.status == "uploading") {
                    st = TripState(status = "uploading", progress = 0f)
                    trip.saveState(st)
                    var last = 0L
                    val job = uploadWithCopy(applicationContext, trip, {
                        trip.saveState(st.copy(error = PREPARING_COPY))
                    }) { ready ->
                        if (Session.token != token || !Session.consentOk) throw kotlinx.coroutines.CancellationException()
                        if (ready !== trip) trip.saveState(st)
                        Api.upload(ready, token) { p ->
                            val now = SystemClock.elapsedRealtime()
                            if (now - last > 800) { last = now; trip.saveState(st.copy(progress = p)) }
                        }
                    }
                    st = TripState(status = "analysing", jobId = job)
                    trip.saveState(st)
                }
                while (true) {
                    if (Session.token != token || !Session.consentOk) return@withContext Result.failure()
                    val j = try { Api.job(st.jobId, token) } catch (e: ApiException) {
                        if (e.code == 404) { trip.saveState(TripState(status = "error", error = "The server forgot this upload. Tap Retry.")); return@withContext Result.failure() }
                        throw e
                    }
                    when (j.status) {
                        "done" -> {
                            val n = j.potholes ?: 0
                            trip.saveState(TripState(status = "done", progress = 1f, jobId = st.jobId, found = n, potholes = n, tripId = j.tripId ?: 0))
                            Notifs.result(applicationContext, name.hashCode(), "Trip analysed", "$n pothole(s) found · ${trip.meta().title}")
                            synchronized(ClipRetention) {
                                if (ClipRetention.shouldDelete(
                                        inputData.getBoolean("deleteUploaded27", false),
                                        Prefs.deleteUploaded(owner), trip.protectionFile.exists(),
                                        Session.token == token && Session.consentOk && !isStopped,
                                        j.status, j.tripId)) {
                                    // Only the app-owned local copy and its companion files.
                                    if (trip.video.delete()) trip.delete()
                                }
                            }
                            return@withContext Result.success()
                        }
                        "error" -> {
                            trip.saveState(TripState(status = "error", error = j.error.ifEmpty { "The server could not analyse this video." }))
                            return@withContext Result.failure()
                        }
                        else -> {
                            val s2 = st.copy(status = "analysing", progress = j.progress.toFloat(), found = j.found)
                            if (s2 != trip.state()) trip.saveState(s2)
                        }
                    }
                    delay(3000)
                }
                @Suppress("UNREACHABLE_CODE") Result.success()
            }
        } catch (e: ShrinkFailure) {
            trip.saveState(TripState(status = "error", error = e.message.orEmpty()))
            Result.failure()
        } catch (e: ApiException) {
            if (e.code == 401) {
                if (Session.token == token) Session.signOut()
                trip.saveState(TripState(status = "error", error = "Your session ended. Sign in and tap Retry."))
                Result.failure()
            } else if (e.code in 500..599 || e.code == 408 || e.code == 429) {
                trip.saveState(st.copy(status = if (st.jobId.isEmpty()) "queued" else "analysing", error = "Server busy, will retry…"))
                Result.retry()
            } else {
                trip.saveState(TripState(status = "error", error = e.message ?: "Upload rejected."))
                Result.failure()
            }
        } catch (e: IOException) {
            trip.saveState(TripState(status = if (st.jobId.isEmpty()) "queued" else "analysing", jobId = st.jobId, error = friendlyError(e) + " Will retry."))
            Result.retry()
        }
    }
}
