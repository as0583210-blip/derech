package com.derech.poc

/**
 * קבוצה בפסוקים הנוספים: שורה בקובץ הטקסט, או כמה שורות זהות ברצף (פסוק שאומרים 3 פעמים).
 * label: המילים הראשונות, לזיהוי בהגדרות (נשמר כך, ולכן לא תלוי במיקום בקובץ).
 */
data class VerseGroup(val label: String, val firstLine: Int, val lastLine: Int) {
    val times: Int get() = lastLine - firstLine + 1
}

/**
 * בחירת הפסוקים הנוספים שמושמעים. בלי תלות באנדרואיד (נבדק בבדיקות יחידה).
 * ההקלטה היא קובץ אחד (extra.mp3). הזמן של כל קבוצה בהקלטה מגיע מסנכרון הטקסט (TextSync),
 * ובזמן ההשמעה מדלגים (seek) על הקבוצות שכובו.
 */
object VerseGroups {
    /** קפיצה לתחילת הקבוצה הבאה קצת לפני הזמן המחושב, כדי לא לקטוע את תחילת המילה. */
    const val LEAD_MS = 200L
    /** סימן ל"אין עוד מה להשמיע": עוצרים את ההשמעה. */
    const val END = Long.MAX_VALUE
    private const val LABEL_WORDS = 3

    private fun normalize(line: String) =
        line.replace("‏", "").replace("‎", "").trim().replace(Regex("\\s+"), " ")

    fun lines(text: String): List<String> = text.lines().map { normalize(it) }.filter { it.isNotEmpty() }

    /** שורות זהות ברצף = קבוצה אחת. */
    fun groups(lines: List<String>): List<VerseGroup> {
        val out = mutableListOf<VerseGroup>()
        var i = 0
        while (i < lines.size) {
            var j = i
            while (j + 1 < lines.size && lines[j + 1] == lines[i]) j++
            out += VerseGroup(label(lines[i]), i, j)
            i = j + 1
        }
        return out
    }

    fun label(line: String): String = line.split(' ').take(LABEL_WORDS).joinToString(" ").trimEnd('.', ',', ':')

    /**
     * הקטעים (כמו בהצגת הטקסט) והשורה שממנה בא כל קטע.
     * כל שורה מחולקת לבד, כך שקטע לא חוצה שורות.
     */
    fun phrasesWithLines(text: String): Pair<List<Phrase>, IntArray> {
        val phrases = mutableListOf<Phrase>()
        val lineOf = mutableListOf<Int>()
        lines(text).forEachIndexed { li, line ->
            TextSync.phrases(line).forEach { p ->
                phrases += p
                lineOf += li
            }
        }
        return phrases to lineOf.toIntArray()
    }

    /**
     * הזמן של כל קבוצה בהקלטה: [התחלה, סוף). starts: תחילת כל קטע (מ-TextSync.align), endMs: סוף הדיבור.
     * הקבוצה הראשונה מתחילה ב-0 (כולל השקט שלפניה), והאחרונה נגמרת ב-endMs.
     */
    fun ranges(starts: LongArray, lineOf: IntArray, groups: List<VerseGroup>, endMs: Long): List<LongArray> =
        groups.mapIndexed { gi, g ->
            val first = lineOf.indexOfFirst { it >= g.firstLine }
            val start = if (gi == 0 || first < 0) 0L else starts[first]
            val next = groups.getOrNull(gi + 1)?.let { n -> lineOf.indexOfFirst { it >= n.firstLine } } ?: -1
            val end = if (next < 0) endMs else starts[next]
            longArrayOf(start, maxOf(start, end))
        }

    /** אילו קבוצות כבויות, לפי התוויות שנשמרו בהגדרות. */
    fun skipped(groups: List<VerseGroup>, skipLabels: Set<String>): BooleanArray =
        BooleanArray(groups.size) { groups[it].label in skipLabels }

    /**
     * לאן לקפוץ כשהמיקום בתוך קבוצה כבויה: תחילת הקבוצה הפעילה הבאה (קצת לפני), או END אם אין עוד.
     * null: לא צריך לקפוץ.
     */
    fun jumpTarget(posMs: Long, ranges: List<LongArray>, skipped: BooleanArray): Long? {
        for (i in ranges.indices) {
            val r = ranges[i]
            // מעט לפני הסוף כבר לא קופצים: הקפיצה עצמה נוחתת שם (LEAD_MS לפני הקבוצה הבאה)
            if (!skipped[i] || posMs < r[0] || posMs >= r[1] - LEAD_MS - 100) continue
            var j = i + 1
            while (j < ranges.size && skipped[j]) j++
            return if (j >= ranges.size) END else maxOf(0L, ranges[j][0] - LEAD_MS)
        }
        return null
    }

    /** תוויות הקבוצות הכבויות, לשמירה בהגדרות (מופרדות ב-|). */
    fun encode(labels: Set<String>): String = labels.filter { it.isNotBlank() }.sorted().joinToString("|")

    fun decode(s: String): Set<String> = s.split('|').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}
