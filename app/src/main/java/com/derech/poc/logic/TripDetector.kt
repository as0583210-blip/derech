package com.derech.poc.logic

data class Sample(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val speedKmh: Double,
    val accuracyM: Double,
)

/** איך נקבע יישוב המוצא בתחילת הנסיעה (מופיע בלוג). */
enum class OriginSource {
    /** נקודת ההתחלה בתוך יישוב. */
    IN_CITY,
    /** נקודת ההתחלה קרובה ליישוב (עד nearCityM מהקצה). */
    NEAR_CITY,
    /** לפי המקום האחרון שבו היינו בתוך יישוב (התנעה בלי קליטה). */
    LAST_CITY,
    /** לא נמצא יישוב: לפי מרחק, והיישוב הראשון שנכנסים אליו הופך למוצא. */
    NONE,
}

sealed interface TripEvent {
    data class Started(val timeMs: Long, val lat: Double, val lon: Double, val source: OriginSource = OriginSource.NONE) : TripEvent
    /**
     * cityName: היישוב שממנו יצאו, כשהזיהוי לפי גבולות. null = לפי מרחק.
     * drivenKm: כמה ק"מ נסעו בדרך מאז קצה היישוב (לפי גבולות בלבד).
     */
    data class CityExit(val timeMs: Long, val distanceKm: Double, val cityName: String? = null, val drivenKm: Double = 0.0) : TripEvent
    data class Ended(val timeMs: Long) : TripEvent
    /** נכנסו ליישוב אחר בדרך: הספירה מתחילה מחדש ממנו. */
    data class NewOrigin(val timeMs: Long, val cityName: String) : TripEvent
    /**
     * עברו את המרחק, אבל יש יישוב קרוב בכיוון הנסיעה: מחכים לראות אם זה היעד.
     * backToOrigin: היישוב שלפנינו הוא יישוב המוצא עצמו (למשל כביש שעובר בעמק בתוך העיר).
     */
    data class WaitingForCityAhead(
        val timeMs: Long, val drivenKm: Double, val aheadName: String? = null, val backToOrigin: Boolean = false,
    ) : TripEvent
}

/** מצב שנשמר במכשיר, כדי להמשיך את אותה נסיעה אחרי שינה, כיבוי או ניתוק מתח. */
data class DetectorSnapshot(
    val inTrip: Boolean = false,
    val originLat: Double = 0.0,
    val originLon: Double = 0.0,
    val exitReported: Boolean = false,
    val lastSampleMs: Long = 0,
    val stoppedSinceMs: Long = 0,
    val drivenOutsideKm: Double = 0.0,
    val insideOtherKm: Double = 0.0,
    val insideOriginKm: Double = 0.0,
    val waitingNoted: Boolean = false,
    val lastFixLat: Double = 0.0,
    val lastFixLon: Double = 0.0,
    val lastFixMs: Long = 0,
    val lastInsideLat: Double = 0.0,
    val lastInsideLon: Double = 0.0,
    val lastInsideMs: Long = 0,
)

/**
 * מזהה תחילת נסיעה, יציאה מהעיר וסיום נסיעה.
 *
 * יציאה מהעיר, כשיש גבולות יישובים (הגדרות המשתמש, לפי הוראת רב):
 * - שואלים אחרי sayAfterKm ק"מ של נסיעה בדרך (לא אווירי) מקצה יישוב המוצא, כשנמצאים בשטח פתוח.
 *   הדרך נמדדת בזהירות: צעד שמתקרב לקצה היישוב מוריד מהספירה (נסיעה החוצה וחזרה אינה יציאה),
 *   והספירה אף פעם לא קטנה מהמרחק האווירי לקצה (המינימום האפשרי של הדרך).
 * - ורק אם הדרך עד היישוב הבא ארוכה מ-minTripKm: אם בכיוון הנסיעה יש יישוב קרוב מהיתרה, מחכים.
 * - כביש בעמק פתוח בין שכונות (בתים משני הצדדים, לפחות בצד אחד של יישוב המוצא): מחכים, גם אחרי minTripKm.
 *   נכנסים אליו (300 מ' בפנים): הוא המוצא החדש. עוקפים אותו: שואלים כשהתנאי מתקיים.
 * - נגיעה בשטח יישוב המוצא (כביש לאורך הגבול) רק עוצרת את הספירה. מתאפסת אחרי 300 מ' בפנים.
 * - יישוב המוצא: הנקודה בתוך יישוב, או עד nearCityM מהקצה, או המקום האחרון שבו היינו בתוך יישוב
 *   (עד 5 ק"מ משם, למשל התנעה לפני קליטה). אחרת לפי מרחק, והיישוב הראשון שנכנסים אליו הופך למוצא.
 * - קפיצות GPS (יותר מ-200 קמ"ש) נזרקות. אחרי 3 ברצף המיקום החדש מתקבל, בלי לספור את הקפיצה.
 * אחרי שאין גבולות כלל: מרחק אווירי מנקודת המוצא, ברציפות כמה שניות.
 * בלי שום תלות באנדרואיד, ולכן נבדק בבדיקות אוטומטיות על המחשב.
 */
