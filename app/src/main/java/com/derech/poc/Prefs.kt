package com.derech.poc

import android.content.Context
import android.content.SharedPreferences
import com.derech.poc.logic.AlertMode
import com.derech.poc.logic.DetectorSnapshot
import com.derech.poc.logic.Phase
import com.derech.poc.logic.PrayerState
import com.derech.poc.logic.Settings
import com.derech.poc.logic.ZmanSettings

/** הגדרות המשתמש ומצב שמור, ב-SharedPreferences. */
object Prefs {
    private fun settingsPrefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun statePrefs(c: Context) = c.getSharedPreferences("state", Context.MODE_PRIVATE)

    fun settings(c: Context): Settings {
        val p = settingsPrefs(c)
        val d = Settings()
        return d.copy(
            enabled = p.getBoolean("enabled", d.enabled),
            exitDistanceKm = p.getFloat("exitDistanceKm", d.exitDistanceKm.toFloat()).toDouble(),
            snoozeMinutes = p.getInt("snoozeMinutes", d.snoozeMinutes),
            maxSnoozes = p.getInt("maxSnoozes", d.maxSnoozes),
            tripEndMinutes = p.getInt("tripEndMinutes", d.tripEndMinutes),
            bubbleTimeoutSec = p.getInt("bubbleTimeoutSec", d.bubbleTimeoutSec),
            playExtraVerses = p.getBoolean("playExtraVerses", d.playExtraVerses),
            speechSpeedPct = p.getInt("speechSpeedPct", d.speechSpeedPct),
            noAnswerMeansYes = p.getBoolean("noAnswerMeansYes", d.noAnswerMeansYes),
            useCityBoundaries = p.getBoolean("useCityBoundaries", d.useCityBoundaries),
            sayAfterKm = p.getFloat("sayAfterKm", d.sayAfterKm.toFloat()).toDouble(),
            minTripKm = p.getFloat("minTripKm", d.minTripKm.toFloat()).toDouble(),
            nearCityM = p.getFloat("nearCityM", d.nearCityM.toFloat()).toDouble(),
            playbackVolumePct = p.getInt("playbackVolumePct", d.playbackVolumePct),
            bubbleTheme = p.getInt("bubbleTheme", d.bubbleTheme),
            bubblePosition = p.getInt("bubblePosition", d.bubblePosition),
            startupSound = p.getBoolean("startupSound", d.startupSound),
            startupSoundMinOffMin = p.getInt("startupSoundMinOffMin", d.startupSoundMinOffMin),
            extraSkip = p.getString("extraSkip", d.extraSkip) ?: d.extraSkip,
            autoExport = p.getBoolean("autoExport", d.autoExport),
            nusach = p.getInt("nusach", d.nusach),
            showPrayerText = p.getBoolean("showPrayerText", d.showPrayerText),
            wheelButtons = p.getBoolean("wheelButtons", d.wheelButtons),
            alertMode = AlertMode.of(p.getInt("alertMode", d.alertMode)),
            visualBubbleSec = p.getInt("visualBubbleSec", d.visualBubbleSec),
            zman = zman(p),
        )
    }

    private fun zman(p: SharedPreferences): ZmanSettings {
        val d = ZmanSettings()
        return ZmanSettings(
            enabled = p.getBoolean("z_enabled", d.enabled),
            onlyDriving = p.getBoolean("z_onlyDriving", d.onlyDriving),
            alertMode = AlertMode.of(p.getInt("z_alertMode", d.alertMode)),
            shemaOn = p.getBoolean("z_shemaOn", d.shemaOn), shemaLead = p.getInt("z_shemaLead", d.shemaLead),
            shemaMethod = p.getInt("z_shemaMethod", d.shemaMethod),
            tefilaOn = p.getBoolean("z_tefilaOn", d.tefilaOn), tefilaLead = p.getInt("z_tefilaLead", d.tefilaLead),
            tefilaMethod = p.getInt("z_tefilaMethod", d.tefilaMethod),
            minchaOn = p.getBoolean("z_minchaOn", d.minchaOn), minchaLead = p.getInt("z_minchaLead", d.minchaLead),
            minchaMethod = p.getInt("z_minchaMethod", d.minchaMethod),
            shkiaOn = p.getBoolean("z_shkiaOn", d.shkiaOn), shkiaLead = p.getInt("z_shkiaLead", d.shkiaLead),
            tzeitOn = p.getBoolean("z_tzeitOn", d.tzeitOn), tzeitLead = p.getInt("z_tzeitLead", d.tzeitLead),
            tzeitMinutes = p.getInt("z_tzeitMinutes", d.tzeitMinutes),
            candlesOn = p.getBoolean("z_candlesOn", d.candlesOn), candlesLead = p.getInt("z_candlesLead", d.candlesLead),
            candlesLead2 = p.getInt("z_candlesLead2", d.candlesLead2),
            candleMinutes = p.getInt("z_candleMinutes", d.candleMinutes),
            candleMinutesJerusalem = p.getInt("z_candleMinutesJerusalem", d.candleMinutesJerusalem),
        )
    }

