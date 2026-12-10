package com.derech.poc

import kotlin.math.abs
import kotlin.math.ceil

/**
 * קטע בטקסט התפילה שמוצג כיחידה (שורה). note: הערה בסוגריים, מוצגת קטנה ובצבע חלש.
 * cont: המשך של משפט ארוך שחולק לכמה שורות (לא תחילת משפט, ולכן לא צפויה לפניו הפסקה בהקלטה).
 */
data class Phrase(val text: String, val note: Boolean = false, val cont: Boolean = false)

/** הפסקה בהקלטה (ירידה בעוצמה ביחס לסביבה), במילישניות. */
data class Pause(val startMs: Long, val endMs: Long) {
    val lengthMs get() = endMs - startMs
}

/**
 * סנכרון הטקסט להקלטה, בלי תלות באנדרואיד (נבדק בבדיקות יחידה).
 *
 * אין בהקלטה סימון של מילים, ולכן:
 * 1. הזמן מתחלק בין הקטעים לפי מספר האותיות (קריאה בקצב קבוע בערך).
 * 2. תחילת כל קטע "נצמדת" להפסקה הקרובה בהקלטה (שם בדרך כלל מתחיל משפט), אם יש כזו קרוב.
 * בהקלטת אשכנז הנוכחית יש מוזיקת רקע, ולכן ההפסקות נמצאות לפי ירידה יחסית בעוצמה ולא לפי שקט מוחלט.
 */
object TextSync {
    /** קטע ארוך מזה (במילים) מתחלק לשורות קצרות יותר, כדי שההדגשה תעקוב טוב יותר. */
    const val MAX_WORDS = 7

    /**
     * מחלק את הטקסט לקטעים: בפסיקים ובנקודות, הערה בסוגריים כקטע נפרד, וקטע ארוך מתחלק.
     * קטע של עד שתי מילים אחרי פסיק מצטרף לקטע שלפניו ("בָּרוּךְ אַתָּה יְיָ, שׁוֹמֵעַ תְּפִלָּה" בשורה אחת).
     */
    fun phrases(text: String): List<Phrase> {
        val out = mutableListOf<Phrase>()
        val sb = StringBuilder()
        fun flush(note: Boolean) {
            // בלי סימני כיווון נסתרים (RLM/LRM) שמגיעים לפעמים בהעתקה
            val t = sb.toString().replace("\u200F", "").replace("\u200E", "").trim().replace(Regex("\\s+"), " ")
            sb.clear()
            if (t.isEmpty()) return
            // סימן פיסוק לבד (למשל נקודה אחרי סוגריים): מצטרף לקטע הקודם ולא שורה משלו
            if (t.none { it in 'א'..'ת' }) {
                if (out.isNotEmpty()) out[out.size - 1] = out.last().copy(text = out.last().text + t)
                return
            }
            if (note) out += Phrase(t, true) else out += splitLong(t)
        }
        var inNote = false
        for (ch in text) {
            when {
                ch == '(' && !inNote -> {
                    flush(false)
                    inNote = true
                    sb.append(ch)
                }
                ch == ')' && inNote -> {
                    sb.append(ch)
                    flush(true)
                    inNote = false
                }
                !inNote && (ch == ',' || ch == '.' || ch == ':' || ch == ';') -> {
                    sb.append(ch)
                    flush(false)
                }
                !inNote && ch == '\n' -> flush(false)
                else -> sb.append(ch)
            }
        }
        flush(inNote)
        return mergeShort(out)
    }

    private fun mergeShort(list: List<Phrase>): List<Phrase> {
        val out = mutableListOf<Phrase>()
        for (p in list) {
            val prev = out.lastOrNull()
            val words = p.text.split(' ').size
            if (prev != null && !p.note && !prev.note && words <= 2 && prev.text.endsWith(",") &&
                prev.text.split(' ').size + words <= MAX_WORDS
            ) {
                out[out.size - 1] = Phrase(prev.text + " " + p.text)
            } else {
                out += p
            }
        }
        return out
    }

