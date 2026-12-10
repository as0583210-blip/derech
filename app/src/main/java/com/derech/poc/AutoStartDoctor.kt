package com.derech.poc

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import java.io.File
import java.util.zip.ZipFile

/**
 * אבחון ותיקון של "חזרה אוטומטית אחרי הנעה".
 *
 * בלוג מ-21.10 ראינו שבמערכת הרכב (UNISOC uis7862, אנדרואיד 12) המתג "גישה להתראות" דולק,
 * אבל המערכת אף פעם לא התחברה לשירות שלנו. אפליקציה אחרת באותה מערכת ("תמלול קולי עברי") כן עולה לבד.
 * לכן כאן:
 * 1. בדיקה אם החיבור קיים, ואם לא: בקשה מהמערכת להתחבר, ואם גם זה לא עוזר, כיבוי והדלקה של השירות.
 * 2. דוח על אפליקציות אחרות עם גישה להתראות: איך הן בנויות ולאילו אירועים הן מאזינות.
 *    קובץ ה-AndroidManifest שלהן (רק הקובץ הזה, בלי הקוד) נשמר ומועתק לדיסק און קי, כדי ללמוד מהן.
 * 3. רשימת אירועי הנעה וכיבוי של מערכות רכב, כדי לרשום בלוג מה המערכת שולחת בפועל.
 */
object AutoStartDoctor {

    /** אירועים שמערכות רכב שולחות (לא אחיד בין יצרנים), ועוד כמה אירועי מערכת שאפליקציות משתמשות בהם כדי לעלות. */
    val CAR_ACTIONS = listOf(
        "com.fyt.boot.ACCON", "com.fyt.boot.ACCOFF",
        "com.syu.ms.ACC_ON", "com.syu.ms.ACC_OFF", "com.syu.acc_on", "com.syu.acc_off",
        "android.intent.action.ACC_ON", "android.intent.action.ACC_OFF",
        "android.intent.action.ACC_EVENT", "com.android.action.ACC_ON", "com.android.action.ACC_OFF",
        "autochips.intent.action.QB_POWERON", "autochips.intent.action.QB_POWEROFF",
        "autochips.intent.action.PREBOOT_IPO", "autochips.intent.action.PREBOOT_IPO_SLEEP",
        "com.ts.main.ACC_ON", "com.ts.main.ACC_OFF", "com.cayboy.action.ACC_ON", "com.cayboy.action.ACC_OFF",
        "com.glsx.boot.ACCON", "com.glsx.boot.ACCOFF", "com.unisoc.car.ACC_ON", "com.unisoc.car.ACC_OFF",
    )

    private val SYSTEM_ACTIONS = listOf(
        Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED, "android.intent.action.QUICKBOOT_POWERON",
        Intent.ACTION_USER_PRESENT, Intent.ACTION_USER_UNLOCKED, Intent.ACTION_SCREEN_ON, Intent.ACTION_TIME_CHANGED,
        Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_POWER_CONNECTED, "android.net.conn.CONNECTIVITY_CHANGE",
        "android.net.wifi.STATE_CHANGE", "android.bluetooth.adapter.action.STATE_CHANGED",
        "android.location.PROVIDERS_CHANGED", Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_DREAMING_STOPPED,
    )

    fun component(c: Context) = ComponentName(c, AutoStartListener::class.java)

