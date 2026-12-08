package ye.mishwari.ui

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSavedStateRegistryOwner
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.Marker
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.PolygonOptions
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit
import ye.mishwari.data.Place

@Composable
internal fun ReplaceableAndroidView(view: View, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            FrameLayout(context).apply {
                addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        },
        update = { container -> replaceAndroidViewChild(container, view) },
        modifier = modifier,
    )
}

internal fun replaceAndroidViewChild(container: FrameLayout, view: View) {
    if (container.childCount != 1 || container.getChildAt(0) !== view) {
        container.removeAllViews()
        container.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
}

/**
 * An OSM-backed point picker. MapLibre requests only tiles needed for the visible map;
 * this screen does not download tiles in bulk or promise offline availability.
 */
@Composable
fun MapPicker(
    initialLatitude: Double?,
    initialLongitude: Double?,
    onPick: (Double, Double) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val savedStateRegistry = LocalSavedStateRegistryOwner.current.savedStateRegistry
    val uriHandler = LocalUriHandler.current

    val initialPoint = validPoint(initialLatitude, initialLongitude)
    var selectedPoint by remember(initialLatitude, initialLongitude) { mutableStateOf(initialPoint) }
    val loadController = remember { MapLoadController() }
    val mapAttempt = loadController.attempt
    // Tile provider with automatic fallback: if the default OSM tiles are
    // unreachable from this network, switch to CARTO instead of a black map.
    var providerIndex by remember { mutableStateOf(0) }
    val tileProvider = MapTileSources.ALL[providerIndex]
    val mapStyleJson = remember(tileProvider) { MapTileSources.styleJson(tileProvider) }

    // Consume MapView's saved bundle before creating the native view. A provider below
    // writes it back into the host's SavedStateRegistry during Activity state saving.
    val restoredMapState = remember(savedStateRegistry) {
        savedStateRegistry.consumeRestoredStateForKey(MAP_VIEW_STATE_KEY)
    }
    val mapViewResult = remember(context, restoredMapState, mapAttempt, providerIndex) {
        runCatching {
            MapLibreOsmInitialization.initialize(context.applicationContext)
            MapView(context).apply {
                onCreate(if (mapAttempt == 0) restoredMapState else null)
                addOnDidFailLoadingMapListener { reason -> loadController.mapFailed(mapAttempt, reason) }
                addOnDidFinishLoadingMapListener { loadController.mapLoaded(mapAttempt) }
                getMapAsync { map ->
                    val startPoint = initialPoint ?: YEMEN_OVERVIEW
                    map.cameraPosition = CameraPosition.Builder()
                        .target(startPoint)
                        .zoom(if (initialPoint != null) 13.0 else 5.4)
                        .build()

                    var styleReady = false
                    var marker: Marker? = null
                    fun showSelection(point: LatLng) {
                        if (!styleReady) return
                        marker?.let(map::removeMarker)
                        marker = map.addMarker(MarkerOptions().position(point).title("الموقع المحدد"))
                    }

                    map.addOnMapClickListener { point ->
                        selectedPoint = point
                        showSelection(point)
                        true
                    }
                    map.setStyle(Style.Builder().fromJson(mapStyleJson)) {
                        styleReady = true
                        loadController.styleLoaded(mapAttempt)
                        selectedPoint?.let(::showSelection)
                    }
                }
            }
        }
    }
    val mapView = mapViewResult.getOrNull()

    DisposableEffect(loadController) {
        onDispose { loadController.dispose() }
    }
    LaunchedEffect(loadController, mapView, mapAttempt) {
        if (mapView == null) {
            loadController.mapFailed(mapAttempt, mapViewResult.exceptionOrNull()?.localizedMessage)
        }
    }

    fun switchToFallbackProvider() {
        if (providerIndex == 0) {
            providerIndex = 1
            loadController.retry()
        }
    }

    // A failed or timed-out load retries once with the fallback tile provider
    // instead of leaving a black map with no explanation.
    LaunchedEffect(loadController.phase) {
        if ((loadController.phase == MapLoadPhase.FAILED || loadController.phase == MapLoadPhase.TIMED_OUT) &&
            providerIndex == 0
        ) {
            switchToFallbackProvider()
        }
    }

    // Probe the default tile host in parallel with the first load: on networks
    // where tile.openstreetmap.org is blocked, switch early instead of waiting
    // for the 25s load timeout while the user stares at a black map.
    LaunchedEffect(Unit) {
        val client = MapLibreOsmInitialization.httpClient() ?: return@LaunchedEffect
        if (providerIndex == 0 && loadController.phase != MapLoadPhase.LOADED) {
            val reachable = probeTile(client, MapTileSources.probeTileUrl(MapTileSources.OSM))
            if (!reachable && providerIndex == 0 && loadController.phase != MapLoadPhase.LOADED) {
                switchToFallbackProvider()
            }
        }
    }

    DisposableEffect(lifecycleOwner, mapView, savedStateRegistry, context) {
        if (mapView == null) {
            onDispose { }
        } else {
        var started = false
        var resumed = false
        var destroyed = false
        fun startIfNeeded() {
            if (!started && !destroyed) {
                mapView.onStart()
                started = true
            }
        }
        fun resumeIfNeeded() {
            startIfNeeded()
            if (!resumed && !destroyed) {
                mapView.onResume()
                resumed = true
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> startIfNeeded()
                Lifecycle.Event.ON_RESUME -> resumeIfNeeded()
                Lifecycle.Event.ON_PAUSE -> if (resumed) {
                    mapView.onPause()
                    resumed = false
                }
                Lifecycle.Event.ON_STOP -> if (started) {
                    mapView.onStop()
                    started = false
                }
                Lifecycle.Event.ON_DESTROY -> if (!destroyed) {
                    if (resumed) mapView.onPause()
                    if (started) mapView.onStop()
                    mapView.onDestroy()
                    resumed = false
                    started = false
                    destroyed = true
                }
                else -> Unit
            }
        }
        val savedStateProvider = SavedStateRegistry.SavedStateProvider {
            Bundle().also(mapView::onSaveInstanceState)
        }
        val callbacks = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() = mapView.onLowMemory()
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) mapView.onLowMemory()
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startIfNeeded()
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resumeIfNeeded()
        savedStateRegistry.registerSavedStateProvider(MAP_VIEW_STATE_KEY, savedStateProvider)
        context.applicationContext.registerComponentCallbacks(callbacks)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            savedStateRegistry.unregisterSavedStateProvider(MAP_VIEW_STATE_KEY)
            context.applicationContext.unregisterComponentCallbacks(callbacks)
            if (!destroyed) {
                if (resumed) mapView.onPause()
                if (started) mapView.onStop()
                mapView.onDestroy()
            }
        }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("اختيار الموقع", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = onDismiss) { Text("إغلاق") }
                    }
                    Text(
                        text = "انقر على الخريطة لتحديد النقطة. تحتاج الخريطة إلى اتصال بالإنترنت.",
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )

                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        if (mapView != null) {
                            ReplaceableAndroidView(mapView, modifier = Modifier.fillMaxSize())
                        }

                        if (mapView != null && (loadController.phase == MapLoadPhase.LOADING_STYLE || loadController.phase == MapLoadPhase.LOADING_TILES)) {
                            Surface(
                                modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Text(
                                    when {
                                        loadController.phase == MapLoadPhase.LOADING_STYLE -> "جارٍ تهيئة عرض الخريطة…"
                                        providerIndex == 1 -> "تعذّر الوصول إلى بلاطات OpenStreetMap من شبكتك؛ نستخدم مزود بلاطات بديلاً (CARTO)…"
                                        else -> "تم تحميل النمط؛ جارٍ انتظار تحميل بلاطات OpenStreetMap…"
                                    },
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }

                        if (mapView == null || loadController.phase == MapLoadPhase.FAILED || loadController.phase == MapLoadPhase.TIMED_OUT) {
                            Surface(
                                modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        when {
                                            mapView == null -> "تعذّر إنشاء عرض الخريطة. يمكنك إعادة المحاولة أو إدخال الإحداثيات يدويًا."
                                            loadController.phase == MapLoadPhase.FAILED -> "أبلغ MapLibre عن فشل تحميل الخريطة. تحقق من الاتصال أو استخدم الإحداثيات يدويًا."
                                            loadController.timedOutAfterStyle -> "حُمّل نمط الخريطة، لكن لم يؤكد MapLibre اكتمال تحميل الخريطة والبلاطات خلال المهلة."
                                            else -> "لم يكتمل تهيئة الخريطة خلال المهلة. يمكنك المتابعة بالإحداثيات اليدوية."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    loadController.failureDetail?.let { Text("تفصيل MapLibre: $it", style = MaterialTheme.typography.labelSmall) }
                                    TextButton(onClick = loadController::retry) { Text("إعادة المحاولة") }
                                }
                            }
                        }

                        Column(
                            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            selectedPoint?.let { point ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Text(
                                        "خط العرض ${coordinate(point.latitude)}  |  خط الطول ${coordinate(point.longitude)}",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Text(
                                    text = tileProvider.attribution,
                                    modifier = Modifier
                                        .clickable { runCatching { uriHandler.openUri(OSM_COPYRIGHT_URL) } }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    if (selectedPoint != null && loadController.phase != MapLoadPhase.LOADED) {
                        Text(
                            "سيُفعّل زر الاعتماد بعد تحميل الخريطة والتأكد من النقطة؛ لا تعتمد موقعاً لم تره.",
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                            Text("إلغاء")
                        }
                        Button(
                            onClick = { selectedPoint?.let { onPick(it.latitude, it.longitude) } },
                            enabled = selectedPoint != null && loadController.phase == MapLoadPhase.LOADED,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("اعتماد الموقع")
                        }
                    }
                }
            }
        }
    }
}

/** A real, online OSM map for the selected trip points; no decorative or fabricated map image. */
@Composable
internal fun TripMapPreview(
    targets: List<Place>,
    currentLocation: Pair<Double, Double>?,
    geofencePlaceIds: Set<String>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // Same load tracking as MapPicker: the preview used to expose no load state
    // at all, so nothing — neither the UI nor the screenshot test — could tell
    // a map still fetching tiles from a map that had failed. The controller
    // reports LOADING_STYLE -> LOADING_TILES -> LOADED, and FAILED/TIMED_OUT
    // after 25s without a finish signal, which is what retries the fallback.
    val loadController = remember { MapLoadController() }
    val mapAttempt = loadController.attempt
    var previewProviderIndex by remember { mutableStateOf(0) }
    val previewProvider = MapTileSources.ALL[previewProviderIndex]
    val previewStyleJson = remember(previewProvider) { MapTileSources.styleJson(previewProvider) }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }
    val validTargets = remember(targets) {
        targets.mapNotNull { place ->
            validPoint(place.latitude, place.longitude)?.let { place to it }
        }
    }
    val currentPoint = remember(currentLocation) { validPoint(currentLocation?.first, currentLocation?.second) }
    val mapViewResult = remember(context, previewProviderIndex, mapAttempt) {
        runCatching {
            MapLibreOsmInitialization.initialize(context.applicationContext)
            MapView(context).apply {
                onCreate(null)
                addOnDidFailLoadingMapListener { reason -> loadController.mapFailed(mapAttempt, reason) }
                addOnDidFinishLoadingMapListener { loadController.mapLoaded(mapAttempt) }
            }
        }
    }
    val mapView = mapViewResult.getOrNull()

    DisposableEffect(loadController) {
        onDispose { loadController.dispose() }
    }
    LaunchedEffect(loadController, mapView, mapAttempt) {
        if (mapView == null) {
            loadController.mapFailed(mapAttempt, mapViewResult.exceptionOrNull()?.localizedMessage)
        }
    }

    fun switchToFallbackProvider() {
        if (previewProviderIndex == 0) {
            previewProviderIndex = 1
            loadController.retry()
        }
    }

    // A failed or timed-out load retries once with the fallback tile provider
    // instead of leaving an empty map with no explanation. This also covers
    // the silent stall the old code never saw: style loaded, tiles never
    // arriving — no failure listener fires for that, but the 25s timeout does.
    LaunchedEffect(loadController.phase) {
        if ((loadController.phase == MapLoadPhase.FAILED || loadController.phase == MapLoadPhase.TIMED_OUT) &&
            previewProviderIndex == 0
        ) {
            switchToFallbackProvider()
        }
    }

    // Probe the default tile host in parallel with the first load: on networks
    // where tile.openstreetmap.org is blocked, switch early instead of waiting
    // for the 25s load timeout while the user stares at an empty map.
    // (Same probe as MapPicker.)
    LaunchedEffect(Unit) {
        val client = MapLibreOsmInitialization.httpClient() ?: return@LaunchedEffect
        if (previewProviderIndex == 0 && loadController.phase != MapLoadPhase.LOADED) {
            val reachable = probeTile(client, MapTileSources.probeTileUrl(MapTileSources.OSM))
            if (!reachable && previewProviderIndex == 0 && loadController.phase != MapLoadPhase.LOADED) {
                switchToFallbackProvider()
            }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        if (mapView == null) {
            onDispose { }
        } else {
            var started = false
            var resumed = false
            var destroyed = false
            fun startIfNeeded() {
                if (!started) { mapView.onStart(); started = true }
            }
            fun resumeIfNeeded() {
                startIfNeeded()
                if (!resumed) { mapView.onResume(); resumed = true }
            }
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startIfNeeded()
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resumeIfNeeded()
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> startIfNeeded()
                    Lifecycle.Event.ON_RESUME -> resumeIfNeeded()
                    Lifecycle.Event.ON_PAUSE -> if (resumed) { mapView.onPause(); resumed = false }
                    Lifecycle.Event.ON_STOP -> if (started) { mapView.onStop(); started = false }
                    Lifecycle.Event.ON_DESTROY -> if (!destroyed) {
                        if (resumed) mapView.onPause()
                        if (started) mapView.onStop()
                        mapView.onDestroy()
                        resumed = false
                        started = false
                        destroyed = true
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                if (!destroyed) {
                    if (resumed) mapView.onPause()
                    if (started) mapView.onStop()
                    mapView.onDestroy()
                }
            }
        }
    }

    // Load the style once per MapView; later data changes only refresh the
    // markers and polygons instead of reloading the style and all tiles.
    LaunchedEffect(mapView) {
        styleReady = false
        mapRef = null
        mapView?.getMapAsync { map ->
            mapRef = map
            map.setStyle(Style.Builder().fromJson(previewStyleJson)) {
                styleReady = true
                loadController.styleLoaded(mapAttempt)
            }
        }
    }

    LaunchedEffect(mapRef, styleReady, validTargets, currentPoint, geofencePlaceIds) {
        val map = mapRef ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        map.clear()
        val focus = validTargets.firstOrNull()?.second ?: currentPoint ?: YEMEN_OVERVIEW
        map.cameraPosition = CameraPosition.Builder()
            .target(focus)
            .zoom(if (validTargets.isNotEmpty()) 13.0 else if (currentPoint != null) 13.0 else 5.3)
            .build()
        validTargets.forEach { (place, point) ->
            val isGeofence = place.id in geofencePlaceIds
            val radius = place.radiusMeters.takeIf { it.isFinite() }?.coerceIn(100f, 20000f) ?: 500f
            if (isGeofence) map.addPolygon(
                PolygonOptions()
                    .addAll(circlePoints(point, radius))
                    .fillColor(android.graphics.Color.argb(56, 7, 148, 71))
                    .strokeColor(android.graphics.Color.argb(205, 0, 107, 69)),
            )
            map.addMarker(
                MarkerOptions()
                    .position(point)
                    .title(if (isGeofence) "${place.name} · نقطة تنبيه" else "${place.name} · وجهة مختارة")
                    .snippet(if (isGeofence) "نطاق التنبيه ${radius.toInt()} متر" else "الموقع محدد، ولا يوجد تنبيه نشط لهذه النقطة."),
            )
        }
        currentPoint?.let { point ->
            map.addMarker(MarkerOptions().position(point).title("موقعك عند آخر تحديث"))
        }
    }

    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).testTag("tripMapPreview")) {
        if (mapView != null) {
            ReplaceableAndroidView(mapView, modifier = Modifier.fillMaxSize())
        } else {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(contentAlignment = Alignment.Center) {
                    Text("تعذّر بدء الخريطة؛ يمكنك متابعة إعدادات المشوار دونها.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        // Zero-size marker: the screenshot test waits for this tag instead of
        // guessing with a fixed sleep. It appears once the map reaches any
        // terminal load state (LOADED, FAILED or TIMED_OUT) and draws nothing.
        if (loadController.phase == MapLoadPhase.LOADED ||
            loadController.phase == MapLoadPhase.FAILED ||
            loadController.phase == MapLoadPhase.TIMED_OUT
        ) {
            Box(Modifier.size(0.dp).testTag("tripMapSettled"))
        }
        if (validTargets.isEmpty() || loadController.phase == MapLoadPhase.FAILED || loadController.phase == MapLoadPhase.TIMED_OUT) {
            Surface(
                Modifier.align(Alignment.TopCenter).padding(10.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    if (loadController.phase == MapLoadPhase.FAILED || loadController.phase == MapLoadPhase.TIMED_OUT) "تعذّر تحميل بعض خريطة OpenStreetMap؛ تحقق من الاتصال."
                    else "لا توجد نقطة وصول بإحداثيات صالحة لهذه الوجهة بعد.",
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        if (currentPoint != null) {
            Surface(
                Modifier.align(Alignment.BottomEnd).padding(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.96f),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("آخر قراءة لموقعك", Modifier.padding(horizontal = 12.dp, vertical = 7.dp), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

private fun circlePoints(center: LatLng, radiusMeters: Float): List<LatLng> {
    val earthRadius = 6_371_000.0
    val angularDistance = radiusMeters.toDouble() / earthRadius
    val lat1 = Math.toRadians(center.latitude)
    val lon1 = Math.toRadians(center.longitude)
    return (0..64).map { step ->
        val bearing = Math.toRadians(step * 360.0 / 64.0)
        val lat2 = kotlin.math.asin(
            kotlin.math.sin(lat1) * kotlin.math.cos(angularDistance) +
                kotlin.math.cos(lat1) * kotlin.math.sin(angularDistance) * kotlin.math.cos(bearing),
        )
        val lon2 = lon1 + kotlin.math.atan2(
            kotlin.math.sin(bearing) * kotlin.math.sin(angularDistance) * kotlin.math.cos(lat1),
            kotlin.math.cos(angularDistance) - kotlin.math.sin(lat1) * kotlin.math.sin(lat2),
        )
        LatLng(Math.toDegrees(lat2), Math.toDegrees(lon2))
    }
}

private fun validPoint(latitude: Double?, longitude: Double?): LatLng? {
    if (latitude == null || longitude == null || !latitude.isFinite() || !longitude.isFinite()) return null
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
    return LatLng(latitude, longitude)
}

private fun coordinate(value: Double): String = String.format(Locale.US, "%.5f", value)

private const val MAP_VIEW_STATE_KEY = "mishwari.map-picker.map-view"
private const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
private const val OSM_USER_AGENT = "Mishwari/0.1.0 (Android; ye.mishwari)"

private object MapLibreOsmInitialization {
    @Volatile private var initialized = false
    @Volatile private var client: OkHttpClient? = null

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            MapLibre.getInstance(context)
            val builtClient = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val outgoing = if (request.url.host == "tile.openstreetmap.org" ||
                    request.url.host == "basemaps.cartocdn.com"
                ) {
                    request.newBuilder().header("User-Agent", OSM_USER_AGENT).build()
                } else request
                chain.proceed(outgoing)
            }.build()
            org.maplibre.android.module.http.HttpRequestUtil.setOkHttpClient(builtClient)
            client = builtClient
            initialized = true
        }
    }

    /** Shared client, also used to probe tile-provider reachability before switching. */
    fun httpClient(): OkHttpClient? = client
}

// Approximate Yemen overview camera only; it is not a destination or selected location.
private val YEMEN_OVERVIEW = LatLng(15.5, 47.5)

/** One tile request with a short timeout; false means the provider is unreachable from this network. */
private suspend fun probeTile(client: OkHttpClient, url: String): Boolean = withContext(Dispatchers.IO) {
    try {
        val probeClient = client.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
        val request = Request.Builder().url(url).header("User-Agent", OSM_USER_AGENT).build()
        probeClient.newCall(request).execute().use { it.isSuccessful }
    } catch (_: Exception) {
        false
    }
}
