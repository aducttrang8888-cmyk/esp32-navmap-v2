package com.esp32.navmapv2

import android.graphics.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.floor

class NavRenderer(private val tileCache: TileCacheManager) {

    companion object {
        const val W = 128
        const val H = 160
        const val MAP_H = 112
        const val ARROW_X = 64f
        const val ARROW_Y = 82f
    }

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val routeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(13, 71, 161)
        style = Paint.Style.STROKE
        strokeWidth = 7f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val routeCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(41, 182, 246)
        style = Paint.Style.STROKE
        strokeWidth = 3.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val routeNodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(30, 38, 48)
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    private val arrowCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val arrowBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(21, 101, 192)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }

    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(21, 101, 192)
        style = Paint.Style.FILL
    }

    private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 16, 20, 26)
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(72, 84, 98)
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(22, 27, 34)
        style = Paint.Style.FILL
    }

    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    private val distPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }

    private val streetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(200, 212, 224)
        textSize = 11f
        typeface = Typeface.DEFAULT
        textAlign = Paint.Align.LEFT
    }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 230, 118)
        textSize = 9f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.RIGHT
    }

    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val gpsDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun render(
        canvas: Canvas,
        centerPos: LatLon,
        bearingDeg: Float,
        route: RouteData?,
        zoom: Int,
        useTiles: Boolean,
        distText: String,
        streetText: String,
        maneuverKey: String,
        gpsLocked: Boolean,
        fromGoogleNotif: Boolean,
        speedKmh: Int
    ) {
        canvas.drawColor(Color.rgb(10, 14, 18))

        // 1. VUNG BAN DO (0..112)
        canvas.save()
        canvas.clipRect(0, 0, W, MAP_H)

        val (cx, cy) = GeoMath.latLonToWorldPixel(centerPos.lat, centerPos.lon, zoom)
        canvas.translate(ARROW_X, ARROW_Y)
        canvas.rotate(-bearingDeg)

        if (useTiles) {
            val centerTileX = floor(cx / 256.0).toInt()
            val centerTileY = floor(cy / 256.0).toInt()
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val tx = centerTileX + dx
                    val ty = centerTileY + dy
                    val tileBmp = tileCache.getTile(zoom, tx, ty)
                    if (tileBmp != null && !tileBmp.isRecycled) {
                        val drawX = (tx * 256.0 - cx).toFloat()
                        val drawY = (ty * 256.0 - cy).toFloat()
                        canvas.drawBitmap(tileBmp, drawX, drawY, bmpPaint)
                    }
                }
            }
        } else {
            // Che do HUD den toi gian: ve luoi toa do nhe de cam nhan toc do xoay/chay
            val step = 32f
            val offX = -((cx % step).toFloat())
            val offY = -((cy % step).toFloat())
            var gx = -160f + offX
            while (gx <= 160f) {
                canvas.drawLine(gx, -160f, gx, 160f, gridPaint)
                gx += step
            }
            var gy = -160f + offY
            while (gy <= 160f) {
                canvas.drawLine(-160f, gy, 160f, gy, gridPaint)
                gy += step
            }
        }

        // Ve vach lo trinh mau xanh duong noi bat
        if (route != null && route.points.size >= 2) {
            val path = Path()
            var started = false
            for (pt in route.points) {
                val (px, py) = GeoMath.latLonToWorldPixel(pt.lat, pt.lon, zoom)
                val rx = (px - cx).toFloat()
                val ry = (py - cy).toFloat()
                // Bo qua diem qua xa de giam tai ve Canvas
                if (rx < -450f || rx > 450f || ry < -450f || ry > 450f) {
                    if (started) {
                        path.lineTo(rx, ry)
                        started = false
                    }
                    continue
                }
                if (!started) {
                    path.moveTo(rx, ry)
                    started = true
                } else {
                    path.lineTo(rx, ry)
                }
            }
            canvas.drawPath(path, routeGlowPaint)
            canvas.drawPath(path, routeCorePaint)

            // Cham trang nho tai cac nga re chinh
            for (step in route.steps) {
                val (sx, sy) = GeoMath.latLonToWorldPixel(step.maneuverLoc.lat, step.maneuverLoc.lon, zoom)
                val rx = (sx - cx).toFloat()
                val ry = (sy - cy).toFloat()
                if (rx in -140f..140f && ry in -140f..140f) {
                    canvas.drawCircle(rx, ry, 2.2f, routeNodePaint)
                }
            }
        }

        canvas.restore()

        // 2. MUI TEN VI TRI XE (KHOA CUNG TAI (64, 82) - KHONG BAO GIO KHUAT)
        canvas.drawCircle(ARROW_X, ARROW_Y, 8.5f, arrowCirclePaint)
        canvas.drawCircle(ARROW_X, ARROW_Y, 8.5f, arrowBorderPaint)
        val arrowPath = Path().apply {
            moveTo(ARROW_X, ARROW_Y - 5.5f)
            lineTo(ARROW_X + 4.2f, ARROW_Y + 4.2f)
            lineTo(ARROW_X, ARROW_Y + 2.0f)
            lineTo(ARROW_X - 4.2f, ARROW_Y + 4.2f)
            close()
        }
        canvas.drawPath(arrowPath, arrowFillPaint)

        // 3. DONG HO + CHAM GPS O DINH (HA THAP 6PX TRANH CHE VIEN ST7735)
        val pill = RectF(34f, 6f, 94f, 21f)
        canvas.drawRoundRect(pill, 7f, 7f, pillBgPaint)
        canvas.drawRoundRect(pill, 7f, 7f, borderPaint)
        canvas.drawText(timeFmt.format(Date()), 67f, 17.3f, clockPaint)

        gpsDotPaint.color = if (gpsLocked) Color.rgb(0, 230, 118) else Color.rgb(255, 196, 0)
        canvas.drawCircle(42f, 13.5f, 2.8f, gpsDotPaint)

        // Hien toc do nho goc tren phai
        if (speedKmh > 0) {
            val spdPill = RectF(98f, 6f, 124f, 21f)
            canvas.drawRoundRect(spdPill, 5f, 5f, pillBgPaint)
            canvas.drawText("$speedKmh", 111f, 17.3f, clockPaint)
        }

        // 4. HOP CHI DAN DUOI DAY (112..160)
        val card = RectF(2f, MAP_H + 1f, W - 2f, H - 2f)
        canvas.drawRoundRect(card, 7f, 7f, cardBgPaint)
        canvas.drawRoundRect(card, 7f, 7f, borderPaint)

        // Ve mui ten vector sac net ben trai hop (x=4..36, y=116..156)
        drawTurnIcon(canvas, maneuverKey, 20f, 136f)

        // Khoang cach to ro
        canvas.drawText(distText.take(10), 40f, 134f, distPaint)

        // Ten duong khong dau/co dau gon trong 1 dong
        val cleanStreet = trimToWidth(streetText, streetPaint, 82f)
        canvas.drawText(cleanStreet, 40f, 150f, streetPaint)

        // Nhan nho "G" neu dang lay chi dan tu thong bao Google Maps
        if (fromGoogleNotif) {
            canvas.drawText("G", 121f, 124f, badgePaint)
        }
    }

    private fun trimToWidth(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "..") > maxWidth) {
            end--
        }
        return text.substring(0, end) + ".."
    }

    private fun drawTurnIcon(canvas: Canvas, key: String, cx: Float, cy: Float) {
        val k = key.lowercase()
        val p = Path()
        when {
            k.contains("arrive") -> {
                canvas.drawCircle(cx, cy, 8f, iconPaint)
                canvas.drawCircle(cx, cy, 3f, iconFillPaint)
            }
            k.contains("uturn") -> {
                p.moveTo(cx + 5f, cy + 11f)
                p.lineTo(cx + 5f, cy - 3f)
                p.arcTo(RectF(cx - 5f, cy - 10f, cx + 5f, cy + 2f), 0f, -180f, false)
                p.lineTo(cx - 5f, cy + 7f)
                canvas.drawPath(p, iconPaint)
                drawArrowHead(canvas, cx - 5f, cy + 10f, 180f)
            }
            k.contains("roundabout") || k.contains("rotary") -> {
                canvas.drawCircle(cx, cy + 1f, 6f, iconPaint)
                canvas.drawLine(cx, cy + 7f, cx, cy + 12f, iconPaint)
                canvas.drawLine(cx, cy - 5f, cx, cy - 11f, iconPaint)
                drawArrowHead(canvas, cx, cy - 12f, 0f)
            }
            k.contains("sharp left") -> {
                p.moveTo(cx + 5f, cy + 11f)
                p.lineTo(cx + 5f, cy - 6f)
                p.lineTo(cx - 6f, cy + 4f)
                canvas.drawPath(p, iconPaint)
                drawArrowHead(canvas, cx - 8f, cy + 6f, 225f)
            }
            k.contains("sharp right") -> {
                p.moveTo(cx - 5f, cy + 11f)
                p.lineTo(cx - 5f, cy - 6f)
                p.lineTo(cx + 6f, cy + 4f)
                canvas.drawPath(p, iconPaint)
                drawArrowHead(canvas, cx + 8f, cy + 6f, 135f)
            }
            k.contains("slight left") -> {
                p.moveTo(cx + 4f, cy + 11f)
                p.lineTo(cx + 4f, cy + 2f)
                p.lineTo(cx - 5f, cy - 8f)
                canvas.drawPath(p, iconPaint)
                drawArrowHead(canvas, cx - 7f, cy - 10f, 315f)
            }
            k.contains("slight right") -> {
                p.moveTo(cx - 4f, cy + 11f)
                p.lineTo(cx - 4f, cy + 2f)
                p.lineTo(cx + 5f, cy - 8f)
                canvas.drawPath(p, iconPaint)
                drawArrowHead(canvas, cx + 7f, cy - 10f, 45f)
            }
            k.contains("left") -> {
                p.moveTo(cx + 5f, cy + 11f)
                p.lineTo(cx + 5f, cy - 2f)
                p.quadTo(cx + 5f, cy - 6f, cx + 1f, cy - 6f)
                p.lineTo(cx - 6f, cy - 6f)
                canvas.drawPath(p, iconPaint)
                drawArrowHead(canvas, cx - 9f, cy - 6f, 270f)
            }
            k.contains("right") -> {
                p.moveTo(cx - 5f, cy + 11f)
                p.lineTo(cx - 5f, cy - 2f)
                p.quadTo(cx - 5f, cy - 6f, cx - 1f, cy - 6f)
                p.lineTo(cx + 6f, cy - 6f)
                canvas.drawPath(p, iconPaint)
                drawArrowHead(canvas, cx + 9f, cy - 6f, 90f)
            }
            else -> {
                // Di thang
                canvas.drawLine(cx, cy + 11f, cx, cy - 8f, iconPaint)
                drawArrowHead(canvas, cx, cy - 11f, 0f)
            }
        }
    }

    private fun drawArrowHead(canvas: Canvas, tipX: Float, tipY: Float, angleDeg: Float) {
        canvas.save()
        canvas.translate(tipX, tipY)
        canvas.rotate(angleDeg)
        val head = Path().apply {
            moveTo(0f, -2f)
            lineTo(5f, 5f)
            lineTo(-5f, 5f)
            close()
        }
        canvas.drawPath(head, iconFillPaint)
        canvas.restore()
    }
}
