package com.envspoofer.app.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

data class ViewportTransform(
    val panX: Float,
    val panY: Float,
    val scale: Float,
)

data class CommittedViewport(
    val centerLat: Double,
    val centerLng: Double,
    val zoom: Int,
)

object CoordTransform {
    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323
    private const val X_PI = PI * 3000.0 / 180.0

    fun outOfChina(lat: Double, lng: Double): Boolean {
        return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271
    }

    fun wgs84ToGcj02(lat: Double, lng: Double): Pair<Double, Double> {
        if (outOfChina(lat, lng)) return lat to lng
        var dLat = transformLat(lng - 105.0, lat - 35.0)
        var dLng = transformLng(lng - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
        dLng = (dLng * 180.0) / (A / sqrtMagic * cos(radLat) * PI)
        return (lat + dLat) to (lng + dLng)
    }

    fun gcj02ToWgs84(lat: Double, lng: Double): Pair<Double, Double> {
        if (outOfChina(lat, lng)) return lat to lng
        var wLat = lat
        var wLng = lng
        repeat(4) {
            val (gLat, gLng) = wgs84ToGcj02(wLat, wLng)
            wLat += lat - gLat
            wLng += lng - gLng
        }
        return wLat to wLng
    }

    fun gcj02ToBd09(lat: Double, lng: Double): Pair<Double, Double> {
        val z = sqrt(lng * lng + lat * lat) + 0.00002 * sin(lat * X_PI)
        val theta = atan2(lat, lng) + 0.000003 * cos(lng * X_PI)
        val bdLng = z * cos(theta) + 0.0065
        val bdLat = z * sin(theta) + 0.006
        return bdLat to bdLng
    }

    fun bd09ToGcj02(bdLat: Double, bdLng: Double): Pair<Double, Double> {
        val x = bdLng - 0.0065
        val y = bdLat - 0.006
        val z = sqrt(x * x + y * y) - 0.00002 * sin(y * X_PI)
        val theta = atan2(y, x) - 0.000003 * cos(x * X_PI)
        val gcjLng = z * cos(theta)
        val gcjLat = z * sin(theta)
        return gcjLat to gcjLng
    }

    fun wgs84ToBd09(lat: Double, lng: Double): Pair<Double, Double> {
        val (gLat, gLng) = wgs84ToGcj02(lat, lng)
        return gcj02ToBd09(gLat, gLng)
    }

    fun bd09ToWgs84(bdLat: Double, bdLng: Double): Pair<Double, Double> {
        val (gLat, gLng) = bd09ToGcj02(bdLat, bdLng)
        return gcj02ToWgs84(gLat, gLng)
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}

object MapProjection {
    internal fun worldSize(zoom: Int, isBaidu: Boolean): Double {
        val z = if (isBaidu) (zoom - 1).coerceAtLeast(1) else zoom.coerceIn(3, 18)
        return 256.0 * 2.0.pow(z.toDouble())
    }

    internal fun projectMercator(lat: Double, lng: Double, worldSize: Double): Pair<Double, Double> {
        val x = (lng + 180.0) / 360.0 * worldSize
        val clamped = lat.coerceIn(-85.05112878, 85.05112878)
        val sinLat = sin(Math.toRadians(clamped))
        val y = (0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)) * worldSize
        return x to y
    }

    private fun unprojectMercator(x: Double, y: Double, worldSize: Double): Pair<Double, Double> {
        val lng = (x / worldSize * 360.0 - 180.0).coerceIn(-180.0, 180.0)
        val n = PI - 2.0 * PI * y / worldSize
        val lat = Math.toDegrees(atan(sinh(n))).coerceIn(-85.05112878, 85.05112878)
        return lat to lng
    }

    fun latLngToNormalizedCanvas(
        lat: Double,
        lng: Double,
        centerLat: Double,
        centerLng: Double,
        zoom: Int,
        logicalWidth: Int,
        logicalHeight: Int,
        isBaidu: Boolean,
        isWgs84: Boolean = false,
    ): Pair<Float, Float> {
        val ws = worldSize(zoom, isBaidu)
        val (pLat, pLng) = when {
            isBaidu -> CoordTransform.wgs84ToBd09(lat, lng)
            isWgs84 -> lat to lng
            else -> CoordTransform.wgs84ToGcj02(lat, lng)
        }
        val (cLat, cLng) = when {
            isBaidu -> CoordTransform.wgs84ToBd09(centerLat, centerLng)
            isWgs84 -> centerLat to centerLng
            else -> CoordTransform.wgs84ToGcj02(centerLat, centerLng)
        }
        val (px, py) = projectMercator(pLat, pLng, ws)
        val (cx, cy) = projectMercator(cLat, cLng, ws)
        val nx = ((px - cx + logicalWidth / 2.0) / logicalWidth).toFloat()
        val ny = ((py - cy + logicalHeight / 2.0) / logicalHeight).toFloat()
        return nx to ny
    }

    fun normalizedCanvasToLatLng(
        nx: Float,
        ny: Float,
        centerLat: Double,
        centerLng: Double,
        zoom: Int,
        logicalWidth: Int,
        logicalHeight: Int,
        isBaidu: Boolean,
        isWgs84: Boolean = false,
    ): Pair<Double, Double> {
        val ws = worldSize(zoom, isBaidu)
        val (cLat, cLng) = when {
            isBaidu -> CoordTransform.wgs84ToBd09(centerLat, centerLng)
            isWgs84 -> centerLat to centerLng
            else -> CoordTransform.wgs84ToGcj02(centerLat, centerLng)
        }
        val (cx, cy) = projectMercator(cLat, cLng, ws)
        val px = cx + (nx - 0.5) * logicalWidth
        val py = cy + (ny - 0.5) * logicalHeight
        val (dLat, dLng) = unprojectMercator(px, py, ws)
        return when {
            isBaidu -> CoordTransform.bd09ToWgs84(dLat, dLng)
            isWgs84 -> dLat to dLng
            else -> CoordTransform.gcj02ToWgs84(dLat, dLng)
        }
    }

    fun applyPinchTransform(
        panX: Float,
        panY: Float,
        scale: Float,
        zoomChange: Float,
        panChangeX: Float,
        panChangeY: Float,
        centroidX: Float,
        centroidY: Float,
        centerX: Float,
        centerY: Float,
        minScale: Float,
        maxScale: Float,
    ): ViewportTransform {
        val newScale = (scale * zoomChange).coerceIn(minScale, maxScale)
        val k = if (scale > 0f) newScale / scale else 1f
        val newPanX = panX * k + (centroidX - centerX) * (1f - k) + panChangeX
        val newPanY = panY * k + (centroidY - centerY) * (1f - k) + panChangeY
        return ViewportTransform(panX = newPanX, panY = newPanY, scale = newScale)
    }

    fun commitViewport(
        centerLat: Double,
        centerLng: Double,
        zoom: Int,
        panX: Float,
        panY: Float,
        scale: Float,
        widthPx: Float,
        heightPx: Float,
        logicalWidth: Int,
        logicalHeight: Int,
        isBaidu: Boolean,
        isWgs84: Boolean = false,
        minZoom: Int = 5,
        maxZoom: Int = 18,
    ): CommittedViewport {
        if (widthPx <= 0f || heightPx <= 0f || scale <= 0f) {
            return CommittedViewport(centerLat, centerLng, zoom.coerceIn(minZoom, maxZoom))
        }
        val nx = 0.5f - (panX / scale) / widthPx
        val ny = 0.5f - (panY / scale) / heightPx
        val (newLat, newLng) = normalizedCanvasToLatLng(
            nx = nx,
            ny = ny,
            centerLat = centerLat,
            centerLng = centerLng,
            zoom = zoom,
            logicalWidth = logicalWidth,
            logicalHeight = logicalHeight,
            isBaidu = isBaidu,
            isWgs84 = isWgs84,
        )
        val zoomDelta = (ln(scale.toDouble()) / ln(2.0)).roundToInt()
        val newZoom = (zoom + zoomDelta).coerceIn(minZoom, maxZoom)
        return CommittedViewport(centerLat = newLat, centerLng = newLng, zoom = newZoom)
    }

    fun computeTileOverlayTransform(
        tileCenterLat: Double,
        tileCenterLng: Double,
        tileZoom: Int,
        viewCenterLat: Double,
        viewCenterLng: Double,
        viewZoom: Int,
        gesturePanX: Float,
        gesturePanY: Float,
        gestureScale: Float,
        widthPx: Float,
        heightPx: Float,
        logicalWidth: Int,
        logicalHeight: Int,
        isBaidu: Boolean,
        isWgs84: Boolean = false,
    ): ViewportTransform {
        if (widthPx <= 0f || heightPx <= 0f) {
            return ViewportTransform(gesturePanX, gesturePanY, gestureScale)
        }
        val (tileNx, tileNy) = latLngToNormalizedCanvas(
            lat = tileCenterLat,
            lng = tileCenterLng,
            centerLat = viewCenterLat,
            centerLng = viewCenterLng,
            zoom = viewZoom,
            logicalWidth = logicalWidth,
            logicalHeight = logicalHeight,
            isBaidu = isBaidu,
            isWgs84 = isWgs84,
        )
        val baseScale = 2.0.pow((viewZoom - tileZoom).toDouble()).toFloat()
        val basePanX = (tileNx - 0.5f) * widthPx
        val basePanY = (tileNy - 0.5f) * heightPx
        return ViewportTransform(
            panX = basePanX * gestureScale + gesturePanX,
            panY = basePanY * gestureScale + gesturePanY,
            scale = baseScale * gestureScale,
        )
    }
}
