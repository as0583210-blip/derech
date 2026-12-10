package com.derech.poc

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * שעון מעורר שחוזר כל שתי דקות ומוודא שהשירות פועל.
 * מערכות רכב רבות לא נכבות כשמכבים את הרכב אלא נרדמות, ובהנעה לא שולחות שום אירוע.
 * שעון מסוג RTC (לא מעיר את המערכת) שהזמן שלו עבר בזמן השינה מופעל מיד כשהמערכת מתעוררת,
 * וכך השירות עולה בהנעה גם בלי אירוע הנעה.
 */
object Watchdog {
    const val ACTION = "com.derech.poc.WATCHDOG"
    private const val INTERVAL_MS = 2 * 60_000L

    fun schedule(c: Context) {
        try {
            val am = c.getSystemService(AlarmManager::class.java) ?: return
            val intent = Intent(c, BootReceiver::class.java).setAction(ACTION)
            val pi = PendingIntent.getBroadcast(
                c, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            am.setRepeating(AlarmManager.RTC, System.currentTimeMillis() + INTERVAL_MS, INTERVAL_MS, pi)
        } catch (e: Exception) {
            AppLog.log("מערכת", "לא ניתן לקבוע שעון בדיקה: ${e.message}")
        }
    }
}