    private fun SharedPreferences.Editor.putZman(z: ZmanSettings): SharedPreferences.Editor =
        putBoolean("z_enabled", z.enabled)
            .putBoolean("z_onlyDriving", z.onlyDriving)
            .putInt("z_alertMode", z.alertMode)
            .putBoolean("z_shemaOn", z.shemaOn).putInt("z_shemaLead", z.shemaLead).putInt("z_shemaMethod", z.shemaMethod)
            .putBoolean("z_tefilaOn", z.tefilaOn).putInt("z_tefilaLead", z.tefilaLead).putInt("z_tefilaMethod", z.tefilaMethod)
            .putBoolean("z_minchaOn", z.minchaOn).putInt("z_minchaLead", z.minchaLead).putInt("z_minchaMethod", z.minchaMethod)
            .putBoolean("z_shkiaOn", z.shkiaOn).putInt("z_shkiaLead", z.shkiaLead)
            .putBoolean("z_tzeitOn", z.tzeitOn).putInt("z_tzeitLead", z.tzeitLead).putInt("z_tzeitMinutes", z.tzeitMinutes)
            .putBoolean("z_candlesOn", z.candlesOn).putInt("z_candlesLead", z.candlesLead).putInt("z_candlesLead2", z.candlesLead2)
            .putInt("z_candleMinutes", z.candleMinutes).putInt("z_candleMinutesJerusalem", z.candleMinutesJerusalem)

    /** התראות הזמנים שכבר הושמעו (היום ואתמול), כדי לא להשמיע שוב, גם אחרי שהאפליקציה עולה מחדש. */
    fun zmanFired(c: Context): Set<String> =
        (statePrefs(c).getString("zmanFired", "") ?: "").split('\n').filter { it.isNotBlank() }.toSet()

    fun addZmanFired(c: Context, keys: List<String>, today: java.time.LocalDate) {
        // נשמרות רק של היום ושל אתמול (המפתח מתחיל בתאריך)
        val keep = setOf(today.toString(), today.minusDays(1).toString())
        val all = (zmanFired(c) + keys).filter { it.substringBefore('|') in keep }
        statePrefs(c).edit().putString("zmanFired", all.joinToString("\n")).apply()
    }

    fun saveSettings(c: Context, s: Settings) {
        settingsPrefs(c).edit()
            .putBoolean("enabled", s.enabled)
            .putFloat("exitDistanceKm", s.exitDistanceKm.toFloat())
            .putInt("snoozeMinutes", s.snoozeMinutes)
            .putInt("maxSnoozes", s.maxSnoozes)
            .putInt("tripEndMinutes", s.tripEndMinutes)
            .putInt("bubbleTimeoutSec", s.bubbleTimeoutSec)
            .putBoolean("playExtraVerses", s.playExtraVerses)
            .putInt("speechSpeedPct", s.speechSpeedPct)
            .putBoolean("noAnswerMeansYes", s.noAnswerMeansYes)
            .putBoolean("useCityBoundaries", s.useCityBoundaries)
            .putFloat("sayAfterKm", s.sayAfterKm.toFloat())
            .putFloat("minTripKm", s.minTripKm.toFloat())
            .putFloat("nearCityM", s.nearCityM.toFloat())
            .putInt("playbackVolumePct", s.playbackVolumePct)
            .putInt("bubbleTheme", s.bubbleTheme)
            .putInt("bubblePosition", s.bubblePosition)
            .putBoolean("startupSound", s.startupSound)
            .putInt("startupSoundMinOffMin", s.startupSoundMinOffMin)
            .putString("extraSkip", s.extraSkip)
            .putBoolean("autoExport", s.autoExport)
            .putInt("nusach", s.nusach)
            .putBoolean("showPrayerText", s.showPrayerText)
            .putBoolean("wheelButtons", s.wheelButtons)
            .putInt("alertMode", s.alertMode)
            .putInt("visualBubbleSec", s.visualBubbleSec)
            .putZman(s.zman)
            .apply()
    }

    /** מתי ולמה השירות עלה בפעם האחרונה (מוצג במסך הראשי), ונוסף להיסטוריית העליות. */
    fun saveLastStart(c: Context, reason: String) {
        val now = System.currentTimeMillis()
        val p = statePrefs(c)
        val line = "$now|" + reason.replace('\n', ' ').replace('|', '/')
        val history = (listOf(line) + (p.getString("startHistory", "") ?: "").split('\n').filter { it.isNotBlank() })
            .take(START_HISTORY_MAX)
        p.edit()
            .putLong("lastStartMs", now)
            .putString("lastStartReason", reason)
            .putString("startHistory", history.joinToString("\n"))
            .apply()
    }

