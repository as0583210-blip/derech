package com.derech.poc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * מפעיל את השירות כשהמערכת עולה.
 * חלק ממערכות הרכב לא נכבות כשמכבים את הרכב אלא נכנסות לשינה, ושולחות אירוע משלהן כשההנעה חוזרת.
 * האירועים שלהן לא אחידים, ולכן נרשמים כאן כמה מוכרים. הלוג מראה איזה אירוע הגיע בפועל.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Watchdog.ACTION) {
            // השעון המעורר: מפעילים רק אם השירות לא פועל (למשל אחרי שינה של מערכת הרכב)
            if (!StatusStore.serviceRunning.value) {
                AppLog.log("מערכת", "שעון הבדיקה מצא שהשירות לא פועל: מפעיל")
                TripService.start(context, reason = "התעוררות של מערכת הרכב")
            }
            return
        }
        val reason = when (action) {
            Intent.ACTION_BOOT_COMPLETED -> "עליית המערכת"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "עדכון האפליקציה"
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> "עליית המערכת"
            Intent.ACTION_TIME_CHANGED -> "עדכון השעה (בדרך כלל אחרי התעוררות)"
            "android.intent.action.QUICKBOOT_POWERON", "com.htc.intent.action.QUICKBOOT_POWERON" -> "הפעלה מהירה של המערכת"
            else -> "הנעת הרכב ($action)"
        }
        AppLog.log("מערכת", "התקבל אירוע: $action")
        Watchdog.schedule(context)
        if (action == Intent.ACTION_TIME_CHANGED && StatusStore.serviceRunning.value) return
        TripService.start(context, reason = reason)
    }
}
