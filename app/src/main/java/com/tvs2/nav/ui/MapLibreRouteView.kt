package com.tvs2.nav.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tvs2.nav.links.LatLngPoint
import com.tvs2.nav.navigation.NavRoute
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val FREE_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val ROUTE_SOURCE_ID = "tvs2-route-source"
private const val ROUTE_LAYER_ID = "tvs2-route-layer"
private const val POINTS_SOURCE_ID = "tvs2-points-source"
private const val POINTS_LAYER_ID = "tvs2-points-layer"

@SuppressLint("ClickableViewAccessibility")
@Composable
fun MapLibreRouteView(
    route: NavRoute?,
    riderLocation: LatLngPoint?,
    destination: LatLngPoint?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var destroyed by remember { mutableStateOf(false) }
    val mapView = remember {
        MapView(context).apply {
            // Prevent the outer ScrollView/Column from hijacking horizontal/vertical map pan gestures.
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN,
                    MotionEvent.ACTION_MOVE,
                    -> view.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL,
                    -> view.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            if (destroyed) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> {
                    destroyed = true
                    mapView.onDestroy()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (!destroyed) {
                destroyed = true
                runCatching { mapView.onPause() }
                runCatching { mapView.onStop() }
                runCatching { mapView.onDestroy() }
            }
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            map.setStyle(FREE_STYLE_URL) { style ->
                if (style.getSource(ROUTE_SOURCE_ID) == null) {
                    style.addSource(GeoJsonSource(ROUTE_SOURCE_ID))
                    style.addLayer(
                        LineLayer(ROUTE_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                            PropertyFactory.lineColor(Color.parseColor("#0057FF")),
                            PropertyFactory.lineWidth(5.0f),
                            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                        ),
                    )
                }
                if (style.getSource(POINTS_SOURCE_ID) == null) {
                    style.addSource(GeoJsonSource(POINTS_SOURCE_ID))
                    style.addLayer(
                        CircleLayer(POINTS_LAYER_ID, POINTS_SOURCE_ID).withProperties(
                            PropertyFactory.circleColor(Color.parseColor("#00A3FF")),
                            PropertyFactory.circleRadius(8.0f),
                            PropertyFactory.circleStrokeColor(Color.WHITE),
                            PropertyFactory.circleStrokeWidth(2.0f),
                        ),
                    )
                }
                updateMapData(map, route, riderLocation, destination)
            }
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Interactive route preview map" },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clip(RoundedCornerShape(16.dp)),
            update = { view ->
                view.getMapAsync { map ->
                    updateMapData(map, route, riderLocation, destination)
                }
            },
        )
    }
}

private fun updateMapData(
    map: MapLibreMap,
    route: NavRoute?,
    riderLocation: LatLngPoint?,
    destination: LatLngPoint?,
) {
    val style = map.style ?: return

    val routePts = route?.polyline.orEmpty()
    if (routePts.size >= 2) {
        val linePoints = routePts.map { Point.fromLngLat(it.longitude, it.latitude) }
        (style.getSource(ROUTE_SOURCE_ID) as? GeoJsonSource)?.setGeoJson(
            Feature.fromGeometry(LineString.fromLngLats(linePoints)),
        )
    }

    val pinFeatures = buildList {
        riderLocation?.let {
            add(Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)))
        }
        destination?.let {
            add(Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)))
        }
    }
    if (pinFeatures.isNotEmpty()) {
        (style.getSource(POINTS_SOURCE_ID) as? GeoJsonSource)?.setGeoJson(
            FeatureCollection.fromFeatures(pinFeatures),
        )
    }

    val cameraPts = routePts + listOfNotNull(riderLocation, destination)
    if (cameraPts.size >= 2) {
        val bounds = LatLngBounds.Builder().apply {
            cameraPts.forEach { include(LatLng(it.latitude, it.longitude)) }
        }.build()
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 64))
    } else if (cameraPts.size == 1) {
        val p = cameraPts.first()
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.latitude, p.longitude), 15.0))
    }
}