    /**
     * קטע ארוך מתחלק לשורות, במקומות טבעיים: לפני מילה שפותחת משפט ("וְתִשְׁלַח", "וּמִכָּל", "וַיִּקְרָא"),
     * ואם אין כזו קרוב, לפני מילה שמתחילה ב-ו, ורק אחרת באמצע.
     */
    private fun splitLong(t: String): List<Phrase> {
        val words = t.split(' ')
        if (words.size <= MAX_WORDS) return listOf(Phrase(t))
        val parts = ceil(words.size / MAX_WORDS.toDouble()).toInt()
        fun letters(w: String) = w.filter { it in 'א'..'ת' }
        fun bonus(i: Int): Double {
            val l = letters(words[i])
            return when {
                l.startsWith("ות") || l.startsWith("ומ") || l.startsWith("וי") -> 3.0
                l.startsWith("ו") -> 0.5
                else -> 0.0
            }
        }
        val cuts = mutableListOf<Int>()
        var last = 0
        for (k in 1 until parts) {
            val ideal = words.size * k / parts.toDouble()
            val from = maxOf(last + 2, (ideal - 3).toInt())
            val to = minOf(words.size - 2, (ideal + 3).toInt())
            val cut = (from..to).minByOrNull { abs(it - ideal) - bonus(it) } ?: ideal.toInt().coerceIn(last + 1, words.size - 1)
            cuts += cut
            last = cut
        }
        val bounds = listOf(0) + cuts + words.size
        return bounds.zipWithNext().mapIndexed { k, (a, b) -> Phrase(words.subList(a, b).joinToString(" "), cont = k > 0) }
    }

    /**
     * משקל של קטע: מספר האותיות (בלי ניקוד), ועוד קצת לכל מילה (ההפסקה בין מילים).
     * בהערה בסוגריים נספרות רק המילים המנוקדות: "ואם דעתו לחזור... אומר:" לא נקרא,
     * ו"וְתַחְזִירֵנוּ לְשָׁלוֹם" נקרא בהקלטה. הערה בלי ניקוד: 0 (לא נקראת).
     */
    fun weight(p: Phrase): Double {
        val words = p.text.split(' ').filter { w -> w.any { it in 'א'..'ת' } }
            .filter { w -> !p.note || w.any { it in '\u05B0'..'\u05C7' } }
        val letters = words.sumOf { w -> w.count { it in 'א'..'ת' } }
        val base = letters + 1.5 * words.size
        if (base <= 0) return 0.0
        // בסוף משפט יש בהקלטה הפסקה (כחצי שנייה), ואחרי פסיק הפסקה קצרה: גם הן לוקחות זמן
        val end = p.text.trimEnd().lastOrNull()
        return base + when (end) {
            '.', ':', '׃' -> SENTENCE_PAUSE
            ',' -> COMMA_PAUSE
            else -> 0.0
        }
    }

    private const val SENTENCE_PAUSE = 8.0
    private const val COMMA_PAUSE = 4.0

    // ---------- ניתוח ההקלטה ----------

    /** עוצמה (dB) בחלונות של frameMs, אחרי החלקה קלה. */
    private fun smooth(db: FloatArray): FloatArray =
        FloatArray(db.size) { i ->
            val a = maxOf(0, i - 1)
            val b = minOf(db.size - 1, i + 1)
            var s = 0f
            for (k in a..b) s += db[k]
            s / (b - a + 1)
        }

    private fun percentile(values: FloatArray, from: Int, to: Int, p: Double): Float {
        val slice = values.copyOfRange(from, to)
        slice.sort()
        return slice[((slice.size - 1) * p).toInt()]
    }

