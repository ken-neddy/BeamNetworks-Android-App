package com.helper.beamnetworks.ui.screens.customers

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.net.Uri
import androidx.core.net.toUri
import com.helper.beamnetworks.data.Customer
import com.helper.beamnetworks.ui.components.BeamCard
import com.helper.beamnetworks.ui.components.InfoRow
import com.helper.beamnetworks.ui.components.ListCard
import com.helper.beamnetworks.ui.components.PrimaryButton
import com.helper.beamnetworks.ui.components.SecondaryButton
import com.helper.beamnetworks.ui.theme.BeamColors
import com.helper.beamnetworks.ui.theme.BeamShapes
import com.helper.beamnetworks.ui.theme.BeamType
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.util.Locale

internal fun LazyListScope.locationTab(vm: CustomerDetailViewModel, customer: Customer, onPickLocation: () -> Unit) {
    val f = vm.full
    val lat = f?.latitude?.toDoubleOrNull() ?: customer.latitude
    val lng = f?.longitude?.toDoubleOrNull() ?: customer.longitude
    val pin = if (lat != null && lng != null && !(lat == 0.0 && lng == 0.0)) GeoPoint(lat, lng) else null
    val rows = listOfNotNull(
        f?.city?.ifBlank { null }?.let { "County" to it },
        f?.subCounty?.ifBlank { null }?.let { "Sub-county" to it },
        f?.ward?.ifBlank { null }?.let { "Ward" to it },
        f?.road?.ifBlank { null }?.let { "Road" to it },
        f?.estate?.ifBlank { null }?.let { "Estate" to it },
        f?.street?.ifBlank { null }?.let { "Street" to it },
        f?.building?.ifBlank { null }?.let { "Building" to it },
        f?.houseNumber?.ifBlank { null }?.let { "House / unit" to it },
        f?.commonMarker?.ifBlank { null }?.let { "Landmark" to it },
        pin?.let { "Coordinates" to String.format(Locale.US, "%.6f, %.6f", it.latitude, it.longitude) },
    ).ifEmpty { listOfNotNull(customer.location.ifBlank { null }?.let { "Address" to it }) }
    val address = listOfNotNull(f?.houseNumber, f?.building, f?.street, f?.estate, f?.road, f?.ward, f?.subCounty, f?.city)
        .filter { it.isNotBlank() }.joinToString(", ").ifBlank { customer.location }

    item {
        BeamCard(modifier = Modifier.padding(top = 8.dp), shape = BeamShapes.CardLarge, padding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (pin != null) {
                CustomerPinMap(pin, customer.name)
            } else {
                Text(
                    if (f == null) "Loading location…" else "No map pin for ${customer.name.substringBefore(' ')} yet. Add one on the web dashboard.",
                    style = BeamType.Small.copy(color = BeamColors.TextMuted),
                    modifier = Modifier.padding(4.dp),
                )
            }
            val context = LocalContext.current
            PrimaryButton(
                if (vm.busy == "pin") "Saving…" else if (pin == null) "Set exact location" else "Update exact location",
                onPickLocation,
                height = 48.dp,
            )
            Text("Stand at the customer's house: the app finds your exact GPS position, zooms in and asks you to confirm.", style = BeamType.Meta)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pin != null) {
                    Box(Modifier.weight(1f)) { SecondaryButton("Directions", { openDirections(context, pin) }, bold = true) }
                    Box(Modifier.weight(1f)) { SecondaryButton("Open in Maps", { openInMaps(context, pin, customer.name) }, bold = true) }
                } else if (address.isNotBlank()) {
                    Box(Modifier.weight(1f)) { SecondaryButton("Search address in Maps", { searchInMaps(context, address) }, bold = true) }
                }
            }
            if (pin != null || address.isNotBlank()) {
                SecondaryButton("Copy location", {
                    val text = listOfNotNull(
                        address.ifBlank { null },
                        pin?.let { String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", it.latitude, it.longitude) },
                    ).joinToString("\n")
                    copyText(context, "Location", text)
                    vm.toasts.show("Location copied")
                })
            }
        }
    }
    if (rows.isNotEmpty()) {
        item {
            ListCard(Modifier.padding(top = 8.dp)) {
                rows.forEachIndexed { i, (label, value) -> InfoRow(label, value, showDivider = i < rows.lastIndex) }
            }
        }
    }
    f?.moreDetails?.ifBlank { null }?.let { details ->
        item {
            BeamCard(modifier = Modifier.padding(top = 8.dp), padding = PaddingValues(14.dp)) {
                Text("More details", style = BeamType.Meta)
                Text(details, style = BeamType.Body)
            }
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun CustomerPinMap(pin: GeoPoint, name: String) {
    val context = LocalContext.current
    val mapView = remember {
        Configuration.getInstance().userAgentValue = context.packageName
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(17.0)
            // Let the map take drags instead of the page scrolling underneath it
            setOnTouchListener { v, event ->
                if (event.action == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
    }
    DisposableEffect(Unit) { onDispose { mapView.onDetach() } }
    AndroidView(
        factory = { mapView },
        update = { map ->
            map.overlays.clear()
            map.overlays.add(
                Marker(map).apply {
                    position = pin
                    title = name
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(BeamColors.Accent.toArgb())
                        setStroke(5, android.graphics.Color.WHITE)
                        setSize(44, 44)
                    }
                },
            )
            map.controller.setCenter(pin)
            map.invalidate()
        },
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp)
            .clip(BeamShapes.Button),
    )
}

private fun openDirections(context: Context, pin: GeoPoint) {
    val coords = String.format(Locale.US, "%.6f,%.6f", pin.latitude, pin.longitude)
    launch(context, "google.navigation:q=$coords", fallback = "https://www.google.com/maps/dir/?api=1&destination=$coords")
}

private fun openInMaps(context: Context, pin: GeoPoint, name: String) {
    val coords = String.format(Locale.US, "%.6f,%.6f", pin.latitude, pin.longitude)
    launch(context, "geo:$coords?q=$coords(${Uri.encode(name)})", fallback = "https://maps.google.com/?q=$coords")
}

private fun searchInMaps(context: Context, address: String) =
    launch(context, "geo:0,0?q=${Uri.encode(address)}", fallback = "https://maps.google.com/?q=${Uri.encode(address)}")

private fun launch(context: Context, uri: String, fallback: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()))
    } catch (e: ActivityNotFoundException) {
        context.startActivity(Intent(Intent.ACTION_VIEW, fallback.toUri()))
    }
}

