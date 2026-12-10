package com.derech.poc.logic

import java.time.DayOfWeek
import java.time.LocalDate

/** תאריך עברי. החודשים כמו ב-Calendrical Calculations: ניסן = 1 ... אדר = 12, אדר ב' = 13, תשרי = 7. */
data class HebrewDate(val year: Int, val month: Int, val day: Int)

/**
 * הלוח העברי (חשבון המולד והדחיות), לזיהוי ערב שבת וערב יום טוב בארץ ישראל.
 * לפי Reingold & Dershowitz, Calendrical Calculations. בלי תלות באנדרואיד (נבדק מול תאריכים ידועים).
 */
object HebrewCalendar {
    const val NISAN = 1
    const val SIVAN = 3
    const val TISHREI = 7

    /** היום (R.D.) של א' תשרי שנה 1. */
    private const val EPOCH_RD = -1373427L
    /** R.D. של 1.1.1970. */
    private const val UNIX_EPOCH_RD = 719163L

    fun isLeap(y: Int) = (7L * y + 1).mod(19) < 7

    private fun lastMonth(y: Int) = if (isLeap(y)) 13 else 12

    private fun elapsedDays(y: Int): Long {
        val months = Math.floorDiv(235L * y - 234, 19L)
        val parts = 12084L + 13753L * months
        val days = 29L * months + Math.floorDiv(parts, 25920L)
        return if ((3 * (days + 1)).mod(7L) < 3) days + 1 else days
    }

    private fun yearLengthCorrection(y: Int): Int {
        val ny0 = elapsedDays(y - 1)
        val ny1 = elapsedDays(y)
        val ny2 = elapsedDays(y + 1)
        return when {
            ny2 - ny1 == 356L -> 2
            ny1 - ny0 == 382L -> 1
            else -> 0
        }
    }

    /** R.D. של ראש השנה של שנה y. */
    private fun newYear(y: Int): Long = EPOCH_RD + elapsedDays(y) + yearLengthCorrection(y)

    private fun daysInYear(y: Int) = newYear(y + 1) - newYear(y)

    private fun lastDay(m: Int, y: Int): Int {
        val len = daysInYear(y)
        return when {
            m == 2 || m == 4 || m == 6 || m == 10 || m == 13 -> 29
            m == 12 && !isLeap(y) -> 29
            m == 8 && len % 10 != 5L -> 29 // חשוון חסר, אלא בשנה שלמה
            m == 9 && len % 10 == 3L -> 29 // כסלו חסר בשנה חסרה
            else -> 30
        }
    }

    private fun fixedFrom(h: HebrewDate): Long {
        var days = newYear(h.year) + h.day - 1
        if (h.month < TISHREI) {
            for (m in TISHREI..lastMonth(h.year)) days += lastDay(m, h.year)
            for (m in 1 until h.month) days += lastDay(m, h.year)
        } else {
            for (m in TISHREI until h.month) days += lastDay(m, h.year)
        }
        return days
    }

    fun toGregorian(h: HebrewDate): LocalDate = LocalDate.ofEpochDay(fixedFrom(h) - UNIX_EPOCH_RD)

    fun fromGregorian(date: LocalDate): HebrewDate {
        val rd = date.toEpochDay() + UNIX_EPOCH_RD
        val approx = Math.floorDiv((rd - EPOCH_RD) * 98496L, 35975351L).toInt() + 1
        var year = approx - 1
        while (newYear(year + 1) <= rd) year++
        val start = if (rd < fixedFrom(HebrewDate(year, NISAN, 1))) TISHREI else NISAN
        var month = start
        while (rd > fixedFrom(HebrewDate(year, month, lastDay(month, year)))) month = if (month == lastMonth(year)) 1 else month + 1
        val day = (rd - fixedFrom(HebrewDate(year, month, 1)) + 1).toInt()
        return HebrewDate(year, month, day)
    }

    /** יום טוב בארץ ישראל (יום אחד, חוץ מראש השנה), כולל יום כיפור. */
    fun isYomTov(date: LocalDate): Boolean {
        val h = fromGregorian(date)
        return when (h.month) {
            TISHREI -> h.day == 1 || h.day == 2 || h.day == 10 || h.day == 15 || h.day == 22
            NISAN -> h.day == 15 || h.day == 21
            SIVAN -> h.day == 6
            else -> false
        }
    }

    fun isShabbat(date: LocalDate) = date.dayOfWeek == DayOfWeek.SATURDAY

    /** ערב שבת או ערב יום טוב, שאינו בעצמו שבת או יום טוב (אז מדליקים נרות לפני השקיעה). */
    fun isErev(date: LocalDate): Boolean {
        if (isShabbat(date) || isYomTov(date)) return false
        val next = date.plusDays(1)
        return isShabbat(next) || isYomTov(next)
    }

    /** "ערב שבת", "ערב יום טוב" או "ערב שבת ויום טוב", או null. */
    fun erevName(date: LocalDate): String? {
        if (!isErev(date)) return null
        val next = date.plusDays(1)
        return when {
            isShabbat(next) && isYomTov(next) -> "ערב שבת ויום טוב"
            isShabbat(next) -> "ערב שבת"
            else -> "ערב יום טוב"
        }
    }
}
