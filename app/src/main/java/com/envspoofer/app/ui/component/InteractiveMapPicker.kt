package com.envspoofer.app.ui.component

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.envspoofer.app.map.MapApiClient
import com.envspoofer.app.map.MapProjection
import com.envspoofer.app.map.PlaceSearchResult
import com.envspoofer.app.model.RoutePoint
import com.envspoofer.app.ui.util.AppLanguage
import com.envspoofer.app.ui.util.LocalAppLanguage
import com.envspoofer.app.ui.util.Os4Dialog
import com.envspoofer.app.ui.util.Os4DialogButton
import com.envspoofer.app.ui.util.Os4DialogButtonRole
import com.envspoofer.app.ui.util.Os4TextField
import com.envspoofer.app.ui.util.isGlasmioUi
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.glass.GlassEmphasis
import io.github.neoruaa.glasmio.ui.GlasmioIconButton
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import com.envspoofer.app.ui.util.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Satellite
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val LOGICAL_MAP_W = 640
private const val LOGICAL_MAP_H = 420
private const val MIN_ZOOM = 5
private const val MAX_ZOOM = 18

private val preferredSatelliteMode = mutableStateOf(false)

private data class LoadedMapTile(
    val bitmap: ImageBitmap,
    val centerLat: Double,
    val centerLng: Double,
    val zoom: Int,
    val isBaidu: Boolean,
    val isWgs84: Boolean,
)