    /**
     * הפסקות: חלונות שבהם העוצמה נמוכה ב-dropDb ומעלה מהרמה הרגילה סביבם (אחוזון 75 בטווח של ±2 שנ'),
     * לפחות minMs ברצף.
     */
    fun findPauses(db: FloatArray, frameMs: Int, dropDb: Float = 8f, minMs: Int = 120): List<Pause> {
        if (db.isEmpty()) return emptyList()
        val s = smooth(db)
        val w = (2000 / frameMs).coerceAtLeast(1)
        val low = BooleanArray(s.size) { i ->
            val ref = percentile(s, maxOf(0, i - w), minOf(s.size, i + w + 1), 0.75)
            s[i] < ref - dropDb
        }
        val out = mutableListOf<Pause>()
        var i = 0
        while (i < low.size) {
            if (!low[i]) {
                i++
                continue
            }
            var j = i
            while (j < low.size && low[j]) j++
            if ((j - i) * frameMs >= minMs) out += Pause(i.toLong() * frameMs, j.toLong() * frameMs)
            i = j
        }
        return out
    }

    /** תחילת הדיבור וסופו: החלון הראשון והאחרון שהעוצמה בו קרובה לרמה הרגילה של ההקלטה. */
    fun speechBounds(db: FloatArray, frameMs: Int): Pair<Long, Long> {
        if (db.isEmpty()) return 0L to 0L
        val s = smooth(db)
        val level = percentile(s, 0, s.size, 0.5) - 6f
        val first = s.indexOfFirst { it >= level }.coerceAtLeast(0)
        val last = s.indexOfLast { it >= level }.coerceAtLeast(first)
        return first.toLong() * frameMs to (last + 1).toLong() * frameMs
    }

    // ---------- זמנים ----------

    /** תוצאת ניתוח ההקלטה: תחילת כל קטע, תחילת הדיבור וסופו, ומספר ההפסקות שנמצאו. */
    class Analysis(val starts: LongArray, val speechStartMs: Long, val endMs: Long, val pauses: Int)

    /** הזמן של כל קטע לפי עוצמת ההקלטה (db, בחלונות של frameMs): גבולות הדיבור, ההפסקות וההצמדה אליהן. */
    fun analyze(phrases: List<Phrase>, db: FloatArray, frameMs: Int): Analysis {
        val weights = phrases.map { weight(it) }
        val cont = phrases.map { it.cont }
        val sentenceEnds = phrases.map { p -> p.text.trimEnd().lastOrNull()?.let { it in ".:׃" } == true }
        val (start, end) = speechBounds(db, frameMs)
        val pauses = findPauses(db, frameMs)
        return Analysis(align(weights, start, end, pauses, cont = cont, sentenceEnds = sentenceEnds), start, end, pauses.size)
    }

    /**
     * זמן ההתחלה של כל קטע, בין startMs ל-endMs: לפי המשקלים, ונצמד לסוף הפסקה עד snapMs מההערכה.
     * ההצמדה נבחרת לכל הקטעים יחד (תכנון דינמי), כך שאף קטע לא מתקצר לפחות מ-60% מהאורך הצפוי לו
     * (בלי זה, שתי הצמדות לכיוונים הפוכים יכלו "למעוך" קטע שלם לפחות משנייה).
     * הערות (משקל 0) מקבלות את הזמן של הקטע הבא שנקרא.
     */
    fun align(
        weights: List<Double>,
        startMs: Long,
        endMs: Long,
        pauses: List<Pause>,
        snapMs: Long = 6000,
        cont: List<Boolean> = emptyList(),
        sentenceEnds: List<Boolean> = emptyList(),
    ): LongArray {
        // שורות שהן המשך של משפט: ההצמדה להפסקות לפי משפטים שלמים, והשורות שבתוך המשפט מתחלקות בזמנו לפי משקל
        if (cont.none { it }) return alignUnits(weights, startMs, endMs, pauses, snapMs, sentenceEnds)
        val n = weights.size
        val unitOf = IntArray(n)
        val unitWeights = mutableListOf<Double>()
        val unitEndsSentence = mutableListOf<Boolean>()
        for (i in 0 until n) {
            if (unitWeights.isEmpty() || !(cont.getOrElse(i) { false } && weights[i] > 0)) {
                unitWeights += 0.0
                unitEndsSentence += false
            }
            unitOf[i] = unitWeights.size - 1
            unitWeights[unitWeights.size - 1] += weights[i]
            unitEndsSentence[unitEndsSentence.size - 1] = sentenceEnds.getOrElse(i) { false }
        }
        val unitStarts = alignUnits(unitWeights, startMs, endMs, pauses, snapMs, unitEndsSentence)
        // סוף כל יחידה = תחילת היחידה הבאה שנקראת (או הסוף)
        val unitEnds = LongArray(unitWeights.size) { endMs }
        var next = endMs
        for (u in unitWeights.indices.reversed()) {
            unitEnds[u] = next
            if (unitWeights[u] > 0) next = unitStarts[u]
        }
        val starts = LongArray(n)
        val done = DoubleArray(unitWeights.size)
        for (i in 0 until n) {
            val u = unitOf[i]
            val total = unitWeights[u]
            starts[i] = if (total <= 0) unitStarts[u]
            else unitStarts[u] + ((unitEnds[u] - unitStarts[u]) * done[u] / total).toLong()
            done[u] += weights[i]
        }
        return starts
    }

