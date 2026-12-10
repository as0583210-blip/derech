package com.derech.poc.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

/** הגדרות התראות הזמנים. כבויות כברירת מחדל: מפעילים ובוחרים שיטה לפי המנהג. */
data class ZmanSettings(
    val enabled: Boolean = false,
    /** להתריע רק בזמן נסיעה (ברירת מחדל), או בכל זמן שהמערכת דולקת. */
    val onlyDriving: Boolean = true,
    /** כמו בתפילת הדרך: AlertMode.FULL = צליל ובועה, AUDIO_ONLY = צליל (והקלטה) בלי בועה, VISUAL_ONLY = בועה בלי צליל. */
    val alertMode: Int = AlertMode.FULL,
    val shemaOn: Boolean = true, val shemaLead: Int = 20, val shemaMethod: Int = 0,
    val tefilaOn: Boolean = true, val tefilaLead: Int = 20, val tefilaMethod: Int = 0,
    val minchaOn: Boolean = false, val minchaLead: Int = 0, val minchaMethod: Int = 0,
    val shkiaOn: Boolean = true, val shkiaLead: Int = 30,
    val tzeitOn: Boolean = false, val tzeitLead: Int = 0,
    /** צאת הכוכבים: דקות אחרי השקיעה. */
    val tzeitMinutes: Int = 20,
    /** הדלקת נרות בערב שבת ויום טוב: שתי התראות (0 = בלי השנייה). */
    val candlesOn: Boolean = true, val candlesLead: Int = 60, val candlesLead2: Int = 30,
    /** הדלקת נרות: דקות לפני השקיעה, ובירושלים בנפרד. */
    val candleMinutes: Int = 30,
    val candleMinutesJerusalem: Int = 40,
)

enum class ZmanKind(val title: String, val file: String, val isEnd: Boolean) {
    SHEMA("סוף זמן קריאת שמע", "zman-shema.mp3", true),
    TEFILA("סוף זמן תפילה", "zman-tefila.mp3", true),
    MINCHA("מנחה גדולה", "zman-mincha.mp3", false),
    SHKIA("שקיעה", "zman-shkia.mp3", true),
    TZEIT("צאת הכוכבים", "zman-tzeit.mp3", false),
    CANDLES("הדלקת נרות", "zman-candles.mp3", true),
}

/** זמן של היום: method לשעות זמניות (null לשקיעה, צאת הכוכבים והדלקת נרות). */
data class ZmanTime(val kind: ZmanKind, val timeMs: Long, val method: Zmanim.Method? = null)

/** התראה שצריך להשמיע עכשיו. keys: כל ההתראות שהיא מכסה (לסימון "הושמעה"). */
data class ZmanDue(val time: ZmanTime, val lead: Int, val minutesLeft: Int, val keys: List<String>)

/**
 * התראות הזמנים, בלי תלות באנדרואיד. כל זמן: רשימת התראות מראש (דקות לפני). התראה מושמעת פעם אחת,
 * רק מהרגע שלה ועד הזמן עצמו (התראה "בזמן": עד 2 דקות אחריו). התראה שהוחמצה (המערכת כבויה) לא מושמעת מאוחר.
 */
object ZmanAlerts {
    val zone: ZoneId = ZoneId.of("Asia/Jerusalem")
    private val hhmm = DateTimeFormatter.ofPattern("HH:mm", Locale.US).withZone(zone)
    private const val ON_TIME_WINDOW_MS = 2 * 60_000L

    fun dateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /**
     * לתצוגה: זמן "סוף" מעוגל כלפי מטה, וזמן "התחלה" (מנחה גדולה, צאת הכוכבים) כלפי מעלה, כדי לא להטעות לקולא.
     */
    fun display(t: ZmanTime): String {
        val ms = if (t.kind.isEnd) t.timeMs else t.timeMs + 59_999
        return hhmm.format(Instant.ofEpochMilli(ms))
    }

