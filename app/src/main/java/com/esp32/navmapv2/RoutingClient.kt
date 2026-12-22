package com.esp32.navmapv2

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object RoutingClient {
    private const val USER_AGENT = "ESP32NavMapV2/2.0 (DIY-Embedded-Student)"

    fun resolveDestination(rawInput: String): Pair<LatLon, String>? {
        val text = rawInput.trim()
        if (text.isEmpty()) return null

        // 1. Toa do truc tiep "21.0285, 105.8542"
        extractDirectLatLon(text)?.let { return Pair(it, "Toa do dich") }

        // 2. Neu co link (Share tu Google Maps: maps.app.goo.gl hoac google.com/maps)
        val urlRegex = Regex("https?://\\S+")
        val urlMatch = urlRegex.find(text)
        if (urlMatch != null) {
            val sharedUrl = urlMatch.value.trimEnd('.', ',', ')')
            val labelBeforeUrl = text.replace(sharedUrl, "").trim().lines().firstOrNull { it.isNotBlank() } ?: "Diem den"
            val finalUrl = followRedirects(sharedUrl)
            extractCoordsFromUrl(finalUrl)?.let {
                return Pair(it, labelBeforeUrl.take(36))
            }
            // Neu URL khong lo toa do, geocode ten dia diem truoc link
            if (labelBeforeUrl.length >= 2 && labelBeforeUrl != "Diem den") {
                geocodeNominatim(labelBeforeUrl)?.let { return it }
            }
        }

        // 3. Tim bang Nominatim mien phi (uu tien Viet Nam)
        return geocodeNominatim(text)
    }

    private fun extractDirectLatLon(s: String): LatLon? {
        val m = Regex("^\\s*(-?\\d{1,2}\\.\\d+)\\s*,\\s*(-?\\d{1,3}\\.\\d+)\\s*\$").find(s) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) LatLon(lat, lon) else null
    }

    private fun followRedirects(urlStr: String): String {
        var current = urlStr
        for (hop in 0 until 5) {
            try {
                val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                val code = conn.responseCode
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (code in 300..399 && !loc.isNullOrBlank()) {
                    current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
                } else {
                    break
                }
            } catch (_: Exception) {
                break
            }
        }
        return current
    }

    private fun extractCoordsFromUrl(url: String): LatLon? {
        // Uu tien 1: Pin chinh xac !3dLAT!4dLON trong link Google Maps
        Regex("!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)").find(url)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null) return LatLon(lat, lon)
        }
        // Uu tien 2: @LAT,LON
        Regex("@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)").find(url)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null) return LatLon(lat, lon)
        }
        // Uu tien 3: q=LAT,LON hoac ll=LAT,LON
        Regex("[?&](?:q|ll|query)=(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)").find(url)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null) return LatLon(lat, lon)
        }
        return null
    }

    private fun geocodeNominatim(query: String): Pair<LatLon, String>? {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://nominatim.openstreetmap.org/search?format=json&limit=1&countrycodes=vn&q=$encoded"
            val body = httpGet(url) ?: return null
            val arr = JSONArray(body)
            if (arr.length() == 0) return null
            val obj = arr.getJSONObject(0)
            val lat = obj.getString("lat").toDouble()
            val lon = obj.getString("lon").toDouble()
            val name = obj.optString("display_name", query).substringBefore(",").trim()
            Pair(LatLon(lat, lon), name.ifEmpty { query })
        } catch (_: Exception) {
            null
        }
    }

    fun fetchOsrmRoute(origin: LatLon, dest: LatLon, destLabel: String): RouteData? {
        return try {
            val url = "https://router.project-osrm.org/route/v1/driving/" +
                "${origin.lon},${origin.lat};${dest.lon},${dest.lat}" +
                "?overview=full&geometries=geojson&steps=true"
            val body = httpGet(url) ?: return null
            val root = JSONObject(body)
            if (root.optString("code") != "Ok") return null
            val routes = root.getJSONArray("routes")
            if (routes.length() == 0) return null
            val route0 = routes.getJSONObject(0)

            val coords = route0.getJSONObject("geometry").getJSONArray("coordinates")
            val points = ArrayList<LatLon>(coords.length())
            for (i in 0 until coords.length()) {
                val pair = coords.getJSONArray(i)
                points.add(LatLon(pair.getDouble(1), pair.getDouble(0)))
            }
            if (points.size < 2) return null

            val stepsOut = ArrayList<NavStep>()
            val legs = route0.getJSONArray("legs")
            var searchCursor = 0
            for (l in 0 until legs.length()) {
                val steps = legs.getJSONObject(l).getJSONArray("steps")
                for (s in 0 until steps.length()) {
                    val stepObj = steps.getJSONObject(s)
                    val maneuver = stepObj.getJSONObject("maneuver")
                    val type = maneuver.optString("type", "continue")
                    val modifier = maneuver.optString("modifier", "straight")
                    val locArr = maneuver.getJSONArray("location")
                    val mLoc = LatLon(locArr.getDouble(1), locArr.getDouble(0))
                    val street = stepObj.optString("name", "").trim()

                    // Tim diem gan nhat tren polyline tinh tu searchCursor de tinh quang duong doc tuyen
                    var bestIdx = searchCursor.coerceAtMost(points.lastIndex)
                    var bestD = Double.MAX_VALUE
                    for (idx in searchCursor until points.size) {
                        val d = GeoMath.distanceMeters(mLoc, points[idx])
                        if (d < bestD) {
                            bestD = d
                            bestIdx = idx
                        }
                        if (bestD < 15.0 && d > bestD + 30.0) break
                    }
                    searchCursor = bestIdx

                    stepsOut.add(
                        NavStep(
                            type = type,
                            modifier = modifier,
                            streetName = street.ifEmpty { if (type == "arrive") destLabel else "Duong phia truoc" },
                            maneuverLoc = mLoc,
                            routePointIndex = bestIdx
                        )
                    )
                }
            }
            RouteData(points, stepsOut, dest, destLabel)
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGet(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != 200) return null
            BufferedReader(InputStreamReader(conn.inputStream, "UTF-8")).use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