    /** האם המשתמש אישר את "גישה להתראות" לשירות שלנו (לפי המערכת). */
    fun granted(c: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= 27) {
            c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(c))
        } else AutoStartListener.isEnabled(c)
    } catch (_: Exception) {
        AutoStartListener.isEnabled(c)
    }

    private var checking = false

    /**
     * נקרא כשהשירות עולה. אחרי 20 שנ': אם מאושר ולא מחובר, מבקש מהמערכת להתחבר,
     * ואם אחרי 15 שנ' עדיין לא, מכבה ומדליק את השירות (שינוי כזה גורם למערכת להתחבר מחדש).
     */
    fun check(c: Context, handler: Handler) {
        if (checking) return
        checking = true
        val app = c.applicationContext
        handler.postDelayed({
            if (!granted(app)) {
                AppLog.log("חזרה אוטומטית", "לא מאושרת (המתג \"גישה להתראות\" כבוי)")
                checking = false
                return@postDelayed
            }
            if (AutoStartListener.connected) {
                AppLog.log("חזרה אוטומטית", "✓ מחוברת")
                checking = false
                return@postDelayed
            }
            AppLog.log("חזרה אוטומטית", "מאושרת אבל המערכת לא התחברה. מבקש ממנה להתחבר")
            try {
                NotificationListenerService.requestRebind(component(app))
            } catch (e: Exception) {
                AppLog.log("חזרה אוטומטית", "הבקשה נכשלה: ${e.message}")
            }
            handler.postDelayed({
                if (AutoStartListener.connected) {
                    AppLog.log("חזרה אוטומטית", "✓ התחברה אחרי הבקשה")
                    checking = false
                    return@postDelayed
                }
                AppLog.log("חזרה אוטומטית", "עדיין לא מחוברת. מכבה ומדליק את השירות כדי שהמערכת תתחבר מחדש")
                toggle(app)
                handler.postDelayed({
                    AppLog.log(
                        "חזרה אוטומטית",
                        if (AutoStartListener.connected) "✓ התחברה אחרי כיבוי והדלקה"
                        else "✘ לא התחברה גם אחרי כיבוי והדלקה. מאושרת עכשיו: ${if (granted(app)) "כן" else "לא"}",
                    )
                    checking = false
                }, 15_000)
            }, 15_000)
        }, 20_000)
    }

    private fun toggle(c: Context) {
        try {
            val pm = c.packageManager
            pm.setComponentEnabledSetting(component(c), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            pm.setComponentEnabledSetting(component(c), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        } catch (e: Exception) {
            AppLog.log("חזרה אוטומטית", "כיבוי והדלקה נכשלו: ${e.message}")
        }
    }

    /** תיקייה עם קבצי אבחון, שמועתקים לדיסק און קי יחד עם הנסיעות. */
    fun diagDir(c: Context) = File(c.filesDir, "diag")

    /**
     * דוח על אפליקציות אחרות שיש להן גישה להתראות (כמו "תמלול קולי עברי"):
     * גרסת אנדרואיד שלשמה נבנו, השירותים, האירועים שהן מאזינות להם, וההרשאות.
     * ה-AndroidManifest שלהן נשמר בתיקיית האבחון.
     */
    fun reportOthers(c: Context) {
        try {
            val pm = c.packageManager
            val enabled = NotificationManagerCompat.getEnabledListenerPackages(c).filter { it != c.packageName }
            AppLog.log("אבחון", "אפליקציות אחרות עם גישה להתראות: " + enabled.ifEmpty { listOf("אין") }.joinToString(", "))
            val flags = PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PERMISSIONS
            for (pkg in enabled) {
                val pi = try {
                    pm.getPackageInfo(pkg, flags)
                } catch (e: Exception) {
                    AppLog.log("אבחון", "$pkg: לא ניתן לקרוא (${e.javaClass.simpleName})")
                    continue
                }
                val ai = pi.applicationInfo ?: continue
                val label = try { pm.getApplicationLabel(ai).toString() } catch (_: Exception) { pkg }
                AppLog.log(
                    "אבחון",
                    "$label ($pkg): נבנתה לאנדרואיד ${ai.targetSdkVersion}, גרסה ${pi.versionName}, " +
                        "מערכת: ${if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) "כן" else "לא"}, " +
                        "קבועה: ${if (ai.flags and ApplicationInfo.FLAG_PERSISTENT != 0) "כן" else "לא"}, " +
                        "עצורה עכשיו: ${if (ai.flags and ApplicationInfo.FLAG_STOPPED != 0) "כן" else "לא"}",
                )
                AppLog.log("אבחון", "  שירותים: " + (pi.services ?: emptyArray()).joinToString(", ") {
                    it.name.substringAfterLast('.') + (it.permission?.let { p -> " [" + p.substringAfterLast('.') + "]" } ?: "")
                })
                AppLog.log("אבחון", "  מקבלי אירועים: " + (pi.receivers ?: emptyArray()).joinToString(", ") { it.name.substringAfterLast('.') })
                val listens = (SYSTEM_ACTIONS + CAR_ACTIONS).filter { action ->
                    try {
                        pm.queryBroadcastReceivers(Intent(action).setPackage(pkg), 0).isNotEmpty()
                    } catch (_: Exception) {
                        false
                    }
                }
                AppLog.log("אבחון", "  מאזינה ל: " + listens.ifEmpty { listOf("כלום מהרשימה") }.joinToString(", "))
                AppLog.log("אבחון", "  הרשאות: " + (pi.requestedPermissions ?: emptyArray()).joinToString(", ") { it.substringAfterLast('.') })
                saveManifest(c, pkg, ai.sourceDir)
            }
        } catch (e: Exception) {
            AppLog.log("אבחון", "הדוח נכשל: ${e.message}")
        }
    }

    /** שומר רק את קובץ ה-AndroidManifest (מבנה האפליקציה, בלי הקוד) מתוך קובץ ההתקנה שלה. */
    private fun saveManifest(c: Context, pkg: String, apk: String?) {
        if (apk == null) return
        try {
            ZipFile(apk).use { zip ->
                val entry = zip.getEntry("AndroidManifest.xml") ?: return
                val out = File(diagDir(c), "$pkg-AndroidManifest.xml")
                out.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
            }
        } catch (e: Exception) {
            AppLog.log("אבחון", "$pkg: לא ניתן לקרוא את קובץ ההתקנה (${e.javaClass.simpleName})")
        }
    }

    /** מסנן לאירועי הנעה וכיבוי, להאזנה כל עוד השירות פועל (רק לרישום בלוג). */
    fun carEventsFilter() = IntentFilter().apply { CAR_ACTIONS.forEach { addAction(it) } }
}
