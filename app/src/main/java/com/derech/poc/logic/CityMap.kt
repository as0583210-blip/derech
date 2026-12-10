package com.derech.poc.logic

/**
 * גבולות יישובים (השטח הבנוי), לזיהוי יציאה מהעיר.
 *
 * פורמט הקובץ cities.txt, שורה לכל יישוב:
 *   שם|lat,lon;lat,lon;...|lat,lon;...
 * כל קטע אחרי "|" הוא מצולע אחד (ליישוב יכולים להיות כמה חלקים).
 * שורה שמתחילה ב-@ היא נקודת יישוב: @שם|lat,lon|דרגה (0 עיר, 1 עיירה, 2 כפר, 3 ישוב קטן). משמשת לשם היישוב שממנו יוצאים,
 * כי אזור בנוי אחד יכול לכלול כמה ערים צמודות.
 * שורות ריקות ושורות שמתחילות ב-# מדולגות.
 */
class City(val name: String, polygons: List<DoubleArray>) {
    // כל מצולע: [lat0, lon0, lat1, lon1, ...]
    private val polys = polygons.filter { it.size >= 6 }
    private val boxes = polys.map { p ->
        var minLat = 90.0; var maxLat = -90.0; var minLon = 180.0; var maxLon = -180.0
        for (i in p.indices step 2) {
            minLat = minOf(minLat, p[i]); maxLat = maxOf(maxLat, p[i])
            minLon = minOf(minLon, p[i + 1]); maxLon = maxOf(maxLon, p[i + 1])
        }
        doubleArrayOf(minLat, maxLat, minLon, maxLon)
    }

    val isEmpty get() = polys.isEmpty()

    /** המצולעים של היישוב ([lat0, lon0, lat1, lon1, ...]), למשל לדוח במחשב. */
    val polygons: List<DoubleArray> get() = polys

    /** המלבן החוסם של כל היישוב: [minLat, maxLat, minLon, maxLon]. */
    val bounds: DoubleArray = doubleArrayOf(
        boxes.minOfOrNull { it[0] } ?: 0.0, boxes.maxOfOrNull { it[1] } ?: 0.0,
        boxes.minOfOrNull { it[2] } ?: 0.0, boxes.maxOfOrNull { it[3] } ?: 0.0,
    )

    fun contains(lat: Double, lon: Double): Boolean {
        for (k in polys.indices) {
            val b = boxes[k]
            if (lat < b[0] || lat > b[1] || lon < b[2] || lon > b[3]) continue
            if (inside(polys[k], lat, lon)) return true
        }
        return false
    }

    /** בדיקת קרן (ray casting) לנקודה בתוך מצולע. */
    /**
     * המרחק במטרים מהנקודה לקו הגבול הקרוב של היישוב (חישוב מישורי מקורב), או null אם רחוק מ-maxM.
     */
    fun edgeDistanceM(lat: Double, lon: Double, maxM: Double): Double? {
        val kx = 111_320.0 * kotlin.math.cos(Math.toRadians(lat))
        val ky = 110_540.0
        val dLat = maxM / ky
        val dLon = maxM / kx
        var best: Double? = null
        for (k in polys.indices) {
            val b = boxes[k]
            if (lat < b[0] - dLat || lat > b[1] + dLat || lon < b[2] - dLon || lon > b[3] + dLon) continue
            val p = polys[k]
            val n = p.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val ax = (p[2 * j + 1] - lon) * kx; val ay = (p[2 * j] - lat) * ky
                val bx = (p[2 * i + 1] - lon) * kx; val by = (p[2 * i] - lat) * ky
                val dx = bx - ax; val dy = by - ay
                val len2 = dx * dx + dy * dy
                val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
                val cx = ax + t * dx; val cy = ay + t * dy
                val d = kotlin.math.sqrt(cx * cx + cy * cy)
                if (d <= maxM && (best == null || d < best)) best = d
                j = i
            }
        }
        return best
    }

    private fun inside(p: DoubleArray, lat: Double, lon: Double): Boolean {
        var result = false
        val n = p.size / 2
        var j = n - 1
        for (i in 0 until n) {
            val yi = p[2 * i]; val xi = p[2 * i + 1]
            val yj = p[2 * j]; val xj = p[2 * j + 1]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) result = !result
            j = i
        }
        return result
    }
}

class Place(val name: String, val lat: Double, val lon: Double, val rank: Int = 2)

class CityMap(val cities: List<City>, val places: List<Place> = emptyList()) {
    val size get() = cities.size

