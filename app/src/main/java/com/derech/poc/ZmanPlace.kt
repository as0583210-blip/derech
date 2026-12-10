package com.derech.poc

import android.content.Context

/** המיקום לחישוב הזמנים, ואם הוא בירושלים (מנהג הדלקת נרות נפרד). */
object ZmanPlace {
    /** ה-GPS הנוכחי, ואם אין קליטה: המיקום האחרון שנשמר (גם מלפני כיבוי). */
    fun location(c: Context): Pair<Double, Double>? {
        val g = StatusStore.gps.value
        if (g.receivedAtMs > 0 && (g.lat != 0.0 || g.lon != 0.0)) return g.lat to g.lon
        val d = Prefs.loadDetector(c)
        if (d.lastFixMs > 0 && (d.lastFixLat != 0.0 || d.lastFixLon != 0.0)) return d.lastFixLat to d.lastFixLon
        return null
    }

    /** שם המקום (לפי קובץ הגבולות), להצגה. */
    fun name(c: Context, lat: Double, lon: Double): String? {
        val map = CityStore.get(c) ?: return null
        val city = map.cityAtOrNear(lat, lon)
        return city?.let { map.originName(lat, lon, it) ?: it.name } ?: map.placeNear(lat, lon)
    }

    fun isJerusalem(c: Context, lat: Double, lon: Double): Boolean = name(c, lat, lon) == "ירושלים"
}
