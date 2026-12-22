package com.esp32.navmapv2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.Executors

class TileCacheManager {
    private val cache = object : LruCache<String, Bitmap>(48) {}
    private val inFlight = Collections.synchronizedSet(HashSet<String>())
    private val executor = Executors.newFixedThreadPool(3)

    fun getTile(z: Int, x: Int, y: Int): Bitmap? {
        val maxTile = 1 shl z
        if (y < 0 || y >= maxTile) return null
        val wrappedX = ((x % maxTile) + maxTile) % maxTile
        val key = "$z/$wrappedX/$y"

        cache.get(key)?.let { if (!it.isRecycled) return it }

        if (inFlight.add(key)) {
            executor.execute {
                try {
                    val sub = arrayOf("a", "b", "c")[(wrappedX + y) % 3]
                    val urlStr = "https://$sub.basemaps.cartocdn.com/dark_all/$z/$wrappedX/$y.png"
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                        setRequestProperty("User-Agent", "ESP32NavMapV2/2.0 (DIY-Embedded-Student)")
                    }
                    if (conn.responseCode == 200) {
                        val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                        if (bmp != null) {
                            cache.put(key, bmp)
                        }
                    }
                    conn.disconnect()
                } catch (_: Exception) {
                } finally {
                    inFlight.remove(key)
                }
            }
        }
        return null
    }

    fun shutdown() {
        executor.shutdownNow()
        cache.evictAll()
    }
}