    private fun alignUnits(
        weights: List<Double>,
        startMs: Long,
        endMs: Long,
        pauses: List<Pause>,
        snapMs: Long,
        sentenceEnds: List<Boolean>,
    ): LongArray {
        val n = weights.size
        val starts = LongArray(n) { startMs }
        val total = weights.sum()
        if (n == 0 || total <= 0) return starts
        val span = (endMs - startMs).coerceAtLeast(1)
        val spoken = (0 until n).filter { weights[it] > 0.0 }
        // הערכה לפי משקל, ואורך צפוי לכל קטע
        val est = LongArray(spoken.size)
        val expected = LongArray(spoken.size)
        var cum = 0.0
        spoken.forEachIndexed { k, i ->
            est[k] = startMs + (span * cum / total).toLong()
            expected[k] = (span * weights[i] / total).toLong()
            cum += weights[i]
        }
        // מועמדים לכל גבול: ההערכה עצמה (בעלות קבועה), או סוף של הפסקה קרובה (עדיפות להפסקה ארוכה)
        class Cand(val t: Long, val cost: Double)
        val cands = Array(spoken.size) { k ->
            if (k == 0) {
                listOf(Cand(startMs, 0.0))
            } else {
                // אחרי סוף משפט צפויה הפסקה: לא להיצמד להפסקה שם "עולה" יותר
                val noSnap = if (sentenceEnds.getOrElse(spoken[k - 1]) { false }) NO_SNAP_SENTENCE else NO_SNAP_COST
                // גם נקודות בלי הפסקה (כל רבע שנייה בחלון), כי ההערכה הכללית יכולה לסטות בכמה שניות
                // כשחלק מההקלטה מהיר או איטי מהשאר
                val grid = ((est[k] - snapMs) / GRID_MS..(est[k] + snapMs) / GRID_MS)
                    .map { it * GRID_MS }
                    .filter { it in (startMs + 1) until endMs }
                    .map { Cand(it, noSnap + abs(it - est[k]) * POS_WEIGHT) }
                listOf(Cand(est[k], noSnap)) + grid + pauses
                    .filter { abs(it.endMs - est[k]) <= snapMs && it.endMs in (startMs + 1) until endMs }
                    .map { Cand(it.endMs, abs(it.endMs - est[k]) * POS_WEIGHT - PAUSE_BONUS * minOf(it.lengthMs, 700L)) }
            }
        }
        // הפסקות ארוכות (סוף משפט כמעט תמיד): קטע שמכיל אחת כזו באמצע "משלם" עליה, כדי שלא יוזזו כל הקטעים במשפט שלם
        val longEnds = pauses.filter { it.lengthMs >= LONG_PAUSE_MS }.map { it.endMs }.sorted()
        fun skipped(from: Long, to: Long) = longEnds.count { it > from + 300 && it < to - 300 }
        val best = Array(spoken.size) { DoubleArray(cands[it].size) { Double.MAX_VALUE } }
        val from = Array(spoken.size) { IntArray(cands[it].size) { -1 } }
        best[0][0] = 0.0
        for (k in 1 until spoken.size) {
            val minGap = maxOf(MIN_PHRASE_MS, (expected[k - 1] * 0.6).toLong())
            cands[k].forEachIndexed { j, c ->
                cands[k - 1].forEachIndexed { p, prev ->
                    if (best[k - 1][p] == Double.MAX_VALUE || c.t - prev.t < minGap) return@forEachIndexed
                    // גם האורך של הקטע הקודם צריך להתאים למשקל שלו (כך טעות לא מצטברת לאורך התפילה)
                    val v = best[k - 1][p] + c.cost + DUR_WEIGHT * abs((c.t - prev.t) - expected[k - 1]) +
                        LONG_SKIP_COST * skipped(prev.t, c.t)
                    if (v < best[k][j]) {
                        best[k][j] = v
                        from[k][j] = p
                    }
                }
            }
        }
        // אם אין פתרון שעומד בתנאי (קטעים קצרים מאוד), חוזרים לחלוקה לפי משקל בלבד
        val last = spoken.size - 1
        var j = best[last].indices.minByOrNull { best[last][it] } ?: -1
        if (j < 0 || best[last][j] == Double.MAX_VALUE) {
            spoken.forEachIndexed { k, i -> starts[i] = est[k] }
        } else {
            for (k in last downTo 0) {
                starts[spoken[k]] = cands[k][j].t
                j = from[k][j]
            }
        }
        // הערות: הזמן של הקטע הבא שנקרא (או הסוף)
        var next = endMs
        for (i in n - 1 downTo 0) {
            if (weights[i] <= 0.0) starts[i] = next else next = starts[i]
        }
        return starts
    }