    /** כל הזמנים של היום (גם כבויים), לתצוגה ולהתראות. הדלקת נרות רק בערב שבת או יום טוב. */
    fun times(date: LocalDate, lat: Double, lon: Double, z: ZmanSettings, jerusalem: Boolean): List<ZmanTime> {
        val d = Zmanim.day(date, lat, lon) ?: return emptyList()
        val shema = Zmanim.Method.of(z.shemaMethod)
        val tefila = Zmanim.Method.of(z.tefilaMethod)
        val mincha = Zmanim.Method.of(z.minchaMethod)
        val out = mutableListOf(
            ZmanTime(ZmanKind.SHEMA, Zmanim.sofZmanShema(d, shema), shema),
            ZmanTime(ZmanKind.TEFILA, Zmanim.sofZmanTefila(d, tefila), tefila),
            ZmanTime(ZmanKind.MINCHA, Zmanim.minchaGedola(d, mincha), mincha),
        )
        if (HebrewCalendar.isErev(date)) {
            val min = if (jerusalem) z.candleMinutesJerusalem else z.candleMinutes
            out += ZmanTime(ZmanKind.CANDLES, d.sunset - min * 60_000L)
        }
        out += ZmanTime(ZmanKind.SHKIA, d.sunset)
        out += ZmanTime(ZmanKind.TZEIT, d.sunset + z.tzeitMinutes * 60_000L)
        return out.sortedBy { it.timeMs }
    }

    fun enabled(k: ZmanKind, z: ZmanSettings): Boolean = when (k) {
        ZmanKind.SHEMA -> z.shemaOn
        ZmanKind.TEFILA -> z.tefilaOn
        ZmanKind.MINCHA -> z.minchaOn
        ZmanKind.SHKIA -> z.shkiaOn
        ZmanKind.TZEIT -> z.tzeitOn
        ZmanKind.CANDLES -> z.candlesOn
    }

    /** ההתראות מראש של כל זמן, בדקות (מהגדולה לקטנה). 0 = בזמן עצמו. */
    fun leads(k: ZmanKind, z: ZmanSettings): List<Int> = when (k) {
        ZmanKind.SHEMA -> listOf(z.shemaLead)
        ZmanKind.TEFILA -> listOf(z.tefilaLead)
        ZmanKind.MINCHA -> listOf(z.minchaLead)
        ZmanKind.SHKIA -> listOf(z.shkiaLead)
        ZmanKind.TZEIT -> listOf(z.tzeitLead)
        ZmanKind.CANDLES -> listOfNotNull(z.candlesLead, z.candlesLead2.takeIf { it > 0 })
    }.map { it.coerceAtLeast(0) }.distinct().sortedDescending()

    fun key(date: LocalDate, k: ZmanKind, lead: Int) = "$date|${k.name}|$lead"

    private fun window(timeMs: Long, lead: Int): LongRange =
        if (lead > 0) (timeMs - lead * 60_000L) until timeMs else timeMs until timeMs + ON_TIME_WINDOW_MS

    /**
     * ההתראות שצריך להשמיע עכשיו, לפי סדר הזמנים. אם כמה התראות של אותו זמן חלות יחד (למשל המערכת התעוררה
     * 20 דקות לפני הדלקת נרות: גם של שעה וגם של חצי שעה), מושמעת רק האחרונה, וכולן מסומנות.
     */
    fun due(nowMs: Long, lat: Double, lon: Double, z: ZmanSettings, jerusalem: Boolean, fired: Set<String>): List<ZmanDue> {
        if (!z.enabled) return emptyList()
        val date = dateOf(nowMs)
        val out = mutableListOf<ZmanDue>()
        for (t in times(date, lat, lon, z, jerusalem)) {
            if (!enabled(t.kind, z)) continue
            val ls = leads(t.kind, z)
            val active = ls.filter { nowMs in window(t.timeMs, it) && key(date, t.kind, it) !in fired }
            if (active.isEmpty()) continue
            val chosen = active.min()
            val keys = ls.filter { it >= chosen }.map { key(date, t.kind, it) }
            val left = ceil((t.timeMs - nowMs) / 60_000.0).toInt().coerceAtLeast(0)
            out += ZmanDue(t, chosen, left, keys)
        }
        return out
    }

    /** הטקסט בבועה ובלוג. */
    fun text(d: ZmanDue): String {
        val t = d.time
        val method = t.method?.let { " (${it.label})" } ?: ""
        return if (d.lead == 0 || d.minutesLeft <= 0) "עכשיו: ${t.kind.title}$method · ${display(t)}"
        else "${t.kind.title}$method בעוד ${d.minutesLeft} דק' · ${display(t)}"
    }
}
