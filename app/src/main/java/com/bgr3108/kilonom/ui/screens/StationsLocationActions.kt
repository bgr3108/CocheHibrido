package com.bgr3108.kilonom.ui.screens

import android.Manifest
import android.os.Build
import android.os.SystemClock
import android.view.ContextThemeWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.locationbutton.LocationButton
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.bgr3108.kilonom.R
import com.bgr3108.kilonom.chargers.StationsContentType
import com.bgr3108.kilonom.stations.MAX_LAST_KNOWN_LOCATION_AGE
import com.bgr3108.kilonom.stations.StationLocationAccess
import com.bgr3108.kilonom.stations.StationLocationFix
import com.bgr3108.kilonom.stations.StationLocationProvider
import com.bgr3108.kilonom.stations.StationsViewMode
import com.bgr3108.kilonom.stations.findActivity
import com.bgr3108.kilonom.viewmodel.StationsLocationReading
import com.bgr3108.kilonom.viewmodel.StationsViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class StationsLocationActions(
    val locating: Boolean,
    val message: String?,
    val offerSettings: Boolean,
    val openSettings: () -> Unit,
    val approximate: (Boolean) -> Unit,
    val precise: () -> Unit
)

/** Per visible source/mode. Leaving this composition cancels in-flight location work. */
@Composable
internal fun rememberStationsLocationActions(
    viewModel: StationsViewModel,
    source: StationsContentType,
    mode: StationsViewMode,
    permissionRequested: Boolean
): StationsLocationActions {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var pendingPermission by remember(mode) { mutableStateOf<Boolean?>(null) }
    var readJob by remember { mutableStateOf<Job?>(null) }
    var locating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var offerSettings by remember { mutableStateOf(false) }

    DisposableEffect(lifecycle, mode) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) readJob?.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            readJob?.cancel()
        }
    }

    fun read(access: StationLocationAccess, nearby: Boolean) {
        if (readJob?.isCompleted == false || !viewModel.isCurrentLocationDestination(source, mode)) return
        locating = true
        readJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                lifecycle.withResumed {
                    // Await the return from the permission dialog before requesting a fix.
                }
                if (!viewModel.isCurrentLocationDestination(source, mode)) return@launch
                message = null
                offerSettings = false
                val permissions = StationLocationProvider.permissions(context)
                val legacy = access == StationLocationAccess.APPROXIMATE && permissions.fine
                val fix = when {
                    legacy -> viewModel.recentApproximateLocation().takeIf { permissions.coarse }
                    access == StationLocationAccess.APPROXIMATE -> StationLocationProvider.requestApproximate(context)
                    else -> StationLocationProvider.requestFromLocationButton(context)
                }
                if (!viewModel.isCurrentLocationDestination(source, mode) ||
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                if (fix == null) {
                    if (legacy) viewModel.invalidateLocation(StationLocationAccess.PRECISE)
                    offerSettings = legacy
                    message = if (legacy) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            "Ya tienes acceso preciso. Para buscar con ubicación aproximada, desactiva «Usar ubicación precisa» en Ajustes o elige una zona."
                        } else {
                            "Android tiene un permiso de ubicación anterior. Puedes revisarlo en Ajustes o elegir una zona."
                        }
                    } else "No se ha podido obtener tu ubicación. Puedes reintentar o elegir una zona."
                    return@launch
                }
                val currentPermissions = StationLocationProvider.permissions(context)
                if ((!legacy && !currentPermissions.allows(access)) || (legacy && !currentPermissions.coarse)) return@launch
                viewModel.updateCurrentLocation(fix, SystemClock.elapsedRealtimeNanos())
                if (nearby) {
                    if (source == StationsContentType.FUEL) viewModel.useNearbyStations() else viewModel.useNearbyChargers()
                }
            } finally {
                locating = false
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val nearby = pendingPermission
        pendingPermission = null
        if (nearby != null && viewModel.isCurrentLocationDestination(source, mode)) {
            if (allowed) read(StationLocationAccess.APPROXIMATE, nearby)
            else {
                message = "No se ha concedido ubicación. Puedes elegir una zona."
                offerSettings = StationLocationProvider.isPermissionPermanentlyDenied(context, true)
            }
        }
    }
    return StationsLocationActions(
        locating = locating,
        message = message,
        offerSettings = offerSettings,
        openSettings = { context.startActivity(StationLocationProvider.createAppLocationSettingsIntent(context)) },
        approximate = { nearby ->
            if (pendingPermission == null && readJob?.isCompleted != false && viewModel.isCurrentLocationDestination(source, mode)) {
                val permissions = StationLocationProvider.permissions(context)
                if (permissions.coarse || permissions.fine) read(StationLocationAccess.APPROXIMATE, nearby)
                else {
                    if (StationLocationProvider.isPermissionPermanentlyDenied(context, permissionRequested)) offerSettings = true
                    pendingPermission = nearby
                    viewModel.markLocationPermissionRequested()
                    launcher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                }
            }
        },
        precise = { read(StationLocationAccess.PRECISE, nearby = true) }
    )
}

