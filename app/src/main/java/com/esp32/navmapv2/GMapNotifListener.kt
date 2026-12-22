package com.esp32.navmapv2

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class GMapNotifListener : NotificationListenerService() {

    companion object {
        @Volatile
        var currentState: GMapNotifState = GMapNotifState()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName != "com.google.android.apps.maps") return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()

        val combined = "$title $text $subText $bigText".lowercase()
        // Chi lay thong bao dan duong (co don vi khoang cach m/km hoac tu khoa re)
        val distRegex = Regex("(\\d+(?:[.,]\\d+)?\\s*(?:km|m)\\b)", RegexOption.IGNORE_CASE)
        val distMatch = distRegex.find(title) ?: distRegex.find(text) ?: distRegex.find(bigText)

        if (distMatch == null && !combined.contains("rẽ") && !combined.contains("turn") && !combined.contains("đi thẳng")) {
            return
        }

        val distStr = distMatch?.value?.trim() ?: ""
        val street = when {
            text.isNotEmpty() && !text.equals(distStr, ignoreCase = true) -> text
            title.isNotEmpty() && !title.equals(distStr, ignoreCase = true) -> title.replace(distStr, "").trim(' ', '-', '·')
            else -> subText
        }

        val hint = inferManeuverHint(combined)
        currentState = GMapNotifState(
            active = true,
            distanceText = if (distStr.isNotEmpty()) distStr else title.take(10),
            streetText = street.ifEmpty { "Theo Google Maps" },
            maneuverHint = hint,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn?.packageName == "com.google.android.apps.maps") {
            currentState = GMapNotifState(active = false)
        }
    }

    private fun inferManeuverHint(s: String): String {
        val clean = GeoMath.stripVietnameseAccents(s).lowercase()
        return when {
            clean.contains("quay dau") || clean.contains("u-turn") || clean.contains("uturn") -> "uturn"
            clean.contains("vong xuyen") || clean.contains("roundabout") || clean.contains("loi ra") -> "roundabout"
            clean.contains("chech trai") || clean.contains("slight left") || clean.contains("keep left") -> "slight left"
            clean.contains("chech phai") || clean.contains("slight right") || clean.contains("keep right") -> "slight right"
            clean.contains("ngoac trai") || clean.contains("sharp left") -> "sharp left"
            clean.contains("ngoac phai") || clean.contains("sharp right") -> "sharp right"
            clean.contains("re trai") || clean.contains("turn left") || clean.contains("ben trai") -> "left"
            clean.contains("re phai") || clean.contains("turn right") || clean.contains("ben phai") -> "right"
            clean.contains("dich") || clean.contains("arrive") || clean.contains("destination") -> "arrive"
            else -> "straight"
        }
    }
}
