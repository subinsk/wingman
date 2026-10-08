package com.wingman.app.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Where location permission stands, for the UI's two-step request. */
enum class LocationPermissionState {
    /** Nothing granted: ask for [LocationHelper.FOREGROUND] (fine and coarse together). */
    NONE,

    /** Only approximate: geofences would be approximate too; ask again for precise. */
    APPROXIMATE,

    /** Precise while in use: now ask for [LocationHelper.BACKGROUND] on its own ("Allow all the time"). */
    FOREGROUND,

    /** Precise, all the time: location reminders work. */
    BACKGROUND,
}

/**
 * Location permission and "use my current location" for the location-reminder UI. No maps and no network: the place
 * is the phone's current location or coordinates typed by hand ([com.wingman.app.domain.location.parseCoordinates]).
 */
@Singleton
class LocationHelper @Inject constructor(@ApplicationContext private val context: Context) {

    fun permissionState(): LocationPermissionState = stateOf(context)

    /**
     * The label Android uses for the background option ("Allow all the time"), for the explainer shown before the
     * second request (which opens a settings page on Android 11+).
     */
    fun backgroundOptionLabel(): String =
        context.packageManager.backgroundPermissionOptionLabel.toString().ifBlank { "Allow all the time" }

    /** Location services are switched on (geofences need them). */
    fun locationEnabled(): Boolean = context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true

    /**
     * The phone's location now (high accuracy, up to [timeoutMs]; a fix up to a minute old is fine), or null when
     * there's no permission, location is off, or no fix came in time.
     */
    @SuppressLint("MissingPermission") // Checked first.
    suspend fun currentLocation(timeoutMs: Long = CURRENT_LOCATION_TIMEOUT_MS): Location? {
        if (!context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !context.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) {
            return null
        }
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setDurationMillis(timeoutMs)
            .setMaxUpdateAgeMillis(MAX_FIX_AGE_MS)
            .build()
        val cancel = CancellationTokenSource()
        return try {
            withTimeoutOrNull(timeoutMs + GRACE_MS) {
                LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(request, cancel.token).awaitTask()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            cancel.cancel()
        }
    }

    companion object {
        /** Step 1: requested together (fine alone is ignored on some Android 12 builds). */
        val FOREGROUND = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

        /** Step 2, only after step 1 is granted, on its own (asking for both at once grants neither). */
        const val BACKGROUND = Manifest.permission.ACCESS_BACKGROUND_LOCATION

        const val CURRENT_LOCATION_TIMEOUT_MS = 15_000L
        private const val MAX_FIX_AGE_MS = 60_000L
        private const val GRACE_MS = 2_000L

        fun stateOf(context: Context): LocationPermissionState {
            val fine = context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            val coarse = context.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            val background = context.hasPermission(BACKGROUND)
            return when {
                fine && background -> LocationPermissionState.BACKGROUND
                fine -> LocationPermissionState.FOREGROUND
                coarse -> LocationPermissionState.APPROXIMATE
                else -> LocationPermissionState.NONE
            }
        }

        /** Geofences can be registered: precise location, all the time. */
        fun canGeofence(context: Context): Boolean = stateOf(context) == LocationPermissionState.BACKGROUND
    }
}