    /** העליות האחרונות, מהחדשה לישנה: (זמן, סיבה). */
    fun startHistory(c: Context): List<Pair<Long, String>> =
        (statePrefs(c).getString("startHistory", "") ?: "").split('\n').mapNotNull { line ->
            val i = line.indexOf('|')
            if (i <= 0) null else line.substring(0, i).toLongOrNull()?.let { it to line.substring(i + 1) }
        }

    /** פתיחה ידנית של האפליקציה (לא עלייה לבד). */
    const val MANUAL_START = "פתיחת האפליקציה"
    private const val START_HISTORY_MAX = 30

    fun lastStart(c: Context): Pair<Long, String> {
        val p = statePrefs(c)
        return p.getLong("lastStartMs", 0) to (p.getString("lastStartReason", "") ?: "")
    }

    fun loadPrayer(c: Context): PrayerState {
        val p = statePrefs(c)
        return PrayerState(
            phase = runCatching { Phase.valueOf(p.getString("phase", "READY")!!) }.getOrDefault(Phase.READY),
            day = p.getString("day", "") ?: "",
            snoozeCount = p.getInt("snoozeCount", 0),
            snoozeUntilMs = p.getLong("snoozeUntilMs", 0),
            doneAtMs = p.getLong("doneAtMs", 0),
            said = p.getBoolean("said", false),
            reminded = p.getBoolean("reminded", false),
        )
    }

    fun savePrayer(c: Context, s: PrayerState) {
        statePrefs(c).edit()
            .putString("phase", s.phase.name)
            .putString("day", s.day)
            .putInt("snoozeCount", s.snoozeCount)
            .putLong("snoozeUntilMs", s.snoozeUntilMs)
            .putLong("doneAtMs", s.doneAtMs)
            .putBoolean("said", s.said)
            .putBoolean("reminded", s.reminded)
            .apply()
    }

    fun loadDetector(c: Context): DetectorSnapshot {
        val p = statePrefs(c)
        return DetectorSnapshot(
            inTrip = p.getBoolean("inTrip", false),
            originLat = p.getFloat("originLat", 0f).toDouble(),
            originLon = p.getFloat("originLon", 0f).toDouble(),
            exitReported = p.getBoolean("exitReported", false),
            lastSampleMs = p.getLong("lastSampleMs", 0),
            stoppedSinceMs = p.getLong("stoppedSinceMs", 0),
            drivenOutsideKm = p.getDouble("drivenOutsideKm"),
            insideOtherKm = p.getDouble("insideOtherKm"),
            insideOriginKm = p.getDouble("insideOriginKm"),
            waitingNoted = p.getBoolean("waitingNoted", false),
            lastFixLat = p.getDouble("lastFixLat"),
            lastFixLon = p.getDouble("lastFixLon"),
            lastFixMs = p.getLong("lastFixMs", 0),
            lastInsideLat = p.getDouble("lastInsideLat"),
            lastInsideLon = p.getDouble("lastInsideLon"),
            lastInsideMs = p.getLong("lastInsideMs", 0),
        )
    }

    fun saveDetector(c: Context, s: DetectorSnapshot) {
        statePrefs(c).edit()
            .putBoolean("inTrip", s.inTrip)
            .putFloat("originLat", s.originLat.toFloat())
            .putFloat("originLon", s.originLon.toFloat())
            .putBoolean("exitReported", s.exitReported)
            .putLong("lastSampleMs", s.lastSampleMs)
            .putLong("stoppedSinceMs", s.stoppedSinceMs)
            .putDouble("drivenOutsideKm", s.drivenOutsideKm)
            .putDouble("insideOtherKm", s.insideOtherKm)
            .putDouble("insideOriginKm", s.insideOriginKm)
            .putBoolean("waitingNoted", s.waitingNoted)
            .putDouble("lastFixLat", s.lastFixLat)
            .putDouble("lastFixLon", s.lastFixLon)
            .putLong("lastFixMs", s.lastFixMs)
            .putDouble("lastInsideLat", s.lastInsideLat)
            .putDouble("lastInsideLon", s.lastInsideLon)
            .putLong("lastInsideMs", s.lastInsideMs)
            .apply()
    }

    // מספר עשרוני בדיוק מלא (Float מאבד דיוק בקואורדינטות ובמונים)
    private fun SharedPreferences.getDouble(key: String): Double =
        java.lang.Double.longBitsToDouble(getLong(key, 0L))

    private fun SharedPreferences.Editor.putDouble(key: String, v: Double): SharedPreferences.Editor =
        putLong(key, java.lang.Double.doubleToRawLongBits(v))
}
