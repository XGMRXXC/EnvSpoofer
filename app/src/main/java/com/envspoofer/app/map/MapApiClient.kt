package com.envspoofer.app.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.model.RoutePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor

data class ResolvedLocationInfo(
    val providerLabel: String,
    val address: String?,
    val mapBitmap: ImageBitmap?,
    val error: String?,
)

data class PlaceSearchResult(
    val name: String,
    val address: String,
    val lat: Double,
    val lng: Double,
)

data class MapTileImage(
    val bitmap: ImageBitmap?,
    val isBaidu: Boolean,
    val isWgs84: Boolean,
)

object MapApiClient {
    private val cache = ConcurrentHashMap<String, ResolvedLocationInfo>()
    private val tileCache = ConcurrentHashMap<String, ImageBitmap>()
    private val rawTileCache = ConcurrentHashMap<String, Bitmap>()

    fun clearCache() {
        cache.clear()
        tileCache.clear()
        rawTileCache.clear()
    }

    private fun pickProvider(
        providerPref: String,
        amapKey: String,
        baiduKey: String,
        googleKey: String = "",
    ): String? {
        return when (providerPref) {
            "AMAP" -> if (amapKey.isNotBlank()) "AMAP" else null
            "BAIDU" -> if (baiduKey.isNotBlank()) "BAIDU" else null
            "GOOGLE" -> if (googleKey.isNotBlank()) "GOOGLE" else null
            else -> when {
                amapKey.isNotBlank() -> "AMAP"
                baiduKey.isNotBlank() -> "BAIDU"
                googleKey.isNotBlank() -> "GOOGLE"
                else -> null
            }
        }
    }

    suspend fun resolveLocation(
        lat: Double,
        lng: Double,
        providerPref: String,
        amapKey: String,
        baiduKey: String,
        fetchMapImage: Boolean = true,
        forceRefresh: Boolean = false,
        googleKey: String = "",
    ): ResolvedLocationInfo? = withContext(Dispatchers.IO) {
        val chosen = when (providerPref) {
            "AMAP" -> if (amapKey.isNotBlank()) "AMAP" else return@withContext ResolvedLocationInfo(
                providerLabel = "高德地图",
                address = null,
                mapBitmap = null,
                error = "未填写高德地图 Web 服务 Key",
            )
            "BAIDU" -> if (baiduKey.isNotBlank()) "BAIDU" else return@withContext ResolvedLocationInfo(
                providerLabel = "百度地图",
                address = null,
                mapBitmap = null,
                error = "未填写百度地图 Web 服务 AK",
            )
            "GOOGLE" -> if (googleKey.isNotBlank()) "GOOGLE" else return@withContext ResolvedLocationInfo(
                providerLabel = "Google Maps",
                address = null,
                mapBitmap = null,
                error = "未填写 Google Maps API Key",
            )
            else -> when {
                amapKey.isNotBlank() -> "AMAP"
                baiduKey.isNotBlank() -> "BAIDU"
                googleKey.isNotBlank() -> "GOOGLE"
                else -> return@withContext null
            }
        }

        val cacheKey = String.format(
            Locale.US,
            "%s:%.5f:%.5f:%s:%s:%s:%s",
            chosen,
            lat,
            lng,
            amapKey.take(6),
            baiduKey.take(6),
            googleKey.take(6),
            fetchMapImage,
        )
        if (!forceRefresh) {
            cache[cacheKey]?.let { return@withContext it }
        }

        val res = when (chosen) {
            "AMAP" -> queryAmap(lat, lng, amapKey.trim(), fetchMapImage)
            "BAIDU" -> queryBaidu(lat, lng, baiduKey.trim(), fetchMapImage)
            else -> queryGoogle(lat, lng, googleKey.trim(), fetchMapImage)
        }
        if (res.error == null) {
            cache[cacheKey] = res
        }
        res
    }