    /** "עלות" של אי-הצמדה להפסקה (במילישניות). */
    private const val NO_SNAP_COST = 600.0

    /** משקל המרחק מההערכה לפי המשקל הכולל, משקל ההתאמה של אורך הקטע הקודם, ובונוס לכל מ"ש של הפסקה. */
    private const val POS_WEIGHT = 0.25

    private const val GRID_MS = 250L

    /** הפסקה "ארוכה" (סוף משפט), והעלות של קטע שמכיל אחת כזו באמצע. */
    private const val LONG_PAUSE_MS = 450L
    private const val LONG_SKIP_COST = 1500.0

    /** אי-הצמדה אחרי סוף משפט (שם כמעט תמיד יש הפסקה בהקלטה). */
    private const val NO_SNAP_SENTENCE = 1500.0
    private const val DUR_WEIGHT = 0.5
    private const val PAUSE_BONUS = 1.5

    private const val MIN_PHRASE_MS = 400L

    /** הקטע שנקרא עכשיו (להדגשה): האחרון שהתחיל. -1 לפני תחילת הדיבור. */
    fun current(starts: LongArray, spoken: BooleanArray, t: Long): Int {
        var cur = -1
        for (i in starts.indices) if (spoken[i] && starts[i] <= t) cur = i
        return cur
    }

    /**
     * מיקום הגלילה: מספר עשרוני בין 0 ל-n (n = סוף הטקסט). במהלך קטע i הוא נע בהדרגה מ-i עד הקטע הבא שנקרא,
     * כך שהטקסט זז ברצף ולא בקפיצות, וגם עובר בעדינות על הערה שבאמצע.
     */
    fun position(starts: LongArray, spoken: BooleanArray, endMs: Long, t: Long): Double {
        val n = starts.size
        if (n == 0) return 0.0
        val cur = current(starts, spoken, t)
        if (cur < 0) return 0.0
        var next = cur + 1
        while (next < n && !spoken[next]) next++
        val segEnd = if (next < n) starts[next] else endMs
        val len = (segEnd - starts[cur]).coerceAtLeast(1)
        val frac = ((t - starts[cur]).toDouble() / len).coerceIn(0.0, 1.0)
        return cur + frac * (next - cur)
    }
}
