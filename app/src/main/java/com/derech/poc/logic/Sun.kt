package com.derech.poc.logic

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** מיקום השמש בשמיים (חישוב מקורב, מדויק לדקות). משמש לצבעי הבועה ביום ובלילה. */
object Sun {
    /** גובה השמש מעל האופק, במעלות. */
    fun elevationDeg(lat: Double, lon: Double, timeMs: Long): Double {
        val n = timeMs / 86_400_000.0 + 2440587.5 - 2451545.0
        val l = norm(280.460 + 0.9856474 * n)
        val g = Math.toRadians(norm(357.528 + 0.9856003 * n))
        val lambda = Math.toRadians(l + 1.915 * sin(g) + 0.020 * sin(2 * g))
        val eps = Math.toRadians(23.439 - 0.0000004 * n)
        val ra = Math.toDegrees(atan2(cos(eps) * sin(lambda), cos(lambda)))
        val dec = asin(sin(eps) * sin(lambda))
        val gmstDeg = norm((18.697374558 + 24.06570982441908 * n) * 15.0)
        val ha = Math.toRadians(gmstDeg + lon - ra)
        val phi = Math.toRadians(lat)
        return Math.toDegrees(asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(ha)))
    }

    /** האם השמש מעל האופק (כולל שבירת האור, כמו בזריחה ובשקיעה הנראות). */
    fun isDaytime(lat: Double, lon: Double, timeMs: Long) = elevationDeg(lat, lon, timeMs) > -0.833

    private fun norm(d: Double) = ((d % 360.0) + 360.0) % 360.0
}
