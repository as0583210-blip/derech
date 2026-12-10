package com.derech.poc.logic

/**
 * מהירות לנסיעה, גם במערכות שלא מדווחות מהירות מה-GPS (או מדווחות תמיד 0).
 * כשאין מהירות מהמכשיר, היא מחושבת מהמרחק בין הנקודות ב-10 השניות האחרונות.
 * חלון ארוך מנטרל את הרעש של ה-GPS בעמידה (6 מטר ב-10 שניות הם כ-2 קמ"ש).
 */
class SpeedEstimator(
    private val windowMs: Long = 10_000,
    private val minSpanMs: Long = 3_000,
) {
    private val points = ArrayDeque<DoubleArray>() // זמן, lat, lon

    /** true אם המהירות האחרונה חושבה מהמיקום ולא דווחה מהמכשיר. */
    var usingComputed = false
        private set

    /** reportedKmh: המהירות מהמכשיר, או null אם לא דווחה. */
    fun speedKmh(timeMs: Long, lat: Double, lon: Double, reportedKmh: Double?): Double {
        if (points.isNotEmpty() && timeMs < points.last()[0]) points.clear() // השעון חזר אחורה
        points.addLast(doubleArrayOf(timeMs.toDouble(), lat, lon))
        while (points.size > 1 && timeMs - points.first()[0] > windowMs) points.removeFirst()

        val first = points.first()
        val spanMs = timeMs - first[0]
        val computed = if (spanMs >= minSpanMs) {
            Geo.distanceKm(first[1], first[2], lat, lon) / (spanMs / 3_600_000.0)
        } else null

        usingComputed = false
        return when {
            reportedKmh != null && reportedKmh > 0.5 -> reportedKmh
            computed == null -> reportedKmh ?: 0.0
            // אין מהירות מהמכשיר: לפי המיקום
            reportedKmh == null -> computed.also { usingComputed = true }
            // המכשיר אומר 0 אבל ברור שנוסעים: המכשיר לא באמת מדווח מהירות
            computed >= CLEARLY_MOVING_KMH -> computed.also { usingComputed = true }
            else -> 0.0
        }
    }

    companion object {
        const val CLEARLY_MOVING_KMH = 15.0
    }
}
