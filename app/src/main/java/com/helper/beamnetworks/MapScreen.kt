package com.helper.beamnetworks

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavController
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.helper.beamnetworks.ui.components.PrimaryButton
import com.helper.beamnetworks.ui.components.SecondaryButton
import com.helper.beamnetworks.ui.screens.customers.GreenButton
import com.helper.beamnetworks.ui.theme.BeamColors
import com.helper.beamnetworks.ui.theme.BeamShapes
import com.helper.beamnetworks.ui.theme.BeamType
import kotlinx.coroutines.delay
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.util.Locale

/** A fix is "exact enough" at this accuracy (metres), so the search stops early. */
private const val GOOD_ACCURACY_M = 10f

/** The search for a precise fix gives up after this long and uses the best one found. */
private const val SEARCH_MILLIS = 20_000L

/** Closest zoom the OpenStreetMap tiles offer, roughly a building. */
private const val EXACT_ZOOM = 19.0

private sealed interface PinState {
    data object Searching : PinState

    /** [accuracy] is in metres, or null when the person moved the pin by hand. */
    data class Found(val point: GeoPoint, val accuracy: Float?) : PinState

    data class Failed(val reason: String) : PinState
}

/**
 * Picks a location. It finds the phone's exact GPS position by itself, zooms the map right in on
 * it and asks the person to confirm. Tapping the map moves the pin if the fix is a few metres out.
 * The result goes back to the previous screen as "lat,lng" under `picked_location`.
 */
