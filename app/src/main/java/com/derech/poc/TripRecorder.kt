package com.derech.poc

import android.content.Context
import com.derech.poc.logic.Geo
import com.derech.poc.logic.Gpx
import com.derech.poc.logic.RecordedNote
import com.derech.poc.logic.Sample
import java.io.File
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * מקליט כל נסיעה אמיתית לקובץ GPX בזיכרון הפנימי (filesDir/trips).
 * הקובץ כולל גם את מה שהאפליקציה החליטה בדרך (התחלה, יציאה, שאלה, תשובה), כדי להשוות על המחשב.
 * דקות לפני תחילת הנסיעה נשמרות בזיכרון ונכתבות לקובץ כשהנסיעה מתחילה (נקודת המוצא קודמת לזיהוי).
 */
class TripRecorder(private val context: Context) {
    private val prefs = context.getSharedPreferences("recorder", Context.MODE_PRIVATE)
    private val before = ArrayDeque<Sample>()
    private var file: File? = null
    private var writer: Writer? = null
    private var lastWritten: Sample? = null
    private val pending = mutableListOf<RecordedNote>()

    val recording get() = writer != null

    /** אחרי עליית השירות באמצע נסיעה: ממשיכים לכתוב לאותו קובץ. */
    fun resume(inTrip: Boolean) {
        val name = prefs.getString("current", null) ?: return
        val f = File(dir(context), name)
        if (inTrip && f.exists()) {
            open(f, append = true)
            AppLog.log("הקלטה", "ממשיך להקליט את $name")
        } else {
            prefs.edit().remove("current").apply()
        }
    }

    /**
     * נקודת GPS אמיתית (לא בסימולציה), אחרי שהמזהה עיבד אותה.
     * inTrip: האם בנסיעה אחרי הנקודה. notes: מה קרה בנקודה הזו.
     */
    fun onSample(s: Sample, inTrip: Boolean, notes: List<RecordedNote>) {
        if (writer == null && inTrip) start(s)
        if (writer == null) {
            before.addLast(s)
            while (before.isNotEmpty() && s.timeMs - before.first().timeMs > BEFORE_MS) before.removeFirst()
            return
        }
        val all = notes + pending
        pending.clear()
        write(s, all)
        if (!inTrip) finish(null)
    }

    /** הערה (שאלה הוצגה, תשובה וכו'). נכתבת עם הנקודה הבאה. */
    fun note(text: String) {
        if (writer != null) pending += RecordedNote("NOTE", text)
    }

    /** סיום נסיעה שלא הגיע עם נקודה (למשל אחרי עמידה ארוכה בלי GPS). */
    fun finish(note: RecordedNote?) {
        val w = writer ?: return
        val last = lastWritten
        if (note != null) pending += note
        if (pending.isNotEmpty() && last != null) {
            runCatching { w.write(Gpx.point(last, pending.toList())) }
        }
        pending.clear()
        runCatching {
            w.write(Gpx.footer())
            w.close()
        }
        AppLog.log("הקלטה", "הנסיעה נשמרה: ${file?.name}")
        writer = null
        file = null
        lastWritten = null
        prefs.edit().remove("current").apply()
        cleanup()
    }

    private fun start(s: Sample) {
        val first = before.firstOrNull() ?: s
        val name = "trip-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(first.timeMs)) + ".gpx"
        val f = File(dir(context), name)
        open(f, append = false) ?: return
        runCatching {
            writer?.write(Gpx.header("נסיעה " + SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(first.timeMs))))
        }
        prefs.edit().putString("current", name).apply()
        AppLog.log("הקלטה", "מקליט את הנסיעה: $name")
        while (before.isNotEmpty()) write(before.removeFirst(), emptyList())
    }

    private fun open(f: File, append: Boolean): Writer? = try {
        f.parentFile?.mkdirs()
        java.io.FileOutputStream(f, append).bufferedWriter(Charsets.UTF_8).also {
            writer = it
            file = f
        }
    } catch (e: Exception) {
        AppLog.log("הקלטה", "לא ניתן לכתוב את קובץ הנסיעה: ${e.message}")
        null
    }

    private fun write(s: Sample, notes: List<RecordedNote>) {
        val w = writer ?: return
        val last = lastWritten
        // בעמידה לא כותבים כל שנייה: רק כשזזו, או פעם ב-20 שניות (פחות מהפער שנחשב "אין GPS")
        if (notes.isEmpty() && last != null && s.speedKmh < 5 &&
            s.timeMs - last.timeMs < 20_000 && Geo.distanceKm(last.lat, last.lon, s.lat, s.lon) < 0.015
        ) return
        try {
            w.write(Gpx.point(s, notes))
            w.flush()
            lastWritten = s
        } catch (e: Exception) {
            AppLog.log("הקלטה", "שגיאה בכתיבה: ${e.message}")
        }
    }

    /** השירות נעצר באמצע נסיעה: סוגרים את הקובץ בלי לסיים אותו, וממשיכים בו כשהשירות עולה שוב. */
    fun suspend() {
        runCatching { writer?.close() }
        writer = null
        file = null
    }

    /** שומרים רק את הנסיעות האחרונות. */
    private fun cleanup() {
        val files = list(context)
        files.drop(MAX_TRIPS).forEach { it.delete() }
    }

    companion object {
        private const val BEFORE_MS = 3 * 60_000L
        private const val MAX_TRIPS = 60

        fun dir(c: Context) = File(c.filesDir, "trips")

        /** כל קובצי הנסיעות, מהחדש לישן. */
        fun list(c: Context): List<File> =
            dir(c).listFiles { f -> f.isFile && f.name.endsWith(".gpx") }?.sortedByDescending { it.lastModified() } ?: emptyList()
    }
}