private const val PICKER_PIN_SOURCE_ID = "tvs2-picker-pin-source"
private const val PICKER_PIN_HALO_LAYER_ID = "tvs2-picker-pin-halo-layer"
private const val PICKER_PIN_LAYER_ID = "tvs2-picker-pin-layer"

/**
 * Interactive MapLibre pin-drop canvas used inside the Reminders & Favourites editor:
 * tapping anywhere on the map drops the pin and invokes [onPinSelected].
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun MapPinPickerView(
    selectedPin: LatLngPoint?,
    riderLocation: LatLngPoint?,
    onPinSelected: (LatLngPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var destroyed by remember { mutableStateOf(false) }
    var centeredOnce by remember { mutableStateOf(false) }
    var lastAnimatedPin by remember { mutableStateOf<LatLngPoint?>(null) }

    val mapView = remember {
        MapView(context).apply {
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN,
                    MotionEvent.ACTION_MOVE,
                    -> view.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL,
                    -> view.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            if (destroyed) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> {
                    destroyed = true
                    mapView.onDestroy()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (!destroyed) {
                destroyed = true
                runCatching { mapView.onPause() }
                runCatching { mapView.onStop() }
                runCatching { mapView.onDestroy() }
            }
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            map.setStyle(FREE_STYLE_URL) { style ->
                if (style.getSource(PICKER_PIN_SOURCE_ID) == null) {
                    style.addSource(GeoJsonSource(PICKER_PIN_SOURCE_ID))
                    style.addLayer(
                        CircleLayer(PICKER_PIN_HALO_LAYER_ID, PICKER_PIN_SOURCE_ID).withProperties(
                            PropertyFactory.circleColor(Color.parseColor("#33EA1E2B")),
                            PropertyFactory.circleRadius(24.0f),
                            PropertyFactory.circleStrokeColor(Color.parseColor("#EA1E2B")),
                            PropertyFactory.circleStrokeWidth(1.5f),
                        ),
                    )
                    style.addLayer(
                        CircleLayer(PICKER_PIN_LAYER_ID, PICKER_PIN_SOURCE_ID).withProperties(
                            PropertyFactory.circleColor(Color.parseColor("#EA1E2B")),
                            PropertyFactory.circleRadius(8.0f),
                            PropertyFactory.circleStrokeColor(Color.WHITE),
                            PropertyFactory.circleStrokeWidth(2.5f),
                        ),
                    )
                }
                updatePickerPin(map, selectedPin)
                val initialTarget = selectedPin ?: riderLocation ?: LatLngPoint(19.0760, 72.8777)
                if (!centeredOnce) {
                    centeredOnce = true
                    map.moveCamera(
                        CameraUpdateFactory.newLatLngZoom(
                            LatLng(initialTarget.latitude, initialTarget.longitude),
                            if (selectedPin != null || riderLocation != null) 14.5 else 11.0,
                        ),
                    )
                }
            }
            map.addOnMapClickListener { latLng ->
                onPinSelected(LatLngPoint(latLng.latitude, latLng.longitude))
                true
            }
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Tap map to drop location pin" },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .clip(RoundedCornerShape(16.dp)),
            update = { view ->
                view.getMapAsync { map ->
                    updatePickerPin(map, selectedPin)
                    if (selectedPin != null && selectedPin != lastAnimatedPin) {
                        lastAnimatedPin = selectedPin
                        map.animateCamera(
                            CameraUpdateFactory.newLatLng(
                                LatLng(selectedPin.latitude, selectedPin.longitude),
                            ),
                            280,
                        )
                    }
                }
            },
        )
    }
}

private fun updatePickerPin(map: MapLibreMap, pin: LatLngPoint?) {
    val style = map.style ?: return
    val src = style.getSource(PICKER_PIN_SOURCE_ID) as? GeoJsonSource ?: return
    if (pin == null) {
        src.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
    } else {
        src.setGeoJson(
            FeatureCollection.fromFeatures(
                arrayOf(Feature.fromGeometry(Point.fromLngLat(pin.longitude, pin.latitude))),
            ),
        )
    }
}
