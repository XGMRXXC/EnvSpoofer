package com.envspoofer.app

import com.envspoofer.app.map.CoordTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CoordTransformTest {

    @Test
    fun wgs84ToGcj02_shiftsChinaCoordsRealistically() {
        val lat = 39.9042
        val lng = 116.4074
        val (gcjLat, gcjLng) = CoordTransform.wgs84ToGcj02(lat, lng)
        assertFalse(CoordTransform.outOfChina(lat, lng))
        assertTrue(abs(gcjLat - lat) in 0.0005..0.01)
        assertTrue(abs(gcjLng - lng) in 0.0005..0.01)
    }

    @Test
    fun wgs84ToGcj02_keepsOverseasCoordsUnchanged() {
        val lat = 37.4220
        val lng = -122.0841
        assertTrue(CoordTransform.outOfChina(lat, lng))
        val (resLat, resLng) = CoordTransform.wgs84ToGcj02(lat, lng)
        assertEquals(lat, resLat, 1e-9)
        assertEquals(lng, resLng, 1e-9)
    }
}
