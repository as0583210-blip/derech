package com.derech.poc

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat

/**
 * "חזרה אוטומטית אחרי הנעה".
 *
 * מערכות רכב רבות סוגרות את כל האפליקציות כשמכבים את הרכב (כמו "עצירה בכוח"), ואז גם השעון המעורר
 * של Watchdog נמחק, ובהנעה לא מגיע שום אירוע. אבל למאזין התראות שהמשתמש אישר (הגדרות ← גישה להתראות),
 * המערכת עצמה מתחברת מחדש: בעליית המערכת, בהתעוררות, וכמה שניות אחרי שהאפליקציה נסגרה.
 * החיבור מעלה את האפליקציה, וכאן רק מפעילים את השירות.
 *
 * ההתראות עצמן לא נקראות ולא נשמרות.
 */
class AutoStartListener : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())

    /** כל דקה: אם השירות נעצר (והתהליך עוד חי), מפעילים אותו שוב. */
    private val keepAlive = object : Runnable {
        override fun run() {
            ensureRunning("השירות נעצר: חזרה אוטומטית")
            handler.postDelayed(this, KEEP_ALIVE_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.log("חזרה אוטומטית", "המערכת יצרה את השירות")
    }

    override fun onBind(intent: Intent?): IBinder? {
        AppLog.log("חזרה אוטומטית", "המערכת מתחברת לשירות")
        return super.onBind(intent)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        StatusStore.autoStartConnected.value = true
        AppLog.log("חזרה אוטומטית", "✓ המערכת חיברה את \"חזרה אוטומטית אחרי הנעה\"")
        ensureRunning("חזרה אוטומטית אחרי הנעה")
        handler.removeCallbacks(keepAlive)
        handler.postDelayed(keepAlive, KEEP_ALIVE_MS)
    }

    private fun ensureRunning(reason: String) {
        if (!StatusStore.serviceRunning.value && Permissions.hasLocation(this)) {
            TripService.start(this, reason = reason)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(keepAlive)
        connected = false
        StatusStore.autoStartConnected.value = false
        super.onDestroy()
    }

    override fun onListenerDisconnected() {
        handler.removeCallbacks(keepAlive)
        connected = false
        StatusStore.autoStartConnected.value = false
        super.onListenerDisconnected()
        AppLog.log("מערכת", "\"חזרה אוטומטית\" נותקה. מבקש חיבור מחדש")
        try {
            requestRebind(ComponentName(this, AutoStartListener::class.java))
        } catch (e: Exception) {
            AppLog.log("מערכת", "בקשת החיבור מחדש נכשלה: ${e.message}")
        }
    }

    // לא קוראים את ההתראות
    override fun onNotificationPosted(sbn: StatusBarNotification?) {}
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {}

    companion object {
        private const val KEEP_ALIVE_MS = 60_000L

        /** האם המערכת מחוברת עכשיו לשירות (בתהליך הנוכחי). */
        @Volatile
        var connected = false
            private set

        /** האם המשתמש אישר את הגישה (הגדרות ← גישה להתראות). */
        fun isEnabled(c: Context): Boolean =
            try {
                NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName)
            } catch (_: Exception) {
                false
            }
    }
}