@Composable
internal fun StationsLocationLifetime(viewModel: StationsViewModel, reading: StationsLocationReading?) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, viewModel, context) {
        fun validateGrants() {
            val permissions = StationLocationProvider.permissions(context)
            if (!permissions.coarse) viewModel.invalidateLocation(StationLocationAccess.APPROXIMATE)
            if (!permissions.fine) viewModel.invalidateLocation(StationLocationAccess.PRECISE)
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> validateGrants()
                Lifecycle.Event.ON_STOP -> viewModel.invalidateLocation(StationLocationAccess.PRECISE)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            viewModel.invalidateLocation(StationLocationAccess.PRECISE)
        }
    }
    LaunchedEffect(viewModel, reading) {
        if (reading?.fix?.access == StationLocationAccess.PRECISE) {
            // End our use of the fix on expiry of its own freshness, not on a guessed OS grant duration.
            val age = (SystemClock.elapsedRealtimeNanos() - reading.fix.elapsedRealtimeNanos).coerceAtLeast(0).nanoseconds
            val remaining = (MAX_LAST_KNOWN_LOCATION_AGE - age).coerceAtLeast(kotlin.time.Duration.ZERO)
            awaitPreciseLocationInvalidation(remaining) { StationLocationProvider.permissions(context).fine }
            viewModel.invalidateLocation(StationLocationAccess.PRECISE, reading.requestId)
        }
    }
}

/** Recheck permission state only (never location); Android does not expose a session-expiry callback. */
internal suspend fun awaitPreciseLocationInvalidation(
    maximumUse: kotlin.time.Duration,
    hasGrant: () -> Boolean
) {
    kotlinx.coroutines.withTimeoutOrNull(maximumUse) {
        while (hasGrant()) delay(1.seconds)
    }
}

@Composable
internal fun StationsLocationFeedback(actions: StationsLocationActions) {
    actions.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (actions.offerSettings) TextButton(onClick = actions.openSettings) { Text("Abrir ajustes de ubicación") }
}

internal fun Double.toStationDistanceLabel(fix: StationLocationFix): String {
    val accuracy = fix.accuracyMeters?.toDouble() ?: 2_000.0
    if (fix.access == StationLocationAccess.PRECISE && accuracy < 100.0) {
        return "Distancia aproximada: ${toDisplayDistance()}"
    }
    val stepKm = ceil(accuracy / 1_000.0).coerceAtLeast(1.0)
    val steps = (this / 1_000.0 / stepKm).roundToInt()
    return if (steps == 0) "Distancia estimada: menos de ${stepKm.toInt()} km"
    else "Distancia estimada: ${(steps * stepKm).toInt()} km"
}

@Composable
internal fun StationsPreciseLocationButton(onGranted: () -> Unit) {
    if (Build.VERSION.SDK_INT < 37) return
    val context = LocalContext.current
    val activity = context.findActivity() ?: return
    var feedback by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    if (failed) {
        Text("El botón de precisión no está disponible. Puedes usar ubicación aproximada o elegir una zona.",
            style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { failed = false }) { Text("Reintentar botón de precisión") }
        return
    }
    val primary = MaterialTheme.colorScheme.primary.toArgb()
    val onPrimary = MaterialTheme.colorScheme.onPrimary.toArgb()
    val buttonHeight = (48f + 16f * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
    AndroidView(
        factory = {
            LocationButton(ContextThemeWrapper(activity, R.style.Theme_EcoHybrid)).apply {
                parentActivity = activity
                setTextType(LocationButton.TEXT_TYPE_USE_PRECISE_LOCATION)
                setOnErrorListener {
                    if (isAttachedToWindow && !failed) { failed = true; feedback = null }
                }
            }
        },
        modifier = Modifier.fillMaxWidth().height(buttonHeight),
        onRelease = {
            it.setOnPermissionResultListener(null)
            it.setOnErrorListener(null)
        },
        update = {
            it.setOnPermissionResultListener { allowed ->
                if (it.isAttachedToWindow && !failed) {
                    feedback = if (allowed) null else "No se ha concedido ubicación precisa."
                    if (allowed) onGranted()
                }
            }
            it.setBackgroundColor(primary)
            it.setTextColor(onPrimary)
            it.setIconTint(onPrimary)
        }
    )
    feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
