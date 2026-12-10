package com.derech.poc

import android.content.Context
import android.os.Handler

/**
 * הפסוקים הנוספים (extra.mp3): אילו קבוצות מושמעות. ההקלטה היא קובץ אחד, ולכן מדלגים בזמן ההשמעה
 * על הקבוצות שכובו בהגדרות, לפי הזמנים מניתוח ההקלטה (ראה VerseGroups).
 */
object ExtraVerses {
    /** הקבוצות, הזמן של כל אחת בהקלטה, ואם הזמנים רק הערכה (לפני שההקלטה נותחה). */
    class Plan(val groups: List<VerseGroup>, val ranges: List<LongArray>, val estimated: Boolean)

    @Volatile
    private var cache: Pair<String, Plan>? = null

    private fun text(c: Context): String? = Nusach.readText(c, Nusach.EXTRA_TEXT_FILE)

    /** הקבוצות שבקובץ הטקסט (לבחירה בהגדרות). */
    fun groups(c: Context): List<VerseGroup> = text(c)?.let { VerseGroups.groups(VerseGroups.lines(it)) } ?: emptyList()

    /** התוויות של הקבוצות הכבויות. */
    fun skipLabels(c: Context): Set<String> = VerseGroups.decode(Prefs.settings(c).extraSkip)

    /** האם יש בכלל מה להשמיע (לא כל הקבוצות כבויות). */
    fun anythingToPlay(c: Context): Boolean {
        val g = groups(c)
        if (g.isEmpty()) return true
        val skip = skipLabels(c)
        return g.any { it.label !in skip }
    }

    @Volatile
    private var computing = false

    /**
     * התוכנית מניתוח ההקלטה, אם כבר מוכנה. אחרת null (ואז אפשר להעריך לפי אורך ההקלטה),
     * ואם ההקלטה כבר פוענחה, החישוב מתחיל ברקע.
     */
    fun plan(c: Context): Plan? {
        val app = c.applicationContext
        val t = text(app) ?: return null
        val env = AudioEnvelope.cached(app, TripService.EXTRA_FILE) ?: return null
        val key = "${t.hashCode()}:${env.size}"
        cache?.takeIf { it.first == key }?.let { return it.second }
        if (!computing) {
            computing = true
            Thread {
                try {
                    compute(t, env, key)
                } finally {
                    computing = false
                }
            }.start()
        }
        return null
    }

    private fun compute(t: String, env: FloatArray, key: String) {
        val (phrases, lineOf) = VerseGroups.phrasesWithLines(t)
        val a = TextSync.analyze(phrases, env, AudioEnvelope.FRAME_MS)
        val groups = VerseGroups.groups(VerseGroups.lines(t))
        cache = key to Plan(groups, VerseGroups.ranges(a.starts, lineOf, groups, a.endMs), estimated = false)
    }

    /** ניתוח מראש ברקע (פענוח ההקלטה וחישוב הזמנים), כדי שהדילוג יהיה מדויק כבר מתחילת הפסוקים. */
    fun prepare(c: Context) {
        val app = c.applicationContext
        if (skipLabels(app).isEmpty() && !Prefs.settings(app).showPrayerText) return
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            val t = text(app) ?: return@Thread
            val env = AudioEnvelope.get(app, TripService.EXTRA_FILE) ?: return@Thread
            val key = "${t.hashCode()}:${env.size}"
            if (cache?.first != key) compute(t, env, key)
        }.start()
    }

    /** הערכה לפי אורך ההקלטה בלבד (כשהניתוח עוד לא מוכן). */
    private fun estimate(c: Context, durationMs: Long): Plan? {
        val t = text(c) ?: return null
        if (durationMs <= 0) return null
        val (phrases, lineOf) = VerseGroups.phrasesWithLines(t)
        val starts = TextSync.align(phrases.map { TextSync.weight(it) }, 0, durationMs, emptyList(), cont = phrases.map { it.cont })
        val groups = VerseGroups.groups(VerseGroups.lines(t))
        return Plan(groups, VerseGroups.ranges(starts, lineOf, groups, durationMs), estimated = true)
    }

    /**
     * בזמן ההשמעה של הפסוקים: כל 100 מ"ש בודקים אם המיקום בתוך קבוצה כבויה, וקופצים לקבוצה הפעילה הבאה
     * (או עוצרים, אם אין עוד). מחזיר פעולה שמפסיקה את הבדיקה. אם אין קבוצות כבויות, לא עושה כלום.
     */
    fun follow(c: Context, audio: AudioPlayer, main: Handler): () -> Unit {
        val skipLabels = skipLabels(c)
        if (skipLabels.isEmpty()) return {}
        val app = c.applicationContext
        var stopped = false
        var loggedPlan = false
        var est: Plan? = null
        val check = object : Runnable {
            override fun run() {
                if (stopped || !audio.isPlaying()) return
                val plan = plan(app) ?: est ?: estimate(app, audio.durationMs())?.also { est = it }
                if (plan != null) {
                    if (!loggedPlan) {
                        loggedPlan = true
                        AppLog.log(
                            "פסוקים",
                            "מדלג על: " + plan.groups.filter { it.label in skipLabels }.joinToString(", ") { it.label } +
                                if (plan.estimated) " (לפי הערכה, ההקלטה עוד לא נותחה)" else "",
                        )
                    }
                    when (val target = VerseGroups.jumpTarget(audio.positionMs(), plan.ranges, VerseGroups.skipped(plan.groups, skipLabels))) {
                        null -> {}
                        VerseGroups.END -> {
                            stopped = true
                            audio.stop()
                            return
                        }
                        else -> audio.seekTo(target)
                    }
                }
                main.postDelayed(this, 100)
            }
        }
        main.post(check)
        return {
            stopped = true
            main.removeCallbacks(check)
        }
    }
}
