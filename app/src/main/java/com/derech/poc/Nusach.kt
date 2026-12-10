package com.derech.poc

import android.content.Context

/**
 * הנוסחים. לכל נוסח הקלטה משלו וטקסט משלו (ב-assets, ואפשר להחליף מהדיסק און קי בחלק "קבצים").
 * ההקלטה של אשכנז נשארת בשם nusach.mp3, כמו בגרסאות הקודמות.
 */
enum class Nusach(val label: String, val audioFile: String, val textFile: String) {
    ASHKENAZ("אשכנז", "nusach.mp3", "text-ashkenaz.txt"),
    SEFARD("ספרד", "nusach-sefard.mp3", "text-sefard.txt"),
    EDOT("עדות המזרח", "nusach-edot.mp3", "text-edot.txt");

    companion object {
        fun of(index: Int): Nusach = entries.getOrElse(index) { ASHKENAZ }

        /** הנוסח שנבחר בהגדרות. */
        fun current(c: Context): Nusach = of(Prefs.settings(c).nusach)

        /** הטקסט של הפסוקים הנוספים (extra.mp3), אותו לכל הנוסחים. */
        const val EXTRA_TEXT_FILE = "text-extra.txt"

        /** הטקסט של הנוסח: הקובץ שהמשתמש בחר, ואם אין: זה שבא עם האפליקציה. null אם אין בכלל. */
        fun text(c: Context, n: Nusach): String? = readText(c, n.textFile)

        /** קובץ טקסט: מה שהמשתמש בחר, ואם אין: זה שבא עם האפליקציה. */
        fun readText(c: Context, file: String): String? = try {
            val custom = UserFiles.file(c, file)
            if (UserFiles.hasCustom(c, file)) custom.readText()
            else c.assets.open(file).bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            null
        }?.trim()?.takeIf { it.isNotEmpty() }
    }
}
