package com.derech.poc.logic

import java.time.Instant
import java.time.OffsetDateTime

/** נקודה בקובץ נסיעה. notes: מה האפליקציה עשתה בנקודה הזו (אם נרשם). */
class GpxPoint(val sample: Sample, val notes: List<RecordedNote>)

/** אירוע שנרשם בזמן הנסיעה ברכב. kind: START, EXIT, ORIGIN, WAIT, END, NOTE. */
data class RecordedNote(val kind: String, val text: String)

class GpxTrack(val name: String?, val points: List<GpxPoint>) {
    val samples: List<Sample> get() = points.map { it.sample }

    /** הנקודות, כשהזמן מוזז כך שהנקודה הראשונה היא startAtMs (לסימולציה). */
    fun samplesFrom(startAtMs: Long): List<Sample> {
        val t0 = points.firstOrNull()?.sample?.timeMs ?: return emptyList()
        return points.map { it.sample.copy(timeMs = startAtMs + (it.sample.timeMs - t0)) }
    }

    val durationMs: Long get() = if (points.size < 2) 0 else points.last().sample.timeMs - points.first().sample.timeMs

    /** אורך המסלול בק"מ (בלי קפיצות של GPS לא מדויק). */
    val lengthKm: Double
        get() {
            var km = 0.0
            var prev: Sample? = null
            for (p in points) {
                val s = p.sample
                if (s.accuracyM > 100) continue
                prev?.let { km += Geo.distanceKm(it.lat, it.lon, s.lat, s.lon) }
                prev = s
            }
            return km
        }
}

/**
 * קריאה וכתיבה של קבצי GPX (מסלול נסיעה).
 * הקבצים שהאפליקציה מקליטה שומרים גם מהירות ודיוק, כדי שההרצה על המחשב תהיה כמו ברכב.
 * קבצים מתוכנות אחרות נקראים גם הם: כשאין מהירות, היא מחושבת מהמרחק בין הנקודות.
 */
object Gpx {
    const val NOTE_SEPARATOR = " || "

    private val trkpt = Regex("""<trkpt\b([^>]*?)>(.*?)</trkpt>""", RegexOption.DOT_MATCHES_ALL)
    private val latAttr = Regex("""\blat\s*=\s*["']([-+\d.eE]+)["']""")
    private val lonAttr = Regex("""\blon\s*=\s*["']([-+\d.eE]+)["']""")
    private val time = Regex("""<time>\s*([^<]+?)\s*</time>""")
    private val spd = Regex("""<(?:\w+:)?spd>\s*([-\d.eE]+)\s*</""")
    private val speedMs = Regex("""<(?:\w+:)?speed>\s*([-\d.eE]+)\s*</""")
    private val acc = Regex("""<(?:\w+:)?acc>\s*([-\d.eE]+)\s*</""")
    private val desc = Regex("""<desc>(.*?)</desc>""", RegexOption.DOT_MATCHES_ALL)
    private val trkName = Regex("""<trk>\s*<name>(.*?)</name>""", RegexOption.DOT_MATCHES_ALL)

    fun parse(text: String): GpxTrack {
        val name = trkName.find(text)?.groupValues?.get(1)?.let { unescape(it.trim()) }
        class Raw(val lat: Double, val lon: Double, val t: Long, val speed: Double?, val acc: Double?, val notes: List<RecordedNote>)

        val raw = mutableListOf<Raw>()
        for (m in trkpt.findAll(text)) {
            val attrs = m.groupValues[1]
            val body = m.groupValues[2]
            val lat = latAttr.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            val lon = lonAttr.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            val t = time.find(body)?.groupValues?.get(1)?.let { parseTime(it) } ?: continue
            val speed = spd.find(body)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: speedMs.find(body)?.groupValues?.get(1)?.toDoubleOrNull()?.let { it * 3.6 }
            val a = acc.find(body)?.groupValues?.get(1)?.toDoubleOrNull()
            val notes = desc.find(body)?.groupValues?.get(1)?.let { parseNotes(unescape(it)) } ?: emptyList()
            raw += Raw(lat, lon, t, speed, a, notes)
        }
        val points = raw.mapIndexed { i, r ->
            val speed = r.speed ?: run {
                // אין מהירות בקובץ: לפי המרחק לנקודה הבאה (או הקודמת, בנקודה האחרונה)
                val j = if (i + 1 < raw.size) i + 1 else i - 1
                if (j < 0) 0.0 else {
                    val o = raw[j]
                    val dt = kotlin.math.abs(o.t - r.t) / 3_600_000.0
                    if (dt > 0) Geo.distanceKm(r.lat, r.lon, o.lat, o.lon) / dt else 0.0
                }
            }
            GpxPoint(Sample(r.t, r.lat, r.lon, speed, r.acc ?: 5.0), r.notes)
        }
        return GpxTrack(name, points)
    }

    private fun parseTime(s: String): Long? =
        runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(s + "Z").toEpochMilli() }.getOrNull()

    private fun parseNotes(text: String): List<RecordedNote> =
        text.split(NOTE_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
            val colon = part.indexOf(": ")
            val kind = if (colon in 1..8) part.substring(0, colon) else ""
            if (kind.isNotEmpty() && kind.all { it in 'A'..'Z' }) RecordedNote(kind, part.substring(colon + 2))
            else RecordedNote("NOTE", part)
        }

    // ---------- כתיבה ----------

    fun header(name: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<gpx version=\"1.1\" creator=\"DerechPoc\" xmlns=\"http://www.topografix.com/GPX/1/1\" " +
            "xmlns:d=\"https://derech.app/gpx\">\n" +
            "<trk><name>${escape(name)}</name><trkseg>\n"

    fun point(s: Sample, notes: List<RecordedNote> = emptyList()): String {
        val sb = StringBuilder()
        sb.append("<trkpt lat=\"").append("%.6f".format(java.util.Locale.US, s.lat))
            .append("\" lon=\"").append("%.6f".format(java.util.Locale.US, s.lon)).append("\">")
        sb.append("<time>").append(Instant.ofEpochMilli(s.timeMs)).append("</time>")
        if (notes.isNotEmpty()) {
            sb.append("<desc>").append(escape(notes.joinToString(NOTE_SEPARATOR) { "${it.kind}: ${it.text}" })).append("</desc>")
        }
        sb.append("<extensions><d:spd>").append("%.1f".format(java.util.Locale.US, s.speedKmh))
            .append("</d:spd><d:acc>").append("%.0f".format(java.util.Locale.US, s.accuracyM))
            .append("</d:acc></extensions></trkpt>\n")
        return sb.toString()
    }

    fun footer(): String = "</trkseg></trk>\n</gpx>\n"

    fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun unescape(s: String) =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
