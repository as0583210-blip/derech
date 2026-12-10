package com.derech.poc.logic

import java.time.LocalDate
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tan

/**
 * זריחה ושקיעה (מישוריות, בגובה פני הים) לפי האלגוריתם של NOAA, מדויק לדקה.
 * הזמנים לפי מיקום ה-GPS, בלי אינטרנט. אין "זריחה/שקיעה נראית" (צריך מפת גבהים).
 */
object Zmanim {
    /** זנית של זריחה ושקיעה: 90° ועוד שבירת האור וחצי קוטר השמש. */
    const val SUNRISE_ZENITH = 90.833

    /** שיטות לחישוב שעות זמניות. הבחירה של המשתמש (לפי המנהג שלו). */
    enum class Method(val label: String) {
        /** מהזריחה עד השקיעה. */
        GRA("גר\"א"),
        /** מ-72 דקות לפני הזריחה עד 72 דקות אחרי השקיעה. */
        MGA72("מג\"א 72 דק'"),
        /** מעלות השחר עד צאת הכוכבים, כשהשמש 16.1° מתחת לאופק. */
        MGA161("מג\"א 16.1°");

        companion object {
            fun of(i: Int): Method = entries.getOrElse(i) { GRA }
        }
    }

    /** הזמנים הבסיסיים של יום אחד, במילישניות (UTC). null: השמש לא מגיעה לגובה הזה. */
    class Day(val sunrise: Long, val sunset: Long, val dawn161: Long?, val dusk161: Long?)

    fun day(date: LocalDate, lat: Double, lon: Double): Day? {
        val sr = sunTime(date, lat, lon, SUNRISE_ZENITH, rising = true) ?: return null
        val ss = sunTime(date, lat, lon, SUNRISE_ZENITH, rising = false) ?: return null
        return Day(sr, ss, sunTime(date, lat, lon, 90.0 + 16.1, true), sunTime(date, lat, lon, 90.0 + 16.1, false))
    }

    /** תחילת היום וסופו לפי השיטה (לחישוב שעות זמניות). */
    fun bounds(d: Day, m: Method): Pair<Long, Long> = when (m) {
        Method.GRA -> d.sunrise to d.sunset
        Method.MGA72 -> (d.sunrise - 72 * 60_000L) to (d.sunset + 72 * 60_000L)
        Method.MGA161 -> (d.dawn161 ?: (d.sunrise - 72 * 60_000L)) to (d.dusk161 ?: (d.sunset + 72 * 60_000L))
    }

    /** הזמן אחרי hours שעות זמניות מתחילת היום (לפי השיטה). */
    fun afterHours(d: Day, m: Method, hours: Double): Long {
        val (start, end) = bounds(d, m)
        return start + ((end - start) / 12.0 * hours).roundToLong()
    }

    fun sofZmanShema(d: Day, m: Method) = afterHours(d, m, 3.0)
    fun sofZmanTefila(d: Day, m: Method) = afterHours(d, m, 4.0)
    fun minchaGedola(d: Day, m: Method) = afterHours(d, m, 6.5)

    /**
     * הרגע שבו השמש בזנית zenithDeg (בבוקר: rising=true), במילישניות (UTC), או null אם לא קורה ביום הזה.
     * lon חיובי למזרח. שלוש איטרציות: כל פעם לפי הזמן שחושב.
     */
    fun sunTime(date: LocalDate, lat: Double, lon: Double, zenithDeg: Double, rising: Boolean): Long? {
        val day = date.toEpochDay()
        var minutes = 720.0 - 4 * lon
        repeat(3) {
            val t = (day + 2440587.5 + minutes / 1440.0 - 2451545.0) / 36525.0
            val (eqTime, decl) = solar(t)
            val ha = hourAngle(lat, decl, zenithDeg) ?: return null
            val noon = 720.0 - 4 * lon - eqTime
            minutes = if (rising) noon - 4 * ha else noon + 4 * ha
        }
        return day * 86_400_000L + (minutes * 60_000).roundToLong()
    }

    /** משוואת הזמן (דקות) ונטיית השמש (רדיאנים), לפי t במאות שנים יוליאניות מ-J2000. */
    private fun solar(t: Double): Pair<Double, Double> {
        val l0 = norm(280.46646 + t * (36000.76983 + t * 0.0003032))
        val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val mr = Math.toRadians(m)
        val c = sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t)) + sin(2 * mr) * (0.019993 - 0.000101 * t) + sin(3 * mr) * 0.000289
        val omega = Math.toRadians(125.04 - 1934.136 * t)
        val appLong = Math.toRadians(l0 + c - 0.00569 - 0.00478 * sin(omega))
        val meanObliq = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val obliq = Math.toRadians(meanObliq + 0.00256 * cos(omega))
        val decl = asin(sin(obliq) * sin(appLong))
        val y = tan(obliq / 2).let { it * it }
        val l0r = Math.toRadians(l0)
        val eq = y * sin(2 * l0r) - 2 * e * sin(mr) + 4 * e * y * sin(mr) * cos(2 * l0r) -
            0.5 * y * y * sin(4 * l0r) - 1.25 * e * e * sin(2 * mr)
        return 4 * Math.toDegrees(eq) to decl
    }

    /** זווית השעה (מעלות) שבה השמש בזנית הנתונה, או null אם אינה מגיעה אליה. */
    private fun hourAngle(lat: Double, decl: Double, zenithDeg: Double): Double? {
        val phi = Math.toRadians(lat)
        val x = cos(Math.toRadians(zenithDeg)) / (cos(phi) * cos(decl)) - tan(phi) * tan(decl)
        if (x < -1 || x > 1) return null
        return Math.toDegrees(acos(x))
    }

    private fun norm(d: Double) = ((d % 360.0) + 360.0) % 360.0
}
