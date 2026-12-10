package com.derech.poc

import android.content.Context

/**
 * הטקסט שמוצג בזמן ההשמעה, והמיקום שלו לפי ההקלטה.
 * מתחיל מיד לפי אורך ההקלטה בלבד, ואחרי ניתוח ההקלטה (ברקע, פחות משנייה) לפי ההפסקות שבה.
 */
class TextFollower(c: Context, private val audio: AudioPlayer, val phrases: List<Phrase>, audioFile: String) {
    private val weights = phrases.map { TextSync.weight(it) }
    val spoken = BooleanArray(phrases.size) { weights[it] > 0 }
    private val cont = phrases.map { it.cont }

    @Volatile
    private var analyzed: Timeline? = null
    private var proportional: Timeline? = null

    private class Timeline(val starts: LongArray, val endMs: Long)

    init {
        val app = c.applicationContext
        Thread {
            val env = AudioEnvelope.get(app, audioFile) ?: return@Thread
            val a = TextSync.analyze(phrases, env, AudioEnvelope.FRAME_MS)
            analyzed = Timeline(a.starts, a.endMs)
            // נרשם בלוג פעם אחת לכל הקלטה (ולא בכל השמעה)
            if (logged.add(audioFile)) {
                AppLog.log(
                    "טקסט",
                    "ההקלטה $audioFile: דיבור %.1f–%.1f שנ', %d הפסקות, %d קטעים".format(a.speechStartMs / 1000.0, a.endMs / 1000.0, a.pauses, phrases.size),
                )
            }
        }.start()
    }

    private fun timeline(): Timeline? {
        analyzed?.let { return it }
        val dur = audio.durationMs()
        if (dur <= 0) return null
        return proportional?.takeIf { it.endMs == dur }
            ?: Timeline(TextSync.align(weights, 0, dur, emptyList(), cont = cont), dur).also { proportional = it }
    }

    /** מיקום הגלילה (0 עד מספר הקטעים). */
    fun position(): Double {
        val tl = timeline() ?: return 0.0
        return TextSync.position(tl.starts, spoken, tl.endMs, audio.positionMs())
    }

    /** הקטע שנקרא עכשיו, להדגשה. */
    fun current(): Int {
        val tl = timeline() ?: return -1
        return TextSync.current(tl.starts, spoken, audio.positionMs())
    }

    companion object {
        private val logged = java.util.Collections.synchronizedSet(HashSet<String>())

        /** הטקסט לנוסח, מחולק לקטעים. null אם אין טקסט. */
        fun phrasesFor(c: Context, n: Nusach): List<Phrase>? = phrasesFromFile(c, n.textFile)

        /** הטקסט מקובץ (למשל הפסוקים הנוספים), מחולק לקטעים. */
        fun phrasesFromFile(c: Context, file: String): List<Phrase>? =
            Nusach.readText(c, file)?.let { TextSync.phrases(it) }?.takeIf { it.isNotEmpty() }
    }
}
