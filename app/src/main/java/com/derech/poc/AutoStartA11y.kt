package com.derech.poc

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * "חזרה אוטומטית (נגישות)".
 *
 * כמו "תמלול קולי עברי", שעולה לבד באותה מערכת רכב: את שירותי הנגישות שהמשתמש הפעיל, המערכת עצמה
 * מחברת בעליית המערכת, בהתעוררות, ואחרי שהתהליך נסגר. החיבור מעלה את האפליקציה, וכאן רק מפעילים את השירות.
 *
 * השירות לא קורא את המסך ולא שולט בשום דבר: הוא מקבל אירועים רק מהאפליקציה עצמה
 * (packageNames במסמך ההגדרות שלו), ומתעלם מהם.
 *
 * ידוע: באנדרואיד, "עצירה בכוח" של אפליקציה מכבה גם את שירות הנגישות שלה. לכן בעליית האפליקציה
 * נבדק אם השירות היה מופעל ועכשיו כבוי, וזה נרשם בלוג (כך נדע מה מערכת הרכב עושה בכיבוי).
 *
 * כפתורי ההגה: רק בזמן השאלה וההשמעה (WheelButtons), השירות מבקש לקבל מקשים לפני כל אפליקציה אחרת
 * (setKeyFilter). כפתורי מדיה עוברים ל-WheelButtons, ושאר המקשים ממשיכים כרגיל. בשאר הזמן הבקשה כבויה.
 */
class AutoStartA11y : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())

    /** כל דקה: אם השירות נעצר (והתהליך עוד חי), מפעילים אותו שוב. */
    private val keepAlive = object : Runnable {
        override fun run() {
            ensureRunning("השירות נעצר: חזרה אוטומטית (נגישות)")
            handler.postDelayed(this, KEEP_ALIVE_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected = true
        instance = this
        keyFilterOn = false
        // אם מקשיבים לכפתורי ההגה כבר עכשיו (השירות התחבר באמצע שאלה)
        if (WheelButtons.active) applyKeyFilter(true)
        StatusStore.a11yConnected.value = true
        rememberEnabled(this, true)
        AppLog.log("חזרה אוטומטית", "✓ המערכת חיברה את שירות הנגישות")
        ensureRunning("חזרה אוטומטית (נגישות)")
        handler.removeCallbacks(keepAlive)
        handler.postDelayed(keepAlive, KEEP_ALIVE_MS)
    }

    private fun ensureRunning(reason: String) {
        if (!StatusStore.serviceRunning.value && Permissions.hasLocation(this)) {
            TripService.start(this, reason = reason)
        }
    }

    // לא קוראים שום דבר מהמסך
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    /** מגיע רק כשהבקשה לקבל מקשים פעילה (בזמן שמקשיבים לכפתורי ההגה). */
    override fun onKeyEvent(event: KeyEvent): Boolean = try {
        WheelButtons.onA11yKey(event)
    } catch (_: Exception) {
        false
    }

    private var keyFilterOn = false
    private var missingCapabilityLogged = false

    private fun applyKeyFilter(on: Boolean) {
        if (keyFilterOn == on) return
        try {
            val info = serviceInfo ?: return
            if (on && (info.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS) == 0) {
                if (!missingCapabilityLogged) {
                    missingCapabilityLogged = true
                    AppLog.log("הגה", "שירות הנגישות לא קיבל אפשרות לקבל מקשים. לכבות ולהדליק אותו בהגדרות הנגישות")
                }
                return
            }
            info.flags = if (on) {
                info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            } else {
                info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
            }
            serviceInfo = info
            keyFilterOn = on
        } catch (e: Exception) {
            AppLog.log("הגה", "שינוי הבקשה לקבל מקשים נכשל: ${e.message}")
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnected()
        AppLog.log("חזרה אוטומטית", "שירות הנגישות נותק")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnected()
        super.onDestroy()
    }

    private fun disconnected() {
        handler.removeCallbacks(keepAlive)
        if (instance === this) instance = null
        connected = false
        StatusStore.a11yConnected.value = false
    }

    companion object {
        private const val KEEP_ALIVE_MS = 60_000L
        private const val K_SEEN = "a11yEnabledSeen"

        @Volatile
        var connected = false
            private set

        @Volatile
        private var instance: AutoStartA11y? = null

        /**
         * מפעיל או מכבה את הבקשה לקבל מקשים (כפתורי ההגה) לפני כל אפליקציה אחרת.
         * מחזיר האם הבקשה פעילה עכשיו (false אם השירות לא מחובר).
         */
        fun setKeyFilter(on: Boolean): Boolean {
            val s = instance ?: return false
            s.applyKeyFilter(on)
            return s.keyFilterOn
        }

        fun component(c: Context) = ComponentName(c, AutoStartA11y::class.java)

        /** האם המשתמש הפעיל את השירות (הגדרות ← נגישות). */
        fun isEnabled(c: Context): Boolean = try {
            val list = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            val me = component(c)
            list.split(':').any { ComponentName.unflattenFromString(it) == me }
        } catch (_: Exception) {
            false
        }

        private fun rememberEnabled(c: Context, enabled: Boolean) {
            c.getSharedPreferences("state", Context.MODE_PRIVATE).edit().putBoolean(K_SEEN, enabled).apply()
        }

        /**
         * בעליית האפליקציה: האם שירות הנגישות היה מופעל ועכשיו כבוי.
         * אנדרואיד מכבה אותו כשאפליקציה נעצרת בכוח, ולכן זה מראה איך מערכת הרכב סגרה את האפליקציה.
         */
        fun checkOnProcessStart(c: Context) {
            val seen = c.getSharedPreferences("state", Context.MODE_PRIVATE).getBoolean(K_SEEN, false)
            val now = isEnabled(c)
            if (seen && !now) {
                AppLog.log("חזרה אוטומטית", "✘ שירות הנגישות היה מופעל ועכשיו כבוי. כנראה מערכת הרכב עצרה את האפליקציה בכוח")
            }
            rememberEnabled(c, now)
        }

        /** פותח את מסך הנגישות: ישר לשירות שלנו אם המערכת מאפשרת, ואחרת לרשימה. */
        fun openSettings(c: Context) {
            try {
                c.startActivity(
                    Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                        .putExtra(Intent.EXTRA_COMPONENT_NAME, component(c).flattenToString())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                return
            } catch (_: Exception) {
            }
            Permissions.openSettings(c, Settings.ACTION_ACCESSIBILITY_SETTINGS, false)
        }
    }
}
