package com.derech.poc

import kotlin.math.abs

/** מה קרה לתהליך הקודם של האפליקציה, לפי מה שהוא שמר לפני שנעלם. */
enum class PrevEnd {
    /** אין מידע (הפעלה ראשונה, או שאין מספיק נתונים). */
    NONE,
    /** המערכת עלתה מחדש. זה סוגר הכול בכל מקרה, ולכן לא מלמד כלום על "תוכנת שינה". */
    REBOOT,
    /** הותקנה גרסה חדשה של האפליקציה. */
    UPDATED,
    /** השירות נעצר כרגיל (לא נסגר בכוח). */
    STOPPED,
    /** המערכת סגרה את האפליקציה זמן קצר אחרי כיבוי הרכב. */
    KILLED_AFTER_CAR_OFF,
    /** האפליקציה נסגרה בלי קשר לכיבוי הרכב. */
    KILLED_OTHER,
}

/** האם מערכת הרכב משאירה את האפליקציה פועלת כשהרכב כבוי ("תוכנת שינה" של FYT). */
enum class SleepVerdict {
    /** עוד לא ידוע. */
    UNKNOWN,
    /** המשתמש אמר שסימן, ועוד לא היה כיבוי שבדק את זה. */
    USER_SAID,
    /** נבדק: בכיבוי האחרון האפליקציה נשארה פועלת. */
    VERIFIED,
    /** בכיבוי האחרון המערכת סגרה את האפליקציה. */
    FAILED,
}

/**
 * החלטות של "לא לסגור בכיבוי הרכב", בלי תלות באנדרואיד (נבדק בבדיקות יחידה).
 *
 * הסימן לכיבוי הרכב: ה-GPS כובה. במערכת של המשתמש (FYT) זה קורה בכל כיבוי, רגע לפני השינה.
 */
object SleepCheck {
    /** סגירה עד 5 דקות אחרי כיבוי הרכב נחשבת סגירה בגלל הכיבוי. */
    const val CAR_OFF_SLACK_MS = 5 * 60_000L

    /** שינה קצרה מזה לא מוכיחה כלום (המערכת סוגרת אפליקציות תוך פחות מדקה מהכיבוי). */
    const val MIN_SLEEP_MS = 3 * 60_000L

    /** סטייה מותרת בזמן העלייה המשוער של המערכת (השעון מתעדכן מה-GPS אחרי התעוררות). */
    private const val BOOT_WALL_SLACK_MS = 10 * 60_000L

    /**
     * האם זו אותה עלייה של המערכת: לפי מונה העליות של אנדרואיד, ואם אין: לפי זמן העלייה המשוער.
     * null: אי אפשר לדעת.
     */
    fun sameBoot(savedBootCount: Long, nowBootCount: Long, savedBootWallMs: Long, nowBootWallMs: Long): Boolean? = when {
        savedBootCount >= 0 && nowBootCount >= 0 -> savedBootCount == nowBootCount
        savedBootWallMs > 0 && nowBootWallMs > 0 -> abs(savedBootWallMs - nowBootWallMs) < BOOT_WALL_SLACK_MS
        else -> null
    }

    /**
     * בעליית תהליך חדש: למה נעלם התהליך הקודם.
     * lastAliveMs: הפעימה האחרונה שלו (כל 30 שנ'). carOffMs: הפעם האחרונה שה-GPS כובה.
     */
    fun classify(
        lastAliveMs: Long,
        sameBoot: Boolean?,
        updatedAtMs: Long,
        stoppedCleanly: Boolean,
        carOffMs: Long,
    ): PrevEnd = when {
        lastAliveMs <= 0 -> PrevEnd.NONE
        updatedAtMs > lastAliveMs -> PrevEnd.UPDATED
        sameBoot == false -> PrevEnd.REBOOT
        stoppedCleanly -> PrevEnd.STOPPED
        sameBoot == null -> PrevEnd.NONE
        carOffMs > 0 && carOffMs >= lastAliveMs - CAR_OFF_SLACK_MS -> PrevEnd.KILLED_AFTER_CAR_OFF
        else -> PrevEnd.KILLED_OTHER
    }

    /**
     * בהתעוררות (התהליך נשאר חי): האם זו הוכחה שהמערכת לא סוגרת את האפליקציה בכיבוי הרכב.
     * צריך שינה ארוכה מספיק, ושה-GPS כובה סמוך לתחילתה.
     */
    fun survivedCarOff(lastTickMs: Long, nowMs: Long, carOffMs: Long): Boolean =
        lastTickMs > 0 &&
            nowMs - lastTickMs >= MIN_SLEEP_MS &&
            carOffMs > 0 &&
            carOffMs >= lastTickMs - CAR_OFF_SLACK_MS &&
            carOffMs <= nowMs

    /**
     * המצב לפי שלושה זמנים (0 = לא קרה): המשתמש אמר שסימן, האפליקציה שרדה כיבוי, המערכת סגרה אותה בכיבוי.
     * האירוע האחרון קובע: סגירה אחרי כל השאר = נכשל; שרדה אחרי הסגירה האחרונה = אומת.
     */
    fun verdict(userSaidMs: Long, survivedMs: Long, killedMs: Long): SleepVerdict = when {
        killedMs > 0 && killedMs >= survivedMs && killedMs >= userSaidMs -> SleepVerdict.FAILED
        survivedMs > killedMs -> SleepVerdict.VERIFIED
        userSaidMs > 0 -> SleepVerdict.USER_SAID
        else -> SleepVerdict.UNKNOWN
    }
}
