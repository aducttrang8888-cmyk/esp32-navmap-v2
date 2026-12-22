package com.esp32.navmapv2

import kotlin.math.*

data class LatLon(val lat: Double, val lon: Double)

data class NavStep(
    val type: String,
    val modifier: String,
    val streetName: String,
    val maneuverLoc: LatLon,
    val routePointIndex: Int
)

data class RouteData(
    val points: List<LatLon>,
    val steps: List<NavStep>,
    val dest: LatLon,
    val destLabel: String
)

data class GMapNotifState(
    val active: Boolean = false,
    val distanceText: String = "",
    val streetText: String = "",
    val maneuverHint: String = "straight",
    val updatedAtMs: Long = 0L
)

object GeoMath {
    private const val R_EARTH = 6371000.0

    fun distanceMeters(a: LatLon, b: LatLon): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val sinDLat = sin(dLat / 2.0)
        val sinDLon = sin(dLon / 2.0)
        val h = sinDLat * sinDLat + cos(lat1) * cos(lat2) * sinDLon * sinDLon
        return 2.0 * R_EARTH * asin(min(1.0, sqrt(h)))
    }

    fun bearingDegrees(a: LatLon, b: LatLon): Float {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val brng = Math.toDegrees(atan2(y, x))
        return ((brng + 360.0) % 360.0).toFloat()
    }

    fun offsetPoint(origin: LatLon, distanceMeters: Double, bearingDeg: Float): LatLon {
        if (distanceMeters <= 0.1) return origin
        val angDist = distanceMeters / R_EARTH
        val brng = Math.toRadians(bearingDeg.toDouble())
        val lat1 = Math.toRadians(origin.lat)
        val lon1 = Math.toRadians(origin.lon)

        val lat2 = asin(
            sin(lat1) * cos(angDist) + cos(lat1) * sin(angDist) * cos(brng)
        )
        val lon2 = lon1 + atan2(
            sin(brng) * sin(angDist) * cos(lat1),
            cos(angDist) - sin(lat1) * sin(lat2)
        )
        return LatLon(Math.toDegrees(lat2), Math.toDegrees(lon2))
    }

    fun latLonToWorldPixel(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> {
        val clampedLat = lat.coerceIn(-85.05112878, 85.05112878)
        val scale = (1 shl zoom) * 256.0
        val x = (lon + 180.0) / 360.0 * scale
        val latRad = Math.toRadians(clampedLat)
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * scale
        return Pair(x, y)
    }

    data class SnapResult(
        val snapped: LatLon,
        val segIndex: Int,
        val distToRouteM: Double,
        val segBearing: Float
    )

    // Map-Matching: chieu vuong goc GPS len doan vach xanh gan nhat
    fun snapToRoute(pos: LatLon, route: List<LatLon>): SnapResult {
        if (route.size < 2) {
            return SnapResult(pos, 0, Double.MAX_VALUE, 0f)
        }
        val cosLat = cos(Math.toRadians(pos.lat))
        var bestDist = Double.MAX_VALUE
        var bestIdx = 0
        var bestPoint = route[0]
        var bestBearing = 0f

        for (i in 0 until route.size - 1) {
            val a = route[i]
            val b = route[i + 1]
            val ax = (a.lon - pos.lon) * cosLat * 111320.0
            val ay = (a.lat - pos.lat) * 111320.0
            val bx = (b.lon - pos.lon) * cosLat * 111320.0
            val by = (b.lat - pos.lat) * 111320.0

            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq < 1e-6) 0.0 else ((-(ax * dx + ay * dy)) / lenSq).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            val d = hypot(px, py)

            if (d < bestDist) {
                bestDist = d
                bestIdx = i
                bestPoint = LatLon(a.lat + t * (b.lat - a.lat), a.lon + t * (b.lon - a.lon))
                bestBearing = bearingDegrees(a, b)
            }
        }
        return SnapResult(bestPoint, bestIdx, bestDist, bestBearing)
    }

    // Tinh quang duong doc theo vach xanh tu vi tri hien tai toi buoc re ke tiep
    fun distanceAlongRoute(snapped: LatLon, segIndex: Int, route: List<LatLon>, targetIdx: Int): Double {
        if (route.isEmpty() || targetIdx <= segIndex) {
            return if (route.isNotEmpty() && targetIdx in route.indices) {
                distanceMeters(snapped, route[targetIdx])
            } else 0.0
        }
        var total = distanceMeters(snapped, route[(segIndex + 1).coerceAtMost(route.lastIndex)])
        var i = segIndex + 1
        val end = targetIdx.coerceAtMost(route.lastIndex)
        while (i < end) {
            total += distanceMeters(route[i], route[i + 1])
            i++
        }
        return total
    }

    // Tien ve phia truoc doc theo vach xanh mot doan bu tre (leadMeters)
    fun advanceAlongRoute(snapped: LatLon, segIndex: Int, route: List<LatLon>, leadMeters: Double): Pair<LatLon, Float> {
        if (route.size < 2 || leadMeters <= 0.5) {
            val b = if (segIndex + 1 < route.size) bearingDegrees(route[segIndex], route[segIndex + 1]) else 0f
            return Pair(snapped, b)
        }
        var remaining = leadMeters
        var curr = snapped
        var idx = segIndex
        while (idx < route.size - 1) {
            val nextPt = route[idx + 1]
            val segLen = distanceMeters(curr, nextPt)
            val brng = bearingDegrees(curr, nextPt)
            if (segLen >= remaining) {
                val frac = if (segLen > 1e-3) remaining / segLen else 0.0
                val p = LatLon(curr.lat + (nextPt.lat - curr.lat) * frac, curr.lon + (nextPt.lon - curr.lon) * frac)
                return Pair(p, brng)
            }
            remaining -= segLen
            curr = nextPt
            idx++
        }
        val lastBrng = bearingDegrees(route[route.size - 2], route[route.size - 1])
        return Pair(route.last(), lastBrng)
    }

    fun formatDistance(meters: Double): String {
        val m = meters.coerceAtLeast(0.0)
        return when {
            m < 15.0 -> "Re ngay"
            m < 100.0 -> "${(m / 5.0).roundToInt() * 5} m"
            m < 1000.0 -> "${(m / 10.0).roundToInt() * 10} m"
            else -> String.format(java.util.Locale.US, "%.1f km", m / 1000.0)
        }
    }

    fun stripVietnameseAccents(input: String): String {
        val normalized = java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
        return normalized
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
    }
}