@Composable
fun InteractiveMapPicker(
    isRouteMode: Boolean,
    points: List<RoutePoint>,
    onPointsChange: (List<RoutePoint>) -> Unit,
    mapProvider: String,
    amapKey: String,
    baiduKey: String,
    googleKey: String = "",
    initialCenterLat: Double = 39.9042,
    initialCenterLng: Double = 116.4074,
    resetKey: Any = Unit,
    loopClosed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()

    var centerLat by remember(resetKey) {
        mutableDoubleStateOf(points.firstOrNull()?.latitude ?: initialCenterLat)
    }
    var centerLng by remember(resetKey) {
        mutableDoubleStateOf(points.firstOrNull()?.longitude ?: initialCenterLng)
    }
    var zoom by remember(resetKey) { mutableIntStateOf(15) }
    var gesturePan by remember { mutableStateOf(Offset.Zero) }
    var gestureScale by remember { mutableFloatStateOf(1f) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PlaceSearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    var loadedTile by remember { mutableStateOf<LoadedMapTile?>(null) }
    var isBaiduTile by remember { mutableStateOf(false) }
    var isWgs84Tile by remember { mutableStateOf(false) }
    var loadingTile by remember { mutableStateOf(false) }
    var isSatellite by remember { preferredSatelliteMode }
    var showClearConfirm by remember { mutableStateOf(false) }

    val satelliteVec = remember { MiuixIcons.Symbol.Satellite.toImageVector() }
    val searchVec = remember { MiuixIcons.Symbol.Search.toImageVector() }

    fun triggerSearch() {
        val query = searchQuery.trim()
        if (searching || query.isEmpty()) return
        searching = true
        scope.launch {
            searchResults = MapApiClient.searchPlaces(
                query = query,
                providerPref = mapProvider,
                amapKey = amapKey,
                baiduKey = baiduKey,
                googleKey = googleKey,
            )
            searching = false
        }
    }

    val latestPoints by rememberUpdatedState(points)
    val latestOnPointsChange by rememberUpdatedState(onPointsChange)
    val latestCenterLat by rememberUpdatedState(centerLat)
    val latestCenterLng by rememberUpdatedState(centerLng)
    val latestZoom by rememberUpdatedState(zoom)
    val latestIsBaidu by rememberUpdatedState(isBaiduTile)
    val latestIsWgs84 by rememberUpdatedState(isWgs84Tile)
    val latestIsRouteMode by rememberUpdatedState(isRouteMode)

    LaunchedEffect(centerLat, centerLng, zoom, isSatellite, mapProvider, amapKey, baiduKey, googleKey) {
        val reqLat = centerLat
        val reqLng = centerLng
        val reqZoom = zoom
        loadingTile = true
        val tile = MapApiClient.fetchInteractiveMapBitmap(
            centerLat = reqLat,
            centerLng = reqLng,
            zoom = reqZoom,
            width = LOGICAL_MAP_W,
            height = LOGICAL_MAP_H,
            providerPref = mapProvider,
            amapKey = amapKey,
            baiduKey = baiduKey,
            satellite = isSatellite,
            googleKey = googleKey,
        )
        tile.bitmap?.let { bmp ->
            loadedTile = LoadedMapTile(
                bitmap = bmp,
                centerLat = reqLat,
                centerLng = reqLng,
                zoom = reqZoom,
                isBaidu = tile.isBaidu,
                isWgs84 = tile.isWgs84,
            )
        }
        isBaiduTile = tile.isBaidu
        isWgs84Tile = tile.isWgs84
        loadingTile = false
    }

    val labelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Os4TextField(
            modifier = Modifier.fillMaxWidth(),
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = "搜索地名 / POI 跳转地图",
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { triggerSearch() }),
            trailingIcon = {
                Box(
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !searching && searchQuery.isNotBlank()) { triggerSearch() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (searching) {
                        if (isGlasmioUi()) {
                            androidx.compose.material3.CircularProgressIndicator(
                                color = GlasmioTheme.colors.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            InfiniteProgressIndicator(modifier = Modifier.size(18.dp))
                        }
                    } else {
                        Icon(
                            imageVector = searchVec,
                            contentDescription = "搜索",
                            tint = if (searchQuery.isNotBlank()) {
                                MiuixTheme.colorScheme.primary
                            } else {
                                MiuixTheme.colorScheme.onSurfaceVariantSummary
                            },
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
        )

        if (searchResults.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MiuixTheme.colorScheme.surfaceContainer),
            ) {
                searchResults.take(5).forEach { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                centerLat = item.lat
                                centerLng = item.lng
                                zoom = 16
                                searchResults = emptyList()
                                if (!latestIsRouteMode) {
                                    latestOnPointsChange(listOf(RoutePoint(item.lat, item.lng)))
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = item.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.address.isNotBlank()) {
                            Text(
                                text = item.address,
                                fontSize = 11.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(LOGICAL_MAP_W.toFloat() / LOGICAL_MAP_H.toFloat())
                .clip(RoundedCornerShape(16.dp))
                .background(MiuixTheme.colorScheme.surfaceContainerHigh)
                .onSizeChanged { boxSize = it },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()

                            val downPos = down.position
                            var lastUpPos = downPos
                            var hasDragged = false
                            var wasMultiTouch = false
                            val touchSlop = viewConfiguration.touchSlop

                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) {
                                        event.changes.forEach { ch ->
                                            if (ch.changedToUpIgnoreConsumed()) {
                                                lastUpPos = ch.position
                                            }
                                            ch.consume()
                                        }
                                        break
                                    }

                                    if (pressed.size >= 2) {
                                        wasMultiTouch = true
                                        hasDragged = true
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        event.changes.forEach { it.consume() }

                                        if (zoomChange.isFinite() &&
                                            zoomChange > 0f &&
                                            centroid != Offset.Unspecified &&
                                            size.width > 0 &&
                                            size.height > 0
                                        ) {
                                            val minScale = maxOf(0.25f, 2.0.pow((MIN_ZOOM - latestZoom).toDouble()).toFloat())
                                            val maxScale = minOf(4.0f, 2.0.pow((MAX_ZOOM - latestZoom).toDouble()).toFloat())
                                            val tf = MapProjection.applyPinchTransform(
                                                panX = gesturePan.x,
                                                panY = gesturePan.y,
                                                scale = gestureScale,
                                                zoomChange = zoomChange,
                                                panChangeX = panChange.x,
                                                panChangeY = panChange.y,
                                                centroidX = centroid.x,
                                                centroidY = centroid.y,
                                                centerX = size.width / 2f,
                                                centerY = size.height / 2f,
                                                minScale = minScale,
                                                maxScale = maxScale,
                                            )
                                            gesturePan = Offset(tf.panX, tf.panY)
                                            gestureScale = tf.scale
                                        }
                                    } else {
                                        val change = pressed[0]
                                        val delta = change.positionChange()
                                        event.changes.forEach { ch ->
                                            if (ch.positionChanged() || ch.pressed) {
                                                ch.consume()
                                            }
                                        }

                                        if (!hasDragged) {
                                            if ((change.position - downPos).getDistance() > touchSlop) {
                                                hasDragged = true
                                                gesturePan += (change.position - downPos)
                                            }
                                        } else {
                                            gesturePan += delta
                                        }
                                    }
                                }

                                if (!hasDragged && !wasMultiTouch) {
                                    if (size.width > 0 && size.height > 0) {
                                        val nx = (lastUpPos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                        val ny = (lastUpPos.y / size.height.toFloat()).coerceIn(0f, 1f)
                                        val (wLat, wLng) = MapProjection.normalizedCanvasToLatLng(
                                            nx = nx,
                                            ny = ny,
                                            centerLat = latestCenterLat,
                                            centerLng = latestCenterLng,
                                            zoom = latestZoom,
                                            logicalWidth = LOGICAL_MAP_W,
                                            logicalHeight = LOGICAL_MAP_H,
                                            isBaidu = latestIsBaidu,
                                            isWgs84 = latestIsWgs84,
                                        )
                                        val pt = RoutePoint(latitude = wLat, longitude = wLng)
                                        if (latestIsRouteMode) {
                                            latestOnPointsChange(latestPoints + pt)
                                        } else {
                                            latestOnPointsChange(listOf(pt))
                                        }
                                    }
                                } else if (size.width > 0 && size.height > 0) {
                                    val committed = MapProjection.commitViewport(
                                        centerLat = latestCenterLat,
                                        centerLng = latestCenterLng,
                                        zoom = latestZoom,
                                        panX = gesturePan.x,
                                        panY = gesturePan.y,
                                        scale = gestureScale,
                                        widthPx = size.width.toFloat(),
                                        heightPx = size.height.toFloat(),
                                        logicalWidth = LOGICAL_MAP_W,
                                        logicalHeight = LOGICAL_MAP_H,
                                        isBaidu = latestIsBaidu,
                                        isWgs84 = latestIsWgs84,
                                        minZoom = MIN_ZOOM,
                                        maxZoom = MAX_ZOOM,
                                    )
                                    centerLat = committed.centerLat
                                    centerLng = committed.centerLng
                                    zoom = committed.zoom
                                }
                            } finally {
                                gesturePan = Offset.Zero
                                gestureScale = 1f
                            }
                        }
                    },
            ) {
                val tile = loadedTile
                if (tile != null) {
                    val tileTf = MapProjection.computeTileOverlayTransform(
                        tileCenterLat = tile.centerLat,
                        tileCenterLng = tile.centerLng,
                        tileZoom = tile.zoom,
                        viewCenterLat = centerLat,
                        viewCenterLng = centerLng,
                        viewZoom = zoom,
                        gesturePanX = gesturePan.x,
                        gesturePanY = gesturePan.y,
                        gestureScale = gestureScale,
                        widthPx = boxSize.width.toFloat(),
                        heightPx = boxSize.height.toFloat(),
                        logicalWidth = LOGICAL_MAP_W,
                        logicalHeight = LOGICAL_MAP_H,
                        isBaidu = tile.isBaidu,
                        isWgs84 = tile.isWgs84,
                    )
                    Image(
                        bitmap = tile.bitmap,
                        contentDescription = "交互式选点地图",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = tileTf.scale
                                scaleY = tileTf.scale
                                translationX = tileTf.panX
                                translationY = tileTf.panY
                            },
                    )
                } else if (!loadingTile) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "地图加载失败，请检查网络或 API Key",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                if (points.isEmpty()) return@Canvas

                val cx = size.width / 2f
                val cy = size.height / 2f
                val canvasPts = points.map { pt ->
                    val (nx, ny) = MapProjection.latLngToNormalizedCanvas(
                        lat = pt.latitude,
                        lng = pt.longitude,
                        centerLat = centerLat,
                        centerLng = centerLng,
                        zoom = zoom,
                        logicalWidth = LOGICAL_MAP_W,
                        logicalHeight = LOGICAL_MAP_H,
                        isBaidu = isBaiduTile,
                        isWgs84 = isWgs84Tile,
                    )
                    val lx = nx * size.width
                    val ly = ny * size.height
                    Offset(
                        x = cx + (lx - cx) * gestureScale + gesturePan.x,
                        y = cy + (ly - cy) * gestureScale + gesturePan.y,
                    )
                }

                if (isRouteMode && canvasPts.size >= 2) {
                    val path = Path().apply {
                        moveTo(canvasPts.first().x, canvasPts.first().y)
                        for (i in 1 until canvasPts.size) {
                            lineTo(canvasPts[i].x, canvasPts[i].y)
                        }
                    }
                    drawPath(
                        path = path,
                        color = Color.White,
                        style = Stroke(width = 10f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = path,
                        color = Color(0xFF1E6FFB),
                        style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )

                    for (i in 0 until canvasPts.lastIndex) {
                        val a = canvasPts[i]
                        val b = canvasPts[i + 1]
                        val segDx = b.x - a.x
                        val segDy = b.y - a.y
                        if (segDx * segDx + segDy * segDy < 900f) continue
                        val mid = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
                        val angle = atan2(segDy.toDouble(), segDx.toDouble())
                        val wing = 14.0
                        val p1 = Offset(
                            (mid.x - wing * cos(angle - 0.55)).toFloat(),
                            (mid.y - wing * sin(angle - 0.55)).toFloat(),
                        )
                        val p2 = Offset(
                            (mid.x - wing * cos(angle + 0.55)).toFloat(),
                            (mid.y - wing * sin(angle + 0.55)).toFloat(),
                        )
                        val arrow = Path().apply {
                            moveTo(p1.x, p1.y)
                            lineTo(mid.x, mid.y)
                            lineTo(p2.x, p2.y)
                        }
                        drawPath(
                            path = arrow,
                            color = Color.White,
                            style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }

                    if (loopClosed && canvasPts.size >= 3) {
                        val a = canvasPts.last()
                        val b = canvasPts.first()
                        val closingPath = Path().apply {
                            moveTo(a.x, a.y)
                            lineTo(b.x, b.y)
                        }
                        val dash = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
                        drawPath(
                            path = closingPath,
                            color = Color.White,
                            style = Stroke(
                                width = 9f,
                                cap = StrokeCap.Round,
                                pathEffect = dash,
                            ),
                        )
                        drawPath(
                            path = closingPath,
                            color = Color(0xFF16A34A),
                            style = Stroke(
                                width = 5.5f,
                                cap = StrokeCap.Round,
                                pathEffect = dash,
                            ),
                        )
                        val segDx = b.x - a.x
                        val segDy = b.y - a.y
                        if (segDx * segDx + segDy * segDy >= 900f) {
                            val mid = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
                            val angle = atan2(segDy.toDouble(), segDx.toDouble())
                            val wing = 14.0
                            val p1 = Offset(
                                (mid.x - wing * cos(angle - 0.55)).toFloat(),
                                (mid.y - wing * sin(angle - 0.55)).toFloat(),
                            )
                            val p2 = Offset(
                                (mid.x - wing * cos(angle + 0.55)).toFloat(),
                                (mid.y - wing * sin(angle + 0.55)).toFloat(),
                            )
                            val arrow = Path().apply {
                                moveTo(p1.x, p1.y)
                                lineTo(mid.x, mid.y)
                                lineTo(p2.x, p2.y)
                            }
                            drawPath(
                                path = arrow,
                                color = Color.White,
                                style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    }
                }

                canvasPts.forEachIndexed { idx, offset ->
                    val fillColor = when {
                        !isRouteMode -> Color(0xFF1E6FFB)
                        idx == 0 -> Color(0xFF16A34A)
                        idx == canvasPts.lastIndex -> Color(0xFFEF4444)
                        else -> Color(0xFF1E6FFB)
                    }
                    drawCircle(color = Color.White, radius = 19f, center = offset)
                    drawCircle(color = fillColor, radius = 15f, center = offset)
                    if (isRouteMode) {
                        val baseline = offset.y - (labelPaint.descent() + labelPaint.ascent()) / 2f
                        drawContext.canvas.nativeCanvas.drawText("${idx + 1}", offset.x, baseline, labelPaint)
                    } else {
                        drawCircle(color = Color.White, radius = 5f, center = offset)
                    }
                }
                }
            }

            if (loadingTile) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.85f))
                        .padding(6.dp),
                ) {
                    if (isGlasmioUi()) {
                        androidx.compose.material3.CircularProgressIndicator(
                            color = GlasmioTheme.colors.accent,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp),
                        )
                    } else {
                        InfiniteProgressIndicator()
                    }
                }
            }

            if (isGlasmioUi()) {
                GlasmioIconButton(
                    onClick = { isSatellite = !isSatellite },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    emphasis = if (isSatellite) GlassEmphasis.Prominent else GlassEmphasis.Regular,
                    size = 40.dp,
                ) {
                    Icon(
                        imageVector = satelliteVec,
                        contentDescription = "切换卫星图",
                        tint = if (isSatellite) {
                            Color.White
                        } else {
                            GlasmioTheme.colors.content
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSatellite) {
                                MiuixTheme.colorScheme.primary
                            } else {
                                MiuixTheme.colorScheme.surface.copy(alpha = 0.92f)
                            },
                        )
                        .clickable { isSatellite = !isSatellite },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = satelliteVec,
                        contentDescription = "切换卫星图",
                        tint = if (isSatellite) {
                            MiuixTheme.colorScheme.onPrimary
                        } else {
                            MiuixTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        val liveZoom = (zoom + (ln(gestureScale.toDouble()) / ln(2.0)).roundToInt()).coerceIn(MIN_ZOOM, MAX_ZOOM)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Z$liveZoom",
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(modifier = Modifier.weight(1f))
            if (isRouteMode) {
                if (isGlasmioUi()) {
                    com.envspoofer.app.ui.util.Os4Button(
                        text = "撤销",
                        enabled = points.isNotEmpty(),
                        compact = true,
                        onClick = {
                            if (points.isNotEmpty()) {
                                onPointsChange(points.dropLast(1))
                            }
                        },
                    )
                    com.envspoofer.app.ui.util.Os4Button(
                        text = "清空",
                        enabled = points.isNotEmpty(),
                        compact = true,
                        destructive = true,
                        onClick = { showClearConfirm = true },
                    )
                } else {
                    TextButton(
                        text = AppLanguage.translate("撤销", LocalAppLanguage.current),
                        enabled = points.isNotEmpty(),
                        insideMargin = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        onClick = {
                            if (points.isNotEmpty()) {
                                onPointsChange(points.dropLast(1))
                            }
                        },
                    )
                    TextButton(
                        text = AppLanguage.translate("清空", LocalAppLanguage.current),
                        enabled = points.isNotEmpty(),
                        insideMargin = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        onClick = { showClearConfirm = true },
                    )
                }
            }
        }

        val hintText = if (isRouteMode) {
            if (points.size < 2) {
                "单击地图添加节点（至少 2 点）· 单指拖动地图 · 双指缩放（已选 ${points.size} 点）"
            } else {
                val first = points.first()
                String.format(
                    Locale.US,
                    "单击加点 · 单指拖动 · 双指缩放 | 共 %d 点 (起点 %.5f, %.5f)",
                    points.size,
                    first.latitude,
                    first.longitude,
                )
            }
        } else {
            points.firstOrNull()?.let { pt ->
                String.format(Locale.US, "单击地图落点 · 单指拖动地图 · 双指缩放 | 当前 %.6f, %.6f", pt.latitude, pt.longitude)
            } ?: "单击地图落点 · 单指拖动地图 · 双指缩放"
        }
        Text(
            text = hintText,
            fontSize = 11.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }

    Os4Dialog(
        show = showClearConfirm,
        title = "清空路线节点",
        summary = "确定要清空当前已绘制的全部 ${points.size} 个路线节点吗？",
        onDismissRequest = { showClearConfirm = false },
    ) {
        val dismiss = LocalDismissState.current
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Os4DialogButton(
                modifier = Modifier.weight(1f),
                text = "取消",
                onClick = { dismiss?.invoke() ?: run { showClearConfirm = false } },
            )
            Os4DialogButton(
                modifier = Modifier.weight(1f),
                text = "确定清空",
                role = Os4DialogButtonRole.Destructive,
                onClick = {
                    onPointsChange(emptyList())
                    dismiss?.invoke() ?: run { showClearConfirm = false }
                },
            )
        }
    }
}