    // רשת חיפוש: לכל משבצת (בערך 2 ק"מ) רשימת היישובים שעוברים בה, כדי לא לעבור על כל היישובים בכל בדיקה
    private val grid = HashMap<Long, MutableList<City>>().also { g ->
        for (c in cities) {
            val b = c.bounds
            for (i in cell(b[0])..cell(b[1])) for (j in cell(b[2])..cell(b[3])) {
                g.getOrPut(key(i, j)) { mutableListOf() }.add(c)
            }
        }
    }

    private fun candidates(lat: Double, lon: Double): List<City> = grid[key(cell(lat), cell(lon))] ?: emptyList()

    // היישוב האחרון שנמצא: בנסיעה הנקודה הבאה כמעט תמיד באותו יישוב
    @Volatile
    private var lastHit: City? = null

    /** היישוב שהנקודה נמצאת בתוכו, או null אם היא בשטח פתוח (או ביישוב שאין עליו מידע). */
    fun cityAt(lat: Double, lon: Double): City? {
        lastHit?.let { if (it.contains(lat, lon)) return it }
        val c = candidates(lat, lon).firstOrNull { it.contains(lat, lon) }
        if (c != null) lastHit = c
        return c
    }

    /** היישוב שהקצה שלו הכי קרוב לנקודה, עד maxM מטרים, או null. */
    fun nearestCity(lat: Double, lon: Double, maxM: Double): City? {
        if (maxM <= 0) return null
        val r = kotlin.math.ceil(maxM / 1_800.0).toInt() // משבצת היא בערך 1.8 ק"מ ומעלה
        val near = LinkedHashSet<City>()
        for (di in -r..r) for (dj in -r..r) grid[key(cell(lat) + di, cell(lon) + dj)]?.let { near.addAll(it) }
        var best: City? = null
        var bestM = maxM
        for (c in near) {
            val d = c.edgeDistanceM(lat, lon, bestM) ?: continue
            if (d <= bestM) {
                bestM = d
                best = c
            }
        }
        return best
    }

    /**
     * היישוב שהנקודה בתוכו, ואם אין, היישוב שהקצה שלו הכי קרוב (עד maxM מטרים).
     * נקודת יציאה יכולה להיות בפארק או בחניה בשולי היישוב, מחוץ לקו הבתים.
     */
    fun cityAtOrNear(lat: Double, lon: Double, maxM: Double = 300.0): City? = cityAt(lat, lon) ?: nearestCity(lat, lon, maxM)

    /**
     * האם הנקודה בשטח פתוח: מחוץ לכל יישוב, ובמרחק של לפחות marginM מטרים מקצה היישוב הקרוב.
     */
    fun isOpenArea(lat: Double, lon: Double, marginM: Double = 0.0): Boolean {
        if (cityAt(lat, lon) != null) return false
        if (marginM <= 0) return true
        return cityAtOrNear(lat, lon, marginM) == null
    }

    /**
     * יישוב (חוץ מ-exclude) שנמצא לפנינו עד km ק"מ, בטווח של 40 מעלות לכל צד מכיוון הנסיעה.
     * נבדק בנקודות כל 100 מטר על חמש קרניים.
     */
    fun cityAhead(lat: Double, lon: Double, headingDeg: Double, km: Double, exclude: City?): City? =
        cityAhead(lat, lon, headingDeg, km) { it !== exclude }

    /** כמו למעלה, אבל רק יישוב שעונה על התנאי (למשל: רק יישוב המוצא). */
    fun cityAhead(lat: Double, lon: Double, headingDeg: Double, km: Double, accept: (City) -> Boolean): City? {
        val kx = 111.320 * kotlin.math.cos(Math.toRadians(lat))
        val ky = 110.540
        val steps = kotlin.math.ceil(km / 0.1).toInt().coerceAtLeast(1)
        for (i in 1..steps) {
            val d = minOf(i * 0.1, km)
            for (off in RAY_OFFSETS) {
                val b = Math.toRadians(headingDeg + off)
                val pLat = lat + d * kotlin.math.cos(b) / ky
                val pLon = lon + d * kotlin.math.sin(b) / kx
                val c = cityAt(pLat, pLon)
                if (c != null && accept(c)) return c
            }
        }
        return null
    }

    /** היישוב הראשון על קרן אחת בכיוון bearingDeg, עד km ק"מ (בדיקה כל 100 מטר), או null. */
    fun cityOnRay(lat: Double, lon: Double, bearingDeg: Double, km: Double): City? {
        val kx = 111.320 * kotlin.math.cos(Math.toRadians(lat))
        val ky = 110.540
        val b = Math.toRadians(bearingDeg)
        val steps = kotlin.math.ceil(km / 0.1).toInt().coerceAtLeast(1)
        for (i in 1..steps) {
            val d = minOf(i * 0.1, km)
            cityAt(lat + d * kotlin.math.cos(b) / ky, lon + d * kotlin.math.sin(b) / kx)?.let { return it }
        }
        return null
    }