    private fun queryAmap(
        lat: Double,
        lng: Double,
        key: String,
        fetchMapImage: Boolean,
    ): ResolvedLocationInfo {
        val (gcjLat, gcjLng) = CoordTransform.wgs84ToGcj02(lat, lng)
        val locStr = String.format(Locale.US, "%.6f,%.6f", gcjLng, gcjLat)
        val encKey = URLEncoder.encode(key, "UTF-8")
        val regeoUrl = "https://restapi.amap.com/v3/geocode/regeo?key=$encKey&location=$locStr&extensions=base"

        var address: String? = null
        var error: String? = null
        runCatching {
            val body = httpGetText(regeoUrl)
            val json = JSONObject(body)
            if (json.optString("status") == "1") {
                val addr = json.optJSONObject("regeocode")?.optString("formatted_address").orEmpty()
                address = addr.ifBlank { "未知地址" }
            } else {
                error = json.optString("info").ifBlank { "高德接口返回错误" }
            }
        }.onFailure {
            error = "网络请求失败：${it.message}"
        }

        val bitmap = if (fetchMapImage && error == null) {
            val mapUrl = "https://restapi.amap.com/v3/staticmap?location=$locStr&zoom=15&size=640*260&markers=mid,,A:$locStr&key=$encKey"
            runCatching { httpGetBitmap(mapUrl) }.getOrNull()
        } else {
            null
        }

        return ResolvedLocationInfo(
            providerLabel = "高德地图",
            address = address,
            mapBitmap = bitmap,
            error = error,
        )
    }

    private fun queryBaidu(
        lat: Double,
        lng: Double,
        ak: String,
        fetchMapImage: Boolean,
    ): ResolvedLocationInfo {
        val encAk = URLEncoder.encode(ak, "UTF-8")
        val locLatLng = String.format(Locale.US, "%.6f,%.6f", lat, lng)
        val locLngLat = String.format(Locale.US, "%.6f,%.6f", lng, lat)
        val regeoUrl = "https://api.map.baidu.com/reverse_geocoding/v3/?ak=$encAk&output=json&coordtype=wgs84ll&location=$locLatLng"

        var address: String? = null
        var error: String? = null
        runCatching {
            val body = httpGetText(regeoUrl)
            val json = JSONObject(body)
            if (json.optInt("status", -1) == 0) {
                val res = json.optJSONObject("result")
                val formatted = res?.optString("formatted_address").orEmpty()
                val sematic = res?.optString("sematic_description").orEmpty()
                address = listOf(formatted, sematic).filter { it.isNotBlank() }.joinToString(" · ")
                    .ifBlank { "未知地址" }
            } else {
                error = json.optString("message").ifBlank { "百度接口错误(${json.optInt("status", -1)})" }
            }
        }.onFailure {
            error = "网络请求失败：${it.message}"
        }

        val bitmap = if (fetchMapImage && error == null) {
            val mapUrl = "https://api.map.baidu.com/staticimage/v2?ak=$encAk&center=$locLngLat&coordtype=wgs84ll&width=640&height=260&zoom=15&markers=$locLngLat"
            runCatching { httpGetBitmap(mapUrl) }.getOrNull()
        } else {
            null
        }

        return ResolvedLocationInfo(
            providerLabel = "百度地图",
            address = address,
            mapBitmap = bitmap,
            error = error,
        )
    }

    private fun queryGoogle(
        lat: Double,
        lng: Double,
        key: String,
        fetchMapImage: Boolean,
    ): ResolvedLocationInfo {
        val encKey = URLEncoder.encode(key, "UTF-8")
        val latLng = String.format(Locale.US, "%.6f,%.6f", lat, lng)
        val regeoUrl = "https://maps.googleapis.com/maps/api/geocode/json?latlng=$latLng&key=$encKey&language=${googleLanguage()}"

        var address: String? = null
        var error: String? = null
        runCatching {
            val body = httpGetText(regeoUrl)
            val json = JSONObject(body)
            val status = json.optString("status")
            if (status == "OK") {
                val results = json.optJSONArray("results")
                val formatted = results?.optJSONObject(0)?.optString("formatted_address").orEmpty()
                address = formatted.ifBlank { "未知地址" }
            } else {
                error = json.optString("error_message").ifBlank { "Google Maps 接口错误($status)" }
            }
        }.onFailure {
            error = "网络请求失败：${it.message}"
        }

        val bitmap = if (fetchMapImage && error == null) {
            val mapUrl = "https://maps.googleapis.com/maps/api/staticmap?center=$latLng&zoom=15&size=640x260&markers=color:red%7C$latLng&key=$encKey"
            runCatching { httpGetBitmap(mapUrl) }.getOrNull()
        } else {
            null
        }

        return ResolvedLocationInfo(
            providerLabel = "Google Maps",
            address = address,
            mapBitmap = bitmap,
            error = error,
        )
    }

