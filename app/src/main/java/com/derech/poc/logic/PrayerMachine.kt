package com.derech.poc.logic

/** מצבי תפילת הדרך, לפי מכונת המצבים שבאפיון. */
enum class Phase { READY, ASKING, PLAYING, CONFIRM_STOP, SNOOZED, DONE }

data class PrayerState(
    val phase: Phase = Phase.READY,
    val day: String = "",
    val snoozeCount: Int = 0,
    val snoozeUntilMs: Long = 0,
    val doneAtMs: Long = 0,
    val said: Boolean = false,
    /** בתזכורת קולית בלבד: הוזכרה היום (אין דרך לדעת אם נאמרה). */
    val reminded: Boolean = false,
)

sealed interface PrayerEvent {
    data object CityExit : PrayerEvent
    data object ForceAsk : PrayerEvent      // כפתור בדיקה
    data object Yes : PrayerEvent
    data object SaidMyself : PrayerEvent    // בתזכורת על המסך: "אמרתי"
    data object No : PrayerEvent
    data object Later : PrayerEvent
    data object NoAnswer : PrayerEvent
    data object PlaybackDone : PrayerEvent
    data object PlaybackStopped : PrayerEvent   // המשתמש לחץ "עצור"
    data object PlaybackFailed : PrayerEvent    // קובץ חסר או שגיאת שמע
    data object RemindAgain : PrayerEvent       // אחרי עצירה: כן, לתזכר שוב
    data object NoRemind : PrayerEvent          // אחרי עצירה: לא (או שלא נלחץ כלום)
    data object TripEnded : PrayerEvent
    data object Tick : PrayerEvent
}

sealed interface Effect {
    data object ShowQuestion : Effect
    /** תזכורת קולית בלבד: צליל והקלטה קצרה, בלי בועה ובלי השמעת התפילה. */
    data object PlayReminder : Effect
    /** תזכורת על המסך בלבד: בועה בלי שום שמע ("אמרתי" / "אחר כך" / "לא"). */
    data object ShowVisualReminder : Effect
    data object PlayPrayer : Effect
    data object ShowStopQuestion : Effect
    data object CloseBubble : Effect
    data class ScheduleAsk(val atMs: Long) : Effect
    data class Log(val text: String) : Effect
}

data class Result(val state: PrayerState, val effects: List<Effect>)

/**
 * הלוגיקה של תפילת הדרך כפונקציה טהורה: מצב + אירוע → מצב חדש + פעולות.
 * השירות מבצע את הפעולות (בועה, השמעה, תזמון). כך הכול נבדק על המחשב.
 */
object PrayerMachine {