    /**
     * האם הנקודה בין בתים משני הצדדים: בשמאל ובימין של כיוון הנסיעה (קרניים ב-60, 90 ו-120 מעלות לכל צד)
     * יש יישוב עד km ק"מ, ולפחות באחד הצדדים זה mustInclude. כך מזהים כביש בעמק בתוך העיר.
     */
    fun betweenSides(lat: Double, lon: Double, headingDeg: Double, km: Double, mustInclude: City?): Boolean {
        fun side(sign: Int): City? {
            var found: City? = null
            for (off in SIDE_OFFSETS) {
                val c = cityOnRay(lat, lon, headingDeg + sign * off, km) ?: continue
                if (c === mustInclude) return c
                if (found == null) found = c
            }
            return found
        }
        val left = side(-1) ?: return false
        val right = side(1) ?: return false
        return mustInclude == null || left === mustInclude || right === mustInclude
    }

    /**
     * שם היישוב שממנו יוצאים. אם ידוע האזור הבנוי (city): העיר או העיירה (דרגה 0-1) הקרובה ביותר שבתוכו,
     * ואם אין בו עיר או עיירה, היישוב הגדול ביותר והקרוב מביניהם.
     * כך בירושלים השם הוא "ירושלים" ולא שם של כפר צמוד, ובאזור בנוי של כמה ערים (גוש דן) השם של העיר שבה נמצאים.
     * לשכונות של ירושלים יש בקובץ נקודות נוספות בשם "ירושלים" (tools/extra_places.txt).
     */
    fun originName(lat: Double, lon: Double, city: City?): String? {
        if (city != null) {
            var best: Place? = null
            var bestKm = Double.MAX_VALUE
            for (p in places) {
                if (kotlin.math.abs(p.lat - lat) > 0.3 || kotlin.math.abs(p.lon - lon) > 0.3) continue
                if (!city.contains(p.lat, p.lon)) continue
                val km = Geo.distanceKm(lat, lon, p.lat, p.lon)
                val b = best
                // עיר ועיירה שוות ביניהן (הקרובה גוברת), ושתיהן גוברות על כפר
                val rank = if (p.rank <= 1) 1 else p.rank
                val bRank = b?.let { if (it.rank <= 1) 1 else it.rank }
                if (b == null || bRank == null || rank < bRank || (rank == bRank && km < bestKm)) {
                    best = p
                    bestKm = km
                }
            }
            best?.let { return it.name }
        }
        return placeNear(lat, lon)
    }

    /** שם היישוב הקרוב ביותר לנקודה (עד maxKm), או null. */
    fun placeNear(lat: Double, lon: Double, maxKm: Double = 5.0): String? {
        var best: Place? = null
        var bestKm = maxKm
        for (p in places) {
            if (kotlin.math.abs(p.lat - lat) > 0.1 || kotlin.math.abs(p.lon - lon) > 0.1) continue
            val km = Geo.distanceKm(lat, lon, p.lat, p.lon)
            if (km < bestKm) {
                bestKm = km
                best = p
            }
        }
        return best?.name
    }

    companion object {
        private val RAY_OFFSETS = doubleArrayOf(0.0, -20.0, 20.0, -40.0, 40.0)
        private val SIDE_OFFSETS = doubleArrayOf(90.0, 60.0, 120.0)
        private const val CELL_DEG = 0.02

        private fun cell(v: Double) = kotlin.math.floor(v / CELL_DEG).toInt()
        private fun key(i: Int, j: Int) = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)

        fun parse(text: String): CityMap {
            val list = mutableListOf<City>()
            val places = mutableListOf<Place>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                if (line.startsWith("@")) {
                    val parts = line.substring(1).split('|')
                    val c = parts.getOrNull(1)?.split(',')
                    val lat = c?.getOrNull(0)?.trim()?.toDoubleOrNull()
                    val lon = c?.getOrNull(1)?.trim()?.toDoubleOrNull()
                    val rank = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 2
                    if (lat != null && lon != null && parts[0].isNotBlank()) places += Place(parts[0].trim(), lat, lon, rank)
                    continue
                }
                val parts = line.split('|')
                if (parts.size < 2) continue
                val polys = parts.drop(1).mapNotNull { poly ->
                    val nums = ArrayList<Double>()
                    for (pt in poly.split(';')) {
                        val c = pt.split(',')
                        if (c.size != 2) continue
                        val lat = c[0].trim().toDoubleOrNull() ?: continue
                        val lon = c[1].trim().toDoubleOrNull() ?: continue
                        nums += lat; nums += lon
                    }
                    if (nums.size >= 6) nums.toDoubleArray() else null
                }
                val city = City(parts[0].trim(), polys)
                if (!city.isEmpty) list += city
            }
            return CityMap(list, places)
        }
    }
}