    private fun googleLanguage(): String =
        if (ConfigRepository.appLanguage.value.equals("en", ignoreCase = true)) "en" else "zh-CN"

    private fun httpGetText(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 6000
            requestMethod = "GET"
        }
        return try {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGetBitmap(url: String): ImageBitmap? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 6000
            requestMethod = "GET"
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            bmp.asImageBitmap()
        } finally {
            conn.disconnect()
        }
    }

    suspend fun searchPlaces(
        query: String,
        providerPref: String,
        amapKey: String,
        baiduKey: String,
        googleKey: String = "",
    ): List<PlaceSearchResult> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        val chosen = pickProvider(providerPref, amapKey, baiduKey, googleKey) ?: return@withContext emptyList()
        val encQ = URLEncoder.encode(q, "UTF-8")

        if (chosen == "AMAP") {
            val encKey = URLEncoder.encode(amapKey.trim(), "UTF-8")
            val url = "https://restapi.amap.com/v3/place/text?key=$encKey&keywords=$encQ&offset=8&page=1"
            runCatching {
                val json = JSONObject(httpGetText(url))
                if (json.optString("status") != "1") return@runCatching emptyList()
                val pois = json.optJSONArray("pois") ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until pois.length()) {
                        val obj = pois.optJSONObject(i) ?: continue
                        val loc = obj.optString("location").split(",")
                        val gcjLng = loc.getOrNull(0)?.toDoubleOrNull() ?: continue
                        val gcjLat = loc.getOrNull(1)?.toDoubleOrNull() ?: continue
                        val (wLat, wLng) = CoordTransform.gcj02ToWgs84(gcjLat, gcjLng)
                        add(
                            PlaceSearchResult(
                                name = obj.optString("name").ifBlank { q },
                                address = obj.optString("address").ifBlank { obj.optString("cityname") },
                                lat = wLat,
                                lng = wLng,
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        } else if (chosen == "BAIDU") {
            val encAk = URLEncoder.encode(baiduKey.trim(), "UTF-8")
            val url = "https://api.map.baidu.com/place/v2/search?query=$encQ&region=%E5%85%A8%E5%9B%BD&output=json&page_size=8&ak=$encAk"
            runCatching {
                val json = JSONObject(httpGetText(url))
                if (json.optInt("status", -1) != 0) return@runCatching emptyList()
                val results = json.optJSONArray("results") ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until results.length()) {
                        val obj = results.optJSONObject(i) ?: continue
                        val loc = obj.optJSONObject("location") ?: continue
                        val bdLat = loc.optDouble("lat", Double.NaN)
                        val bdLng = loc.optDouble("lng", Double.NaN)
                        if (bdLat.isNaN() || bdLng.isNaN()) continue
                        val (wLat, wLng) = CoordTransform.bd09ToWgs84(bdLat, bdLng)
                        add(
                            PlaceSearchResult(
                                name = obj.optString("name").ifBlank { q },
                                address = obj.optString("address").ifBlank { obj.optString("city") },
                                lat = wLat,
                                lng = wLng,
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        } else {
            val encKey = URLEncoder.encode(googleKey.trim(), "UTF-8")
            val url = "https://maps.googleapis.com/maps/api/place/textsearch/json?query=$encQ&key=$encKey&language=${googleLanguage()}"
            runCatching {
                val json = JSONObject(httpGetText(url))
                if (json.optString("status") != "OK") return@runCatching emptyList()
                val results = json.optJSONArray("results") ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until results.length()) {
                        val obj = results.optJSONObject(i) ?: continue
                        val loc = obj.optJSONObject("geometry")?.optJSONObject("location") ?: continue
                        val wLat = loc.optDouble("lat", Double.NaN)
                        val wLng = loc.optDouble("lng", Double.NaN)
                        if (wLat.isNaN() || wLng.isNaN()) continue
                        add(
                            PlaceSearchResult(
                                name = obj.optString("name").ifBlank { q },
                                address = obj.optString("formatted_address"),
                                lat = wLat,
                                lng = wLng,
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun fetchInteractiveMapBitmap(
        centerLat: Double,
        centerLng: Double,
        zoom: Int,
        width: Int = 640,
        height: Int = 420,
        providerPref: String,
        amapKey: String,
        baiduKey: String,
        satellite: Boolean = false,
        googleKey: String = "",
    ): MapTileImage = withContext(Dispatchers.IO) {
        val chosen = pickProvider(providerPref, amapKey, baiduKey, googleKey)
            ?: return@withContext MapTileImage(null, false, false)
        val safeZoom = zoom.coerceIn(3, 18)
        val cacheKey = String.format(
            Locale.US,
            "tile:%s:%.6f:%.6f:%d:%dx%d:%s",
            chosen,
            centerLat,
            centerLng,
            safeZoom,
            width,
            height,
            satellite,
        )
        tileCache[cacheKey]?.let {
            return@withContext MapTileImage(
                bitmap = it,
                isBaidu = chosen == "BAIDU",
                isWgs84 = chosen == "GOOGLE",
            )
        }

        if (chosen == "GOOGLE") {
            val encKey = URLEncoder.encode(googleKey.trim(), "UTF-8")
            val latLng = String.format(Locale.US, "%.6f,%.6f", centerLat, centerLng)
            val mapType = if (satellite) "satellite" else "roadmap"
            val url = "https://maps.googleapis.com/maps/api/staticmap?center=$latLng&zoom=$safeZoom&size=${width}x${height}&maptype=$mapType&key=$encKey"
            val bmp = runCatching { httpGetBitmap(url) }.getOrNull()
            if (bmp != null) {
                if (tileCache.size > 40) tileCache.clear()
                tileCache[cacheKey] = bmp
            }
            return@withContext MapTileImage(bmp, false, true)
        }

        if (satellite) {
            val satBmp = fetchAmapTileBitmap(
                centerLat = centerLat,
                centerLng = centerLng,
                zoom = safeZoom,
                width = width,
                height = height,
                satellite = true,
            )
            if (satBmp != null) {
                if (tileCache.size > 40) tileCache.clear()
                tileCache[cacheKey] = satBmp
            }
            return@withContext MapTileImage(satBmp, false, false)
        }

        val isBaidu = chosen == "BAIDU"
        val bmp = if (!isBaidu) {
            fetchAmapTileBitmap(
                centerLat = centerLat,
                centerLng = centerLng,
                zoom = safeZoom,
                width = width,
                height = height,
                satellite = false,
            ) ?: run {
                val (gcjLat, gcjLng) = CoordTransform.wgs84ToGcj02(centerLat, centerLng)
                val locStr = String.format(Locale.US, "%.6f,%.6f", gcjLng, gcjLat)
                val encKey = URLEncoder.encode(amapKey.trim(), "UTF-8")
                val staticZoom = (safeZoom - 1).coerceIn(1, 17)
                val url = "https://restapi.amap.com/v3/staticmap?location=$locStr&zoom=$staticZoom&size=${width}*${height}&scale=1&key=$encKey"
                runCatching { httpGetBitmap(url) }.getOrNull()
            }
        } else {
            val (bdLat, bdLng) = CoordTransform.wgs84ToBd09(centerLat, centerLng)
            val locStr = String.format(Locale.US, "%.6f,%.6f", bdLng, bdLat)
            val encAk = URLEncoder.encode(baiduKey.trim(), "UTF-8")
            val url = "https://api.map.baidu.com/staticimage/v2?ak=$encAk&center=$locStr&width=$width&height=$height&zoom=$safeZoom"
            runCatching { httpGetBitmap(url) }.getOrNull()
        }

        if (bmp != null) {
            if (tileCache.size > 40) tileCache.clear()
            tileCache[cacheKey] = bmp
        }
        MapTileImage(bmp, isBaidu, false)
    }

    private fun httpGetAndroidBitmap(url: String, tileKey: String? = null): Bitmap? {
        if (tileKey != null) {
            rawTileCache[tileKey]?.let { return it }
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 6000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15)")
        }
        val bmp = try {
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } finally {
            conn.disconnect()
        }
        if (bmp != null && tileKey != null) {
            if (rawTileCache.size > 80) rawTileCache.clear()
            rawTileCache[tileKey] = bmp
        }
        return bmp
    }

    private suspend fun fetchAmapTileBitmap(
        centerLat: Double,
        centerLng: Double,
        zoom: Int,
        width: Int,
        height: Int,
        satellite: Boolean,
    ): ImageBitmap? = coroutineScope {
        val safeZoom = zoom.coerceIn(3, 18)
        val (gcjLat, gcjLng) = CoordTransform.wgs84ToGcj02(centerLat, centerLng)
        val ws = MapProjection.worldSize(safeZoom, isBaidu = false)
        val (cx, cy) = MapProjection.projectMercator(gcjLat, gcjLng, ws)

        val leftPx = cx - width / 2.0
        val topPx = cy - height / 2.0
        val rightPx = leftPx + width
        val bottomPx = topPx + height

        val tileCount = 1 shl safeZoom
        val minTx = floor(leftPx / 256.0).toInt()
        val maxTx = floor((rightPx - 1e-6) / 256.0).toInt()
        val minTy = floor(topPx / 256.0).toInt().coerceIn(0, tileCount - 1)
        val maxTy = floor((bottomPx - 1e-6) / 256.0).toInt().coerceIn(0, tileCount - 1)

        data class StitchedTile(
            val tx: Int,
            val ty: Int,
            val primary: Bitmap?,
            val label: Bitmap?,
        )

        val jobs = buildList {
            for (tx in minTx..maxTx) {
                for (ty in minTy..maxTy) {
                    add(
                        async(Dispatchers.IO) {
                            val wrappedTx = ((tx % tileCount) + tileCount) % tileCount
                            val server = ((wrappedTx + ty) and 3) + 1
                            if (satellite) {
                                val satUrl =
                                    "https://webst0$server.is.autonavi.com/appmaptile?style=6&x=$wrappedTx&y=$ty&z=$safeZoom"
                                val labelUrl =
                                    "https://webst0$server.is.autonavi.com/appmaptile?style=8&x=$wrappedTx&y=$ty&z=$safeZoom&lang=zh_cn"
                                val sat = runCatching {
                                    httpGetAndroidBitmap(satUrl, "s6:$safeZoom:$wrappedTx:$ty")
                                }.getOrNull()
                                val label = if (sat != null) {
                                    runCatching {
                                        httpGetAndroidBitmap(labelUrl, "s8:$safeZoom:$wrappedTx:$ty")
                                    }.getOrNull()
                                } else {
                                    null
                                }
                                StitchedTile(tx = tx, ty = ty, primary = sat, label = label)
                            } else {
                                val roadUrl =
                                    "https://webrd0$server.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=$wrappedTx&y=$ty&z=$safeZoom"
                                val road = runCatching {
                                    httpGetAndroidBitmap(roadUrl, "r8:$safeZoom:$wrappedTx:$ty")
                                }.getOrNull()
                                StitchedTile(tx = tx, ty = ty, primary = road, label = null)
                            }
                        }
                    )
                }
            }
        }

        val tiles = jobs.awaitAll()
        if (tiles.none { it.primary != null }) return@coroutineScope null

        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        for (tile in tiles) {
            val drawX = (tile.tx * 256.0 - leftPx).toFloat()
            val drawY = (tile.ty * 256.0 - topPx).toFloat()
            tile.primary?.let { canvas.drawBitmap(it, drawX, drawY, null) }
            tile.label?.let { canvas.drawBitmap(it, drawX, drawY, null) }
        }
        out.asImageBitmap()
    }

    suspend fun fetchRoutePreviewBitmap(
        points: List<RoutePoint>,
        providerPref: String,
        amapKey: String,
        baiduKey: String,
        googleKey: String = "",
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        if (points.size < 2) return@withContext null
        val chosen = pickProvider(providerPref, amapKey, baiduKey, googleKey) ?: return@withContext null
        val sampled = downsamplePoints(points, maxCount = 24)
        val first = sampled.first()
        val last = sampled.last()
        val cacheKey = "route:$chosen:${sampled.size}:${first.latitude}:${last.longitude}"
        tileCache[cacheKey]?.let { return@withContext it }

        val url = if (chosen == "AMAP") {
            val encKey = URLEncoder.encode(amapKey.trim(), "UTF-8")
            val gcjPts = sampled.map { CoordTransform.wgs84ToGcj02(it.latitude, it.longitude) }
            val poly = gcjPts.joinToString(";") { (lat, lng) ->
                String.format(Locale.US, "%.6f,%.6f", lng, lat)
            }
            val startStr = String.format(Locale.US, "%.6f,%.6f", gcjPts.first().second, gcjPts.first().first)
            val endStr = String.format(Locale.US, "%.6f,%.6f", gcjPts.last().second, gcjPts.last().first)
            "https://restapi.amap.com/v3/staticmap?size=640*260&paths=6,0x1E6FFB,0.9,,:$poly&markers=mid,0x22C55E,S:$startStr|mid,0xEF4444,E:$endStr&key=$encKey"
        } else if (chosen == "BAIDU") {
            val encAk = URLEncoder.encode(baiduKey.trim(), "UTF-8")
            val poly = sampled.joinToString(";") { pt ->
                String.format(Locale.US, "%.6f,%.6f", pt.longitude, pt.latitude)
            }
            val startStr = String.format(Locale.US, "%.6f,%.6f", first.longitude, first.latitude)
            val endStr = String.format(Locale.US, "%.6f,%.6f", last.longitude, last.latitude)
            "https://api.map.baidu.com/staticimage/v2?ak=$encAk&width=640&height=260&coordtype=wgs84ll&paths=$poly&pathStyles=0x1E6FFB,6,0.9&markers=$startStr|$endStr&markerStyles=l,S,0x22C55E|l,E,0xEF4444"
        } else {
            val encKey = URLEncoder.encode(googleKey.trim(), "UTF-8")
            val poly = sampled.joinToString("|") { pt ->
                String.format(Locale.US, "%.6f,%.6f", pt.latitude, pt.longitude)
            }
            val path = URLEncoder.encode("color:0x1E6FFB|weight:6|$poly", "UTF-8")
            val markers = URLEncoder.encode(
                "color:green|label:S|${first.latitude},${first.longitude}" +
                    "|color:red|label:E|${last.latitude},${last.longitude}",
                "UTF-8",
            )
            "https://maps.googleapis.com/maps/api/staticmap?size=640x260&path=$path&markers=$markers&key=$encKey"
        }

        val bmp = runCatching { httpGetBitmap(url) }.getOrNull()
        if (bmp != null) {
            if (tileCache.size > 40) tileCache.clear()
            tileCache[cacheKey] = bmp
        }
        bmp
    }

    private fun downsamplePoints(points: List<RoutePoint>, maxCount: Int): List<RoutePoint> {
        if (points.size <= maxCount) return points
        val out = mutableListOf<RoutePoint>()
        val step = (points.size - 1).toDouble() / (maxCount - 1)
        for (i in 0 until maxCount) {
            val idx = (i * step).toInt().coerceIn(0, points.lastIndex)
            out += points[idx]
        }
        return out
    }
}