@OptIn(ExperimentalPermissionsApi::class)
@SuppressLint("MissingPermission")
@Composable
fun MapScreen(navController: NavController) {
    val context = LocalContext.current
    val permissions = rememberMultiplePermissionsState(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    var state by remember { mutableStateOf<PinState>(PinState.Searching) }
    // Bumped to search again
    var attempt by remember { mutableIntStateOf(0) }
    var askToEnable by remember { mutableStateOf(false) }
    // True while the phone is still looking for a better fix; set once the pin is moved by hand
    var searching by remember { mutableStateOf(true) }
    var movedByHand by remember { mutableStateOf(false) }
    val mapView = remember {
        Configuration.getInstance().userAgentValue = context.packageName
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(16.0)
            controller.setCenter(GeoPoint(-1.236348, 36.92635)) // until the phone's position is known
        }
    }
    DisposableEffect(Unit) { onDispose { mapView.onDetach() } }

    // Ask for permission as soon as the screen opens
    LaunchedEffect(Unit) { if (!permissions.allPermissionsGranted) permissions.launchMultiplePermissionRequest() }

    // Look for the best GPS fix
    val granted = permissions.allPermissionsGranted
    DisposableEffect(granted, attempt) {
        if (!granted) return@DisposableEffect onDispose { }
        if (!locationEnabled(context)) {
            askToEnable = true
            state = PinState.Failed("Location is switched off on this phone.")
            return@DisposableEffect onDispose { }
        }
        state = PinState.Searching
        searching = true
        movedByHand = false
        val client = LocationServices.getFusedLocationProviderClient(context)
        var best: android.location.Location? = null
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val fix = result.lastLocation ?: return
                if (movedByHand) return
                if (best == null || fix.accuracy < best!!.accuracy) best = fix
                best?.let { b ->
                    val point = GeoPoint(b.latitude, b.longitude)
                    // Show each improvement straight away so the person sees it closing in
                    state = PinState.Found(point, b.accuracy)
                    if (b.accuracy <= GOOD_ACCURACY_M) {
                        searching = false
                        client.removeLocationUpdates(this)
                    }
                }
            }
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000L)
            .setMinUpdateIntervalMillis(500L)
            .setDurationMillis(SEARCH_MILLIS)
            .build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        onDispose { client.removeLocationUpdates(callback) }
    }
    // Nothing found before the search ended
    LaunchedEffect(granted, attempt) {
        if (!granted) return@LaunchedEffect
        delay(SEARCH_MILLIS + 1_500)
        searching = false
        if (state is PinState.Searching) state = PinState.Failed("Couldn't get a GPS fix. Go outside or near a window and try again.")
    }

    // Keep the map and pin on the current state
    LaunchedEffect(state) {
        val found = state as? PinState.Found ?: return@LaunchedEffect
        showPin(mapView, found.point, found.accuracy) { moved ->
            movedByHand = true
            searching = false
            state = PinState.Found(moved, null)
        }
        mapView.controller.animateTo(found.point, EXACT_ZOOM, 600L)
    }

    if (askToEnable) {
        AlertDialog(
            onDismissRequest = { askToEnable = false },
            title = { Text("Turn on location") },
            text = { Text("Switch on location services so the app can find the exact spot you are standing at.") },
            confirmButton = {
                TextButton(onClick = {
                    askToEnable = false
                    context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }) { Text("Open settings") }
            },
            dismissButton = { TextButton(onClick = { askToEnable = false }) { Text("Cancel") } },
        )
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp)
                .navigationBarsPadding()
                .background(BeamColors.Surface, BeamShapes.CardLarge)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val current = state
            when {
                !granted -> {
                    Text("Allow location access", style = BeamType.RowTitle)
                    Text("The app needs your phone's location to pick the exact spot.", style = BeamType.Small.copy(color = BeamColors.TextSecondary))
                    PrimaryButton("Allow location", { permissions.launchMultiplePermissionRequest() })
                }
                current is PinState.Found -> {
                    val accuracy = current.accuracy
                    Text("Confirm this location?", style = BeamType.SheetTitle)
                    Text(
                        String.format(Locale.US, "%.6f, %.6f", current.point.latitude, current.point.longitude),
                        style = BeamType.RowTitle,
                    )
                    Text(
                        when {
                            accuracy == null -> "You moved the pin by hand."
                            accuracy <= GOOD_ACCURACY_M -> "Exact: accurate to about ${accuracy.toInt().coerceAtLeast(1)} m."
                            accuracy <= 30f -> "Accurate to about ${accuracy.toInt()} m. Tap the map to move the pin, or locate again."
                            else -> "Only accurate to about ${accuracy.toInt()} m. Move to open sky and tap Locate again, or tap the map to place the pin yourself."
                        } + if (searching && accuracy != null && accuracy > GOOD_ACCURACY_M) " Still improving…" else "",
                        style = BeamType.Small.copy(color = if (accuracy != null && accuracy > 30f) BeamColors.Warning else BeamColors.TextSecondary),
                    )
                    GreenButton("Confirm location", {
                        navController.previousBackStackEntry?.savedStateHandle
                            ?.set("picked_location", String.format(Locale.US, "%.6f,%.6f", current.point.latitude, current.point.longitude))
                        navController.popBackStack()
                    }, height = 52.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { SecondaryButton("Locate again", { attempt++ }, bold = true) }
                        Box(Modifier.weight(1f)) { SecondaryButton("Cancel", { navController.popBackStack() }) }
                    }
                }
                current is PinState.Failed -> {
                    Text("Can't find your location", style = BeamType.RowTitle)
                    Text(current.reason, style = BeamType.Small.copy(color = BeamColors.TextSecondary), textAlign = TextAlign.Start)
                    PrimaryButton("Try again", { attempt++ })
                    SecondaryButton("Cancel", { navController.popBackStack() })
                }
                else -> {
                    Text("Finding your exact location…", style = BeamType.RowTitle)
                    Text("Stay where you are. This takes a few seconds outdoors.", style = BeamType.Small.copy(color = BeamColors.TextSecondary))
                    SecondaryButton("Cancel", { navController.popBackStack() })
                }
            }
        }
    }
}

/** Puts one pin (and the accuracy circle) on the map; tapping the map moves the pin. */
private fun showPin(map: MapView, point: GeoPoint, accuracy: Float?, onMoved: (GeoPoint) -> Unit) {
    map.overlays.clear()
    map.overlays.add(
        MapEventsOverlay(
            object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                    p?.let(onMoved)
                    return true
                }

                override fun longPressHelper(p: GeoPoint?): Boolean = false
            },
        ),
    )
    if (accuracy != null && accuracy > 3f) {
        map.overlays.add(
            Polygon(map).apply {
                points = Polygon.pointsAsCircle(point, accuracy.toDouble())
                fillPaint.color = BeamColors.Primary.copy(alpha = 0.15f).toArgb()
                outlinePaint.color = BeamColors.Primary.copy(alpha = 0.5f).toArgb()
                outlinePaint.strokeWidth = 2f
            },
        )
    }
    map.overlays.add(
        Marker(map).apply {
            position = point
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(BeamColors.Accent.toArgb())
                setStroke(6, android.graphics.Color.WHITE)
                setSize(48, 48)
            }
        },
    )
    map.invalidate()
}

private fun locationEnabled(context: Context): Boolean {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
}
