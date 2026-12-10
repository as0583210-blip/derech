package com.derech.poc

import com.derech.poc.logic.PrayerState
import kotlinx.coroutines.flow.MutableStateFlow

data class GpsStatus(
    val hasFix: Boolean = false,
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val speedKmh: Float = 0f,
    val accuracyM: Float = 0f,
    val gpsTimeMs: Long = 0,
    val receivedAtMs: Long = 0,
)

data class TripStatus(
    val inTrip: Boolean = false,
    val distanceKm: Double = 0.0,
    val simulating: Boolean = false,
    /** היישוב שממנו יצאו, כשהזיהוי לפי גבולות. null = לפי מרחק. */
    val originCity: String? = null,
)

/** מצב משותף בין השירות למסך. */
object StatusStore {
    val gps = MutableStateFlow(GpsStatus())
    val trip = MutableStateFlow(TripStatus())
    val prayer = MutableStateFlow(PrayerState())
    val serviceRunning = MutableStateFlow(false)
    /** "חזרה אוטומטית אחרי הנעה": המערכת באמת מחוברת לשירות (לא רק שהמתג דולק). */
    val autoStartConnected = MutableStateFlow(false)
    /** "חזרה אוטומטית (נגישות)": המערכת מחוברת לשירות הנגישות. */
    val a11yConnected = MutableStateFlow(false)
}
