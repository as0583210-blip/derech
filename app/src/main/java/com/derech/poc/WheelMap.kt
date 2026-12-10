package com.derech.poc

import com.derech.poc.logic.AlertMode
import com.derech.poc.logic.Phase

/** כפתור בהגה (או כל כפתור מדיה: אוזניות, שלט). */
enum class WheelKey(val label: String) {
    NEXT("הבא"),
    PREVIOUS("הקודם"),
    PLAY_PAUSE("הפעלה/השהיה"),
    STOP("עצירה"),
}

/**
 * מה כל כפתור בהגה עושה בכל מצב. בלי תלות באנדרואיד (נבדק בבדיקות יחידה).
 * מחזיר את שם הכפתור בבועה שיילחץ, או null אם הכפתור לא עושה כלום עכשיו.
 *
 * העיקרון: "הבא" = כן, "הקודם" = לא עכשיו. בזמן ההשמעה: "הקודם", השהיה או עצירה = עצור (גם כשהבועה מוסתרת),
 * ו"הבא" מסתיר את הבועה (ההשמעה ממשיכה) ומציג אותה שוב. כך לחיצה בטעות על "הבא" לא קוטעת את התפילה.
 */
object WheelMap {
    /** הכפתור (בלי מגע) שמסתיר את בועת ההשמעה, או מציג אותה שוב אם היא מוסתרת. */
    const val HIDE = "הסתר"

    /** הכפתור בתזכורת שעל המסך (בלי שמע), במקום "כן". */
    const val SAID = "אמרתי"

    /** mode: סוג התזכורת (AlertMode). בתזכורת על המסך בלבד, "הבא" = אמרתי. */
    fun label(phase: Phase, key: WheelKey, mode: Int = AlertMode.FULL): String? = when (phase) {
        Phase.ASKING -> when (key) {
            WheelKey.NEXT, WheelKey.PLAY_PAUSE -> if (AlertMode.of(mode) == AlertMode.VISUAL_ONLY) SAID else "כן"
            WheelKey.PREVIOUS -> "אחר כך"
            WheelKey.STOP -> "לא"
        }
        Phase.PLAYING -> when (key) {
            WheelKey.PREVIOUS, WheelKey.PLAY_PAUSE, WheelKey.STOP -> "עצור"
            WheelKey.NEXT -> HIDE
        }
        Phase.CONFIRM_STOP -> when (key) {
            WheelKey.NEXT, WheelKey.PLAY_PAUSE -> "כן"
            WheelKey.PREVIOUS, WheelKey.STOP -> "לא"
        }
        else -> null
    }

    /** שורת עזרה קטנה בבועה. */
    fun hint(phase: Phase, mode: Int = AlertMode.FULL): String? = when (phase) {
        Phase.ASKING -> if (AlertMode.of(mode) == AlertMode.VISUAL_ONLY) "בהגה: ⏭ הבא = אמרתי · ⏮ הקודם = אחר כך"
        else "בהגה: ⏭ הבא = כן · ⏮ הקודם = אחר כך"
        Phase.PLAYING -> "בהגה: ⏮ הקודם = עצור · ⏭ הבא = הסתר"
        Phase.CONFIRM_STOP -> "בהגה: ⏭ הבא = כן · ⏮ הקודם = לא"
        else -> null
    }

    /** האם במצב הזה מקשיבים לכפתורי ההגה. */
    fun listening(phase: Phase) = phase == Phase.ASKING || phase == Phase.PLAYING || phase == Phase.CONFIRM_STOP
}