class TripDetector(
    private val cityMap: () -> CityMap? = { null },
    private val settings: () -> Settings,
) {
    var inTrip = false
        private set
    var originLat = 0.0
        private set
    var originLon = 0.0
        private set
    var exitReported = false
        private set
    var lastDistanceKm = 0.0
        private set
    /** היישוב של נקודת המוצא, אם הזיהוי לפי גבולות. */
    var originCity: City? = null
        private set
    /** שם היישוב שממנו יצאו. */
    var originName: String? = null
        private set
    /** כמה ק"מ נסעו בדרך מקצה יישוב המוצא. */
    var drivenOutsideKm = 0.0
        private set

    private var insideOtherKm = 0.0
    private var insideOriginKm = 0.0
    private var prevLat: Double? = null
    private var prevLon: Double? = null
    private var headingDeg: Double? = null
    /** הנקודות האחרונות (עד 200 מ'), לחישוב כיוון הנסיעה. */
    private val trail = ArrayDeque<DoubleArray>()
    private var waitingNoted = false
    private var lastEdgeKm: Double? = null
    private var lastFix: Sample? = null
    private var lastInside: Sample? = null
    private var jumpRejects = 0

    /**
     * תחילת נסיעה: הנקודות המהירות (מעל tripStartSpeedKmh) בחלון של tripStartWindowSeconds, עם הזמן שכל אחת מוסיפה.
     * בעיר הרמזורים קוטעים את התנועה, ולכן סופרים זמן מצטבר בחלון ולא דקה רצופה (לוג 25.10: 7 דקות נסיעה בירושלים לפני הזיהוי).
     */
    private val fastLog = ArrayDeque<Pair<Sample, Long>>()
    private var fastPrevMs: Long? = null
    private val candidate: Sample? get() = fastLog.firstOrNull()?.first
    private var stoppedSince: Long? = null
    private var farSince: Long? = null
    private var lastSampleMs: Long? = null

    /** כיוון הנסיעה במעלות (0 = צפון), או null אם עוד לא ידוע. */
    val heading: Double? get() = headingDeg

    fun onSample(s: Sample): List<TripEvent> {
        val st = settings()
        if (s.accuracyM > st.maxAccuracyM) return emptyList() // נקודה לא מדויקת נזרקת

        // קפיצת GPS: תזוזה לא אפשרית ביחס לנקודה הקודמת
        var relocated = false
        lastFix?.let { f ->
            val d = Geo.distanceKm(f.lat, f.lon, s.lat, s.lon)
            if (d >= JUMP_MIN_KM) {
                val dtMs = s.timeMs - f.timeMs
                val kmh = if (dtMs > 0) d / (dtMs / 3_600_000.0) else Double.MAX_VALUE
                if (kmh > MAX_PLAUSIBLE_KMH) {
                    if (jumpRejects < MAX_JUMP_REJECTS) {
                        jumpRejects++
                        return emptyList()
                    }
                    relocated = true // כמה פעמים ברצף: המיקום החדש אמיתי
                }
            }
        }
        jumpRejects = 0

        val out = mutableListOf<TripEvent>()
        val last = lastSampleMs
        lastSampleMs = s.timeMs
        val map = if (st.useCityBoundaries) cityMap() else null
        val here = map?.cityAt(s.lat, s.lon)

        if (inTrip) {
            // פער בלי נקודות (מערכת כבויה או בשינה) נחשב "לא נוסע"
            if (last != null && s.timeMs - last > GAP_MS && stoppedSince == null) stoppedSince = last
            val since = stoppedSince
            if (since != null && s.timeMs - since >= st.tripEndMinutes * 60_000L) {
                out += endTrip(s.timeMs)
            }
        }

        if (!inTrip) {
            val prevMs = fastPrevMs
            fastPrevMs = s.timeMs
            if (s.speedKmh > st.tripStartSpeedKmh) {
                // הזמן מהנקודה הקודמת, עד FAST_STEP_MAX_MS (פער בלי נקודות לא נספר כולו)
                val dt = if (prevMs == null) 1_000L else (s.timeMs - prevMs).coerceIn(0L, FAST_STEP_MAX_MS)
                fastLog.addLast(s to dt)
            }
            val windowMs = st.tripStartWindowSeconds * 1000L
            while (fastLog.isNotEmpty() && s.timeMs - fastLog.first().first.timeMs > windowMs) fastLog.removeFirst()
            if (fastLog.isNotEmpty() && fastLog.sumOf { it.second } >= st.tripStartSeconds * 1000L) {
                out += startTrip(s, st, map, here)
            }
            if (!inTrip) {
                remember(s, here)
                return out
            }
        }

        if (s.speedKmh < st.stopSpeedKmh) {
            if (stoppedSince == null) stoppedSince = s.timeMs
        } else {
            stoppedSince = null
        }

        // מרחק בדרך מהנקודה הקודמת (רק בנסיעה, כדי שרעש של GPS בעמידה לא יצטבר)
        var stepKm = 0.0
        val pLat = prevLat
        val pLon = prevLon
        if (pLat == null || pLon == null || relocated) {
            prevLat = s.lat
            prevLon = s.lon
            trail.clear()
            addToTrail(s.lat, s.lon)
        } else {
            val d = Geo.distanceKm(pLat, pLon, s.lat, s.lon)
            if (d >= 0.01) {
                if (s.speedKmh >= st.stopSpeedKmh) {
                    stepKm = d
                    addToTrail(s.lat, s.lon)
                }
                prevLat = s.lat
                prevLon = s.lon
            }
        }

        lastDistanceKm = Geo.distanceKm(originLat, originLon, s.lat, s.lon)
        if (!exitReported) {
            val origin = originCity
            if (map != null && origin != null) {
                boundaryStep(s, st, map, origin, here, stepKm, out)
            } else {
                // אין עדיין יישוב מוצא: היישוב הראשון שנוסעים בתוכו 300 מ' הופך למוצא
                if (map != null) {
                    if (here != null) {
                        insideOtherKm += stepKm
                        if (insideOtherKm >= OTHER_CITY_KM) {
                            setOrigin(map, here, s)
                            out += TripEvent.NewOrigin(s.timeMs, originName ?: here.name)
                        }
                    } else {
                        insideOtherKm = 0.0
                    }
                }
                if (originCity == null) distanceStep(s, st, out)
            }
        }
        remember(s, here)
        return out
    }

    private fun clearFast() {
        fastLog.clear()
        fastPrevMs = null
    }

    private fun remember(s: Sample, here: City?) {
        lastFix = s
        if (here != null) lastInside = s
    }

    private fun startTrip(s: Sample, st: Settings, map: CityMap?, here: City?): TripEvent {
        val start = candidate ?: s
        inTrip = true
        exitReported = false
        farSince = null
        stoppedSince = null
        clearFast()
        resetCounters()
        originLat = start.lat
        originLon = start.lon
        originCity = null
        originName = null
        var source = OriginSource.NONE
        if (map != null) {
            val inCity = map.cityAt(start.lat, start.lon)
            val near = if (inCity == null) map.nearestCity(start.lat, start.lon, st.nearCityM) else null
            val li = lastInside
            if (inCity != null) {
                originCity = inCity
                source = OriginSource.IN_CITY
            } else if (near != null) {
                originCity = near
                source = OriginSource.NEAR_CITY
            } else if (li != null && Geo.distanceKm(li.lat, li.lon, start.lat, start.lon) <= LAST_CITY_MAX_KM) {
                val c = map.cityAt(li.lat, li.lon)
                if (c != null) {
                    originCity = c
                    originLat = li.lat
                    originLon = li.lon
                    source = OriginSource.LAST_CITY
                }
            }
            val oc = originCity
            if (oc != null) {
                originName = map.originName(originLat, originLon, oc) ?: oc.name
                if (here == null) {
                    // הנסיעה זוהתה כשכבר בשטח פתוח: הספירה מתחילה מהמרחק לקצה, לא מאפס
                    val edgeKm = edgeKm(oc, s)
                    drivenOutsideKm = if (source == OriginSource.NEAR_CITY) {
                        minOf(Geo.distanceKm(start.lat, start.lon, s.lat, s.lon), edgeKm)
                    } else {
                        edgeKm
                    }
                    lastEdgeKm = edgeKm
                }
            }
        }
        return TripEvent.Started(s.timeMs, originLat, originLon, source)
    }

    private fun setOrigin(map: CityMap, city: City, s: Sample) {
        originCity = city
        originName = map.originName(s.lat, s.lon, city) ?: city.name
        originLat = s.lat
        originLon = s.lon
        farSince = null
        resetCounters()
    }

    private fun resetCounters() {
        drivenOutsideKm = 0.0
        insideOtherKm = 0.0
        insideOriginKm = 0.0
        waitingNoted = false
        lastEdgeKm = null
    }

    private fun edgeKm(city: City, s: Sample): Double =
        (city.edgeDistanceM(s.lat, s.lon, EDGE_SEARCH_M) ?: EDGE_SEARCH_M) / 1000.0

    private fun addToTrail(lat: Double, lon: Double) {
        trail.addLast(doubleArrayOf(lat, lon))
        // שומרים רק את 200 המטרים האחרונים (הנקודה הראשונה היא בסיס הכיוון)
        while (trail.size > 2 && Geo.distanceKm(trail[1][0], trail[1][1], lat, lon) >= HEADING_BASE_KM) trail.removeFirst()
        while (trail.size > MAX_TRAIL) trail.removeFirst()
        val base = trail.first()
        if (Geo.distanceKm(base[0], base[1], lat, lon) >= HEADING_MIN_KM) {
            headingDeg = Geo.bearingDeg(base[0], base[1], lat, lon)
        }
    }

    private fun distanceStep(s: Sample, st: Settings, out: MutableList<TripEvent>) {
        if (lastDistanceKm >= st.exitDistanceKm) {
            val far = farSince ?: s.timeMs.also { farSince = it }
            if (s.timeMs - far >= st.exitConfirmSeconds * 1000L) {
                exitReported = true
                out += TripEvent.CityExit(s.timeMs, lastDistanceKm, null)
            }
        } else {
            farSince = null
        }
    }

    private fun boundaryStep(
        s: Sample, st: Settings, map: CityMap, origin: City, here: City?, stepKm: Double, out: MutableList<TripEvent>,
    ) {
        when {
            here === origin -> {
                // בתוך יישוב המוצא: הספירה נעצרת, ומתאפסת רק אחרי 300 מ' בפנים (כביש לאורך הגבול)
                insideOtherKm = 0.0
                insideOriginKm += stepKm
                lastEdgeKm = 0.0
                if (insideOriginKm >= OTHER_CITY_KM && drivenOutsideKm > 0.0) {
                    drivenOutsideKm = 0.0
                    waitingNoted = false
                }
            }
            here != null -> {
                // ביישוב אחר. נגיעה קצרה לא משנה כלום; נסיעה בתוכו: הוא נקודת המוצא החדשה
                insideOriginKm = 0.0
                insideOtherKm += stepKm
                drivenOutsideKm += stepKm
                if (insideOtherKm >= OTHER_CITY_KM) {
                    setOrigin(map, here, s)
                    out += TripEvent.NewOrigin(s.timeMs, originName ?: here.name)
                }
            }
            else -> {
                insideOtherKm = 0.0
                insideOriginKm = 0.0
                val edgeKm = edgeKm(origin, s)
                val prevEdge = lastEdgeKm
                if (stepKm > 0.0) {
                    // צעד שמתקרב לקצה היישוב מוריד מהספירה
                    val approaching = prevEdge != null && edgeKm < prevEdge - maxOf(stepKm * 0.3, 0.005)
                    drivenOutsideKm += if (approaching) -stepKm else stepKm
                    lastEdgeKm = edgeKm
                } else if (prevEdge == null) {
                    lastEdgeKm = edgeKm
                }
                // הדרך תמיד לפחות המרחק האווירי לקצה
                drivenOutsideKm = maxOf(drivenOutsideKm, maxOf(edgeKm, 0.0))
                if (drivenOutsideKm >= st.sayAfterKm) {
                    val remaining = st.minTripKm - drivenOutsideKm
                    val heading = headingDeg
                    // יישוב אחר קרוב לפנינו: אולי זה היעד, והדרך קצרה מ-minTripKm
                    val other = if (remaining > 0 && heading != null) map.cityAhead(s.lat, s.lon, heading, remaining, origin) else null
                    // כביש בעמק בין שכונות (כמו בגין בירושלים): בתים משני צדי הכביש, ולפחות בצד אחד של יישוב המוצא.
                    // זו לא יציאה מהעיר, גם אחרי minTripKm. (כביש שעובר ליד קצה של העיר, בצד אחד בלבד, כן נחשב יציאה.)
                    val back = if (other == null && heading != null && map.betweenSides(s.lat, s.lon, heading, VALLEY_SIDE_KM, origin)) {
                        origin
                    } else null
                    if (other == null && back == null) {
                        exitReported = true
                        out += TripEvent.CityExit(s.timeMs, lastDistanceKm, originName ?: origin.name, drivenOutsideKm)
                    } else if (!waitingNoted) {
                        waitingNoted = true
                        out += if (other != null) {
                            TripEvent.WaitingForCityAhead(s.timeMs, drivenOutsideKm, other.name)
                        } else {
                            TripEvent.WaitingForCityAhead(s.timeMs, drivenOutsideKm, originName ?: origin.name, backToOrigin = true)
                        }
                    }
                }
            }
        }
    }

    /** נקרא כל חצי דקה, כדי לסיים נסיעה גם כשלא מגיעות נקודות GPS. */
    fun onTick(nowMs: Long): List<TripEvent> {
        if (!inTrip) return emptyList()
        val st = settings()
        val since = stoppedSince ?: lastSampleMs?.takeIf { nowMs - it > GAP_MS }
        return if (since != null && nowMs - since >= st.tripEndMinutes * 60_000L) listOf(endTrip(nowMs)) else emptyList()
    }

    fun snapshot() = DetectorSnapshot(
        inTrip, originLat, originLon, exitReported, lastSampleMs ?: 0, stoppedSince ?: 0,
        drivenOutsideKm, insideOtherKm, insideOriginKm, waitingNoted,
        lastFix?.lat ?: 0.0, lastFix?.lon ?: 0.0, lastFix?.timeMs ?: 0,
        lastInside?.lat ?: 0.0, lastInside?.lon ?: 0.0, lastInside?.timeMs ?: 0,
    )

    fun restore(s: DetectorSnapshot) {
        inTrip = s.inTrip
        originLat = s.originLat
        originLon = s.originLon
        exitReported = s.exitReported
        lastSampleMs = s.lastSampleMs.takeIf { it > 0 }
        stoppedSince = s.stoppedSinceMs.takeIf { it > 0 }
        drivenOutsideKm = s.drivenOutsideKm
        insideOtherKm = s.insideOtherKm
        insideOriginKm = s.insideOriginKm
        waitingNoted = s.waitingNoted
        lastFix = if (s.lastFixMs > 0) Sample(s.lastFixMs, s.lastFixLat, s.lastFixLon, 0.0, 0.0) else null
        lastInside = if (s.lastInsideMs > 0) Sample(s.lastInsideMs, s.lastInsideLat, s.lastInsideLon, 0.0, 0.0) else null
        jumpRejects = 0
        clearFast()
        farSince = null
        prevLat = null
        prevLon = null
        trail.clear()
        headingDeg = null
        resolveOriginCity()
    }

    /** מחפש מחדש את יישוב המוצא (אחרי שחזור, או אחרי שנטען קובץ גבולות חדש). */
    fun resolveOriginCity() {
        val map = if (settings().useCityBoundaries) cityMap() else null
        originCity = if (inTrip && map != null) {
            map.cityAt(originLat, originLon) ?: map.nearestCity(originLat, originLon, settings().nearCityM)
        } else {
            null
        }
        originName = originCity?.let { map?.originName(originLat, originLon, it) ?: it.name }
    }

    /**
     * "לשאול שוב היום": היציאה הבאה מהעיר תיחשב שוב, גם באמצע נסיעה.
     * נקודת המוצא: היישוב שבו נמצאים עכשיו (או הקרוב, עד nearCityM). בשטח פתוח: לפי מרחק מכאן,
     * או היישוב הראשון שנכנסים אליו. מחוץ לנסיעה אין מה לעשות: הנסיעה הבאה מתחילה מאפס ממילא.
     */
    fun rearm() {
        if (!inTrip) return
        exitReported = false
        farSince = null
        resetCounters()
        val f = lastFix ?: return
        originLat = f.lat
        originLon = f.lon
        val st = settings()
        val map = if (st.useCityBoundaries) cityMap() else null
        val inside = map?.cityAt(f.lat, f.lon)
        val c = inside ?: map?.nearestCity(f.lat, f.lon, st.nearCityM)
        originCity = c
        originName = c?.let { map?.originName(f.lat, f.lon, it) ?: it.name }
        if (c != null && inside == null) {
            drivenOutsideKm = edgeKm(c, f)
            lastEdgeKm = drivenOutsideKm
        }
    }

    fun reset() {
        endTrip(0)
        lastSampleMs = null
        lastFix = null
        lastInside = null
        jumpRejects = 0
    }

    private fun endTrip(timeMs: Long): TripEvent {
        inTrip = false
        exitReported = false
        stoppedSince = null
        farSince = null
        clearFast()
        lastDistanceKm = 0.0
        originCity = null
        originName = null
        resetCounters()
        prevLat = null
        prevLon = null
        trail.clear()
        headingDeg = null
        return TripEvent.Ended(timeMs)
    }

    companion object {
        const val GAP_MS = 60_000L
        /** בתחילת נסיעה: נקודה מהירה מוסיפה לכל היותר את הזמן הזה (מנהרה או פער בקליטה לא נספרים כולם). */
        const val FAST_STEP_MAX_MS = 5_000L
        /** נסיעה של יותר מזה בתוך יישוב: הוא נקודת המוצא החדשה (או, ביישוב המוצא, הספירה מתאפסת). */
        const val OTHER_CITY_KM = 0.3
        /** מהירות שמעליה תזוזה נחשבת קפיצת GPS. */
        const val MAX_PLAUSIBLE_KMH = 200.0
        /** תזוזה קטנה מזה לא נבדקת כקפיצה. */
        const val JUMP_MIN_KM = 0.1
        /** אחרי כמה קפיצות ברצף המיקום החדש מתקבל. */
        const val MAX_JUMP_REJECTS = 3
        /** כיוון הנסיעה לפי המטרים האחרונים האלה. */
        const val HEADING_BASE_KM = 0.2
        const val HEADING_MIN_KM = 0.05
        private const val MAX_TRAIL = 200
        /** המקום האחרון בתוך יישוב נחשב מוצא עד המרחק הזה ממנו. */
        const val LAST_CITY_MAX_KM = 5.0
        /** עמק בתוך העיר: בתים משני צדי הכביש עד המרחק הזה (מכל צד). */
        const val VALLEY_SIDE_KM = 0.6
        /** עד כמה רחוק מחפשים את קצה היישוב. */
        const val EDGE_SEARCH_M = 10_000.0
    }
}
