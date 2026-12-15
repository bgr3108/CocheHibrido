package com.bgr3108.kilonom.stations

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.suspendCancellableCoroutine

object StationLocationProvider {
    internal fun permissions(context: Context) = StationLocationPermissions(
        coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED,
        fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    )

    /**
     * Android does not expose a dedicated permanent-denial result. Once a request has been made,
     * the absence of both rationale prompts means the user must change it in system settings.
     */
    fun isPermissionPermanentlyDenied(context: Context, wasRequested: Boolean): Boolean {
        val activity = context.findActivity() ?: return false
        return wasRequested && !permissions(context).coarse &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    fun createAppLocationSettingsIntent(context: Context): Intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null)
    )

    /**
     * Requests one current position only after an explicit user action. The result is intentionally
     * not persisted: it is used solely to sort and display approximate station distances.
     */
    internal suspend fun requestApproximate(context: Context): StationLocationFix? =
        requestCurrentLocation(context, StationLocationAccess.APPROXIMATE)

    /** Only the official API 37 button's accepted callback may call this entry point. */
    internal suspend fun requestFromLocationButton(context: Context): StationLocationFix? =
        requestCurrentLocation(context, StationLocationAccess.PRECISE)

    private suspend fun requestCurrentLocation(context: Context, access: StationLocationAccess): StationLocationFix? {
        fun allowed() = permissions(context).allows(access)
        if (!allowed()) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val precise = access == StationLocationAccess.PRECISE
        val last = if (precise) null else try {
            manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.toStationFix(access)
                ?.takeIf { allowed() && it.isFresh() }
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null // Some devices do not expose a network provider.
        }
        // A more recent network reading must not silently win over the explicit GPS request.
        val providers = locationProviderOrder(
            hasFinePermission = precise,
            networkEnabled = manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER),
            gpsEnabled = manager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        )
        return resolveStationLocation(last) {
            providers.firstNotNullOfOrNull { provider -> requestSingleLocation(context, manager, provider, access) }
        }
    }

    private suspend fun requestSingleLocation(
        context: Context,
        manager: LocationManager,
        provider: String,
        access: StationLocationAccess
    ): StationLocationFix? = withTimeoutOrNull(LOCATION_REQUEST_TIMEOUT) {
        if (!permissions(context).allows(access)) return@withTimeoutOrNull null
        suspendCancellableCoroutine { continuation ->
            val cancellation = CancellationSignal()
            continuation.invokeOnCancellation { cancellation.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(
                    manager,
                    provider,
                    cancellation,
                    ContextCompat.getMainExecutor(context)
                ) { location ->
                    if (continuation.isActive) {
                        continuation.resume(
                            if (permissions(context).allows(access)) {
                                location?.toStationFix(access)?.takeIf { it.isFresh() }
                            } else null
                        )
                    }
                }
            } catch (_: SecurityException) {
                // The user may revoke a runtime grant after the check above.
                if (continuation.isActive) continuation.resume(null)
            } catch (_: IllegalArgumentException) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    private val LOCATION_REQUEST_TIMEOUT = 8.seconds
}

enum class StationLocationAccess { APPROXIMATE, PRECISE }

data class StationLocationFix(
    val coordinates: StationCoordinates,
    val accuracyMeters: Float?,
    val access: StationLocationAccess,
    val elapsedRealtimeNanos: Long
) {
    internal fun isFresh(now: Long = SystemClock.elapsedRealtimeNanos()): Boolean =
        isLastKnownLocationFresh(elapsedRealtimeNanos, now)
}

internal data class StationLocationPermissions(val coarse: Boolean, val fine: Boolean) {
    fun allows(access: StationLocationAccess): Boolean = when (access) {
        StationLocationAccess.APPROXIMATE -> coarse && !fine
        StationLocationAccess.PRECISE -> fine
    }
}

private fun android.location.Location.toStationFix(access: StationLocationAccess): StationLocationFix? =
    StationCoordinates(latitude, longitude).takeIf(StationCoordinates::isValid)?.let { coordinates ->
        StationLocationFix(
            coordinates,
            accuracy.takeIf { hasAccuracy() && it.isFinite() && it > 0 },
            access,
            elapsedRealtimeNanos
        )
    }
/**
 * A nearby search starts at a 10 km radius, so a two-minute fix is recent enough to avoid an
 * unnecessary request while remaining conservative for a user who may have travelled by car.
 */
internal val MAX_LAST_KNOWN_LOCATION_AGE: Duration = 2.minutes

/** A monotonic timestamp avoids reusing a reading incorrectly after a wall-clock change. */
internal fun isLastKnownLocationFresh(
    locationElapsedRealtimeNanos: Long,
    nowElapsedRealtimeNanos: Long,
    maximumAge: Duration = MAX_LAST_KNOWN_LOCATION_AGE
): Boolean {
    if (locationElapsedRealtimeNanos <= 0L || nowElapsedRealtimeNanos <= 0L) return false
    if (nowElapsedRealtimeNanos < locationElapsedRealtimeNanos) return false
    return nowElapsedRealtimeNanos - locationElapsedRealtimeNanos <= maximumAge.inWholeNanoseconds
}

/** A stale reading is never a fallback: the current one-shot request decides the final result. */
internal suspend fun <T> resolveStationLocation(
    freshLastKnown: T?,
    requestCurrentLocation: suspend () -> T?
): T? = freshLastKnown ?: requestCurrentLocation()

/** Coarse permission can use network location; GPS is attempted only with fine permission. */
internal fun locationProviderOrder(
    hasFinePermission: Boolean,
    networkEnabled: Boolean,
    gpsEnabled: Boolean
): List<String> = buildList {
    if (hasFinePermission && gpsEnabled) add(LocationManager.GPS_PROVIDER)
    if (networkEnabled) add(LocationManager.NETWORK_PROVIDER)
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