    fun reduce(state: PrayerState, event: PrayerEvent, nowMs: Long, today: String, st: Settings): Result {
        var s = state
        val fx = mutableListOf<Effect>()

        // יום חדש (לפי יום אזרחי) מאפס את המצב, אם אין כרגע שאלה פתוחה
        if (s.day != today) {
            s = if (s.phase == Phase.DONE || s.phase == Phase.READY) {
                if (state.day.isNotEmpty()) fx += Effect.Log("יום חדש: המצב אופס")
                PrayerState(day = today)
            } else {
                s.copy(day = today)
            }
        }

        when (event) {
            PrayerEvent.CityExit -> if (s.phase == Phase.READY) {
                s = remind(s, "יציאה מהעיר", nowMs, st, fx)
            }

            PrayerEvent.ForceAsk -> if (s.phase != Phase.ASKING && s.phase != Phase.PLAYING) {
                if (AlertMode.of(st.alertMode) == AlertMode.AUDIO_ONLY) {
                    // בדיקה של התזכורת הקולית: רק משמיעים, בלי לשנות את המצב של היום
                    fx += Effect.Log("תזכורת קולית לבדיקה")
                    fx += Effect.PlayReminder
                } else {
                    s = remind(s, "בדיקה", nowMs, st, fx)
                }
            }

            PrayerEvent.Yes -> if (s.phase == Phase.ASKING) {
                s = s.copy(phase = Phase.PLAYING)
                fx += Effect.Log("תשובה: כן")
                fx += Effect.PlayPrayer
            }

            PrayerEvent.SaidMyself -> if (s.phase == Phase.ASKING) {
                s = s.copy(phase = Phase.DONE, said = true, doneAtMs = nowMs)
                fx += Effect.Log("תשובה: אמרתי. נאמרה היום")
                fx += Effect.CloseBubble
            }

            PrayerEvent.No -> if (s.phase == Phase.ASKING) {
                s = s.copy(phase = Phase.DONE, said = false, doneAtMs = nowMs)
                fx += Effect.Log("תשובה: לא. לא תהיה תזכורת נוספת היום")
                fx += Effect.CloseBubble
            }

            PrayerEvent.NoAnswer -> if (s.phase == Phase.ASKING) {
                if (AlertMode.of(st.alertMode) != AlertMode.FULL) {
                    // תזכורת בלי שמע שלא ענו לה: אולי לא ראו אותה. מזכירים שוב מאוחר יותר
                    fx += Effect.Log("אין תשובה לתזכורת שעל המסך: תזכורת חוזרת")
                    s = snooze(s, nowMs, st, fx)
                } else if (st.noAnswerMeansYes) {
                    s = s.copy(phase = Phase.PLAYING)
                    fx += Effect.Log("אין תשובה: ברירת המחדל היא כן")
                    fx += Effect.PlayPrayer
                } else {
                    fx += Effect.Log("אין תשובה")
                    s = snooze(s, nowMs, st, fx)
                }
            }

            PrayerEvent.Later -> if (s.phase == Phase.ASKING) {
                fx += Effect.Log("תשובה: אחר כך")
                s = snooze(s, nowMs, st, fx)
            }

            PrayerEvent.PlaybackStopped -> if (s.phase == Phase.PLAYING) {
                s = s.copy(phase = Phase.CONFIRM_STOP)
                fx += Effect.Log("ההשמעה נעצרה לפני הסוף: שואל אם לתזכר שוב")
                fx += Effect.ShowStopQuestion
            }

            PrayerEvent.PlaybackFailed -> if (s.phase == Phase.PLAYING) {
                fx += Effect.Log("ההשמעה נכשלה")
                s = snooze(s, nowMs, st, fx)
            }

            PrayerEvent.RemindAgain -> if (s.phase == Phase.CONFIRM_STOP) {
                fx += Effect.Log("אחרי עצירה: לתזכר שוב")
                s = snooze(s, nowMs, st, fx)
            }

            PrayerEvent.NoRemind -> if (s.phase == Phase.CONFIRM_STOP) {
                s = s.copy(phase = Phase.DONE, said = false, doneAtMs = nowMs)
                fx += Effect.Log("אחרי עצירה: בלי תזכורת נוספת היום")
                fx += Effect.CloseBubble
            }

            PrayerEvent.PlaybackDone -> if (s.phase == Phase.PLAYING) {
                s = s.copy(phase = Phase.DONE, said = true, doneAtMs = nowMs)
                fx += Effect.Log("הנוסח הושמע עד הסוף: נאמרה היום")
                fx += Effect.CloseBubble
            }

            PrayerEvent.TripEnded -> if (s.phase == Phase.SNOOZED) {
                s = s.copy(phase = Phase.READY, snoozeCount = 0, snoozeUntilMs = 0)
                fx += Effect.Log("הנסיעה הסתיימה לפני שנאמרה. היציאה הבאה מעיר היום תשאל שוב")
            }

            PrayerEvent.Tick -> if (s.phase == Phase.SNOOZED && nowMs >= s.snoozeUntilMs) {
                s = remind(s, "תזכורת חוזרת", nowMs, st, fx)
            }
        }
        return Result(s, fx)
    }

    /**
     * מזכירים לפי סוג התזכורת שבהגדרות:
     * שאלה (ממתינים לתשובה), תזכורת קולית (אין תשובה, ולכן היום נסגר: "הוזכרה"), או בועה בלי שמע (ממתינים לתשובה).
     */
    private fun remind(s: PrayerState, why: String, nowMs: Long, st: Settings, fx: MutableList<Effect>): PrayerState =
        when (AlertMode.of(st.alertMode)) {
            AlertMode.AUDIO_ONLY -> {
                fx += Effect.Log("$why: תזכורת קולית בלבד (בלי בועה ובלי השמעת התפילה)")
                fx += Effect.PlayReminder
                s.copy(phase = Phase.DONE, said = false, reminded = true, doneAtMs = nowMs)
            }
            AlertMode.VISUAL_ONLY -> {
                fx += Effect.Log("$why: תזכורת על המסך בלבד, בלי שמע")
                fx += Effect.ShowVisualReminder
                s.copy(phase = Phase.ASKING)
            }
            else -> {
                fx += Effect.Log(
                    when (why) {
                        "יציאה מהעיר" -> "יציאה מהעיר: שואל"
                        "בדיקה" -> "שאלה לבדיקה"
                        else -> why
                    }
                )
                fx += Effect.ShowQuestion
                s.copy(phase = Phase.ASKING)
            }
        }

    private fun snooze(s: PrayerState, nowMs: Long, st: Settings, fx: MutableList<Effect>): PrayerState {
        fx += Effect.CloseBubble
        if (s.snoozeCount >= st.maxSnoozes) {
            fx += Effect.Log("הגיע מספר החזרות המרבי. לא תהיה תזכורת נוספת היום")
            return s.copy(phase = Phase.DONE, said = false, doneAtMs = nowMs)
        }
        val until = nowMs + st.snoozeMinutes * 60_000L
        fx += Effect.ScheduleAsk(until)
        return s.copy(phase = Phase.SNOOZED, snoozeCount = s.snoozeCount + 1, snoozeUntilMs = until)
    }
}
