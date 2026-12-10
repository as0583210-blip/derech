package com.derech.poc.logic

/** כל הערכים שהמשתמש יכול לשנות. ברירות המחדל לפי האפיון. */
data class Settings(
    val enabled: Boolean = true,
    val tripStartSpeedKmh: Double = 15.0,
    /** תחילת נסיעה: כמה שניות מצטברות מעל tripStartSpeedKmh, בתוך tripStartWindowSeconds (לא חייב ברצף: רמזורים). */
    val tripStartSeconds: Int = 60,
    val tripStartWindowSeconds: Int = 180,
    val stopSpeedKmh: Double = 5.0,
    val tripEndMinutes: Int = 30,
    val exitDistanceKm: Double = 3.0,
    val exitConfirmSeconds: Int = 60,
    /** זיהוי יציאה לפי גבולות היישוב (כשיש קובץ גבולות). */
    val useCityBoundaries: Boolean = true,
    /** שואלים אחרי כמה ק"מ נסיעה בדרך מקצה היישוב (לפי הוראת רב). */
    val sayAfterKm: Double = 2.0,
    /** שואלים רק אם הדרך עד היישוב הבא ארוכה מזה, בק"מ (לפי הוראת רב). */
    val minTripKm: Double = 4.0,
    /** נקודת התחלה עד המרחק הזה (מטרים) מקצה יישוב נחשבת יציאה ממנו (חניה או פארק בשולי היישוב). */
    val nearCityM: Double = 500.0,
    val maxAccuracyM: Double = 100.0,
    val snoozeMinutes: Int = 5,
    val maxSnoozes: Int = 3,
    val bubbleTimeoutSec: Int = 15,
    /** להשמיע אחרי הנוסח גם את הפסוקים הנוספים (extra.mp3), למי שנוהג לומר אותם. */
    val playExtraVerses: Boolean = false,
    /** קבוצות בפסוקים הנוספים שלא מושמעות: המילים הראשונות של כל אחת, מופרדות ב-| (ראה VerseGroups). */
    val extraSkip: String = "",
    /** מהירות ההקראה באחוזים (100 = מהירות רגילה). חל על כל ההקלטות. */
    val speechSpeedPct: Int = 100,
    /** כשלא עונים לשאלה: true = להשמיע (כן), false = לדחות (אחר כך). */
    val noAnswerMeansYes: Boolean = true,
    /** כמה שניות מוצגת השאלה "לתזכר שוב?" אחרי עצירה. ברירת המחדל שם: לא. */
    val stopQuestionSec: Int = 5,
    /** עוצמת המערכת בזמן ההקראה, באחוזים. 0 = בלי לשנות. */
    val playbackVolumePct: Int = 0,
    /** צבעי הבועה: 0 = אוטומטי לפי זריחה ושקיעה, 1 = כהה, 2 = בהיר. */
    val bubbleTheme: Int = 0,
    /** מיקום הבועה: 0 = למעלה מימין, 1 = למעלה משמאל, 2 = למטה מימין, 3 = למטה משמאל. */
    val bubblePosition: Int = 0,
    /** צליל קצר כשהאפליקציה עולה (בהנעה או בהתעוררות של המערכת), כדי לדעת שהיא פועלת. */
    val startupSound: Boolean = true,
    /** הצליל רק אם המערכת הייתה כבויה לפחות כך (דקות). 0 = תמיד (גם אחרי עצירה קצרה באמצע נסיעה). */
    val startupSoundMinOffMin: Int = 30,
    /** להעתיק לבד את הנסיעות והלוג לדיסק און קי שנבחר (בסוף נסיעה, בעלייה, ובחיבור הדיסק און קי). */
    val autoExport: Boolean = true,
    /** הנוסח: 0 = אשכנז, 1 = ספרד, 2 = עדות המזרח. קובע איזו הקלטה מושמעת ואיזה טקסט מוצג. */
    val nusach: Int = 0,
    /** להציג את נוסח התפילה בבועת ההשמעה, נגלל לפי קצב ההקלטה. כבוי כברירת מחדל: טקסט זז מושך את העין של הנהג. */
    val showPrayerText: Boolean = false,
    /** לענות לשאלה ולעצור את ההשמעה בכפתורי ההגה (הבא = כן, הקודם = אחר כך / עצור). */
    val wheelButtons: Boolean = true,
    /** סוג התזכורת ביציאה מהעיר. ראה AlertMode. */
    val alertMode: Int = AlertMode.FULL,
    /** בתזכורת על המסך בלבד: כמה שניות היא נשארת על המסך. בלי צליל לוקח זמן לשים לב אליה, ולכן יותר מהשאלה הרגילה. */
    val visualBubbleSec: Int = 60,
    /** התראות זמנים בנסיעה (כבויות כברירת מחדל). */
    val zman: ZmanSettings = ZmanSettings(),
)

/** סוגי התזכורת ביציאה מהעיר. */
object AlertMode {
    /** שאלה עם צליל והקלטה, ובתשובה "כן" השמעת התפילה (כמו עד עכשיו). */
    const val FULL = 0
    /** תזכורת קולית בלבד: צליל והקלטה קצרה, בלי בועה על המסך ובלי השמעת התפילה. אומרים לבד. */
    const val AUDIO_ONLY = 1
    /** תזכורת על המסך בלבד: בועה בלי שום שמע (בלי צליל, בלי הקלטה, בלי השמעת התפילה). אומרים לבד. */
    const val VISUAL_ONLY = 2

    fun of(v: Int): Int = if (v in FULL..VISUAL_ONLY) v else FULL
}
