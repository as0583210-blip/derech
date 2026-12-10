package com.derech.poc

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "לא לסגור בכיבוי הרכב": "תוכנת שינה" במערכות FYT.
 *
 * במערכת של המשתמש (FYT, UNISOC uis7862, אנדרואיד 12) כיבוי הרכב סוגר את האפליקציות כמו "עצירה בכוח"
 * (גם השעון המעורר נמחק), ובהנעה שום דבר לא מעיר אותן. ב-22.10 המשתמש סימן את "תפילת הדרך" ב:
 * הגדרות ← הגדרות יצרן ← "תוכנת שינה" ("כאשר שינה, אל תהרוג את התהליך").
 * מאז האפליקציה נשארת פועלת בשינה (לוג 22.10: כיבוי ב-18:26, התעוררות ב-18:33 בלי עלייה מחדש).
 *
 * אפליקציה רגילה לא יכולה לקרוא את הרשימה הזו. לכן:
 * 1. האשף פותח את ההגדרות של מערכת הרכב, ובועה אומרת לאן להיכנס ומה לסמן. המשתמש מאשר "סימנתי".
 * 2. האפליקציה בודקת לבד בכל כיבוי: נשארה פועלת (אומת), או נסגרה (הסימון חסר). ראה SleepCheck.
 */
object SleepGuard {
    /** הקוד של "הגדרות יצרן" במערכת של המשתמש (FYT). במערכות אחרות הוא עשוי להיות שונה. */
    const val FACTORY_CODE = "8888"

    /** המסלול בהגדרות של מערכת הרכב. */
    const val PATH = "הגדרות יצרן (קוד $FACTORY_CODE) ← \"תוכנת שינה\" ← לסמן ✓ ליד \"תפילת הדרך\""
    private const val BUBBLE = "הגדרות יצרן (קוד $FACTORY_CODE) ← \"תוכנת שינה\" ← סמן ✓ ליד \"תפילת הדרך\". ואז חזור לאפליקציה"

    private const val K_USER = "sleepUserSaidMs"
    private const val K_SURVIVED = "sleepSurvivedMs"
    private const val K_KILLED = "sleepKilledMs"
    private const val K_CAR_OFF = "carOffMs"
    private const val K_BOOT = "aliveBootCount"
    private const val K_BOOT_WALL = "aliveBootWallMs"
    private const val K_CLEAN = "serviceStoppedCleanly"

    private fun prefs(c: Context) = c.getSharedPreferences("state", Context.MODE_PRIVATE)
    private val ddmmHhmm = SimpleDateFormat("dd/MM HH:mm", Locale.US)
    private fun fmt(ms: Long) = ddmmHhmm.format(Date(ms))

    // ---------- זיהוי מערכת FYT ----------

    /** חבילות של FYT. רשומות גם ב-<queries> במניפסט, אחרת אנדרואיד מסתיר אותן. */
    private val FYT_PACKAGES = listOf(
        "com.syu.ms", "com.syu.settings", "com.syu.carinfo", "com.syu.bt", "com.syu.canbus", "com.syu.radio",
        "com.fyt.settings", "com.fyt.boot",
    )

    @Volatile
    private var fytCache: Boolean? = null

    /** האם זו מערכת רכב של FYT (שבה יש "תוכנת שינה" בהגדרות יצרן). */
    fun isFyt(c: Context): Boolean = fytCache ?: detectFyt(c).also { fytCache = it }

    private fun detectFyt(c: Context): Boolean {
        val pm = c.packageManager
        val known = FYT_PACKAGES.any { pkg ->
            try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: Exception) {
                false
            }
        }
        if (known) return true
        if (launcherApps(c).any { it.pkg.startsWith("com.syu.") || it.pkg.startsWith("com.fyt.") }) return true
        // FYT על מעבד UNISOC: הדגם מתחיל ב-uis (אצל המשתמש: uis7862a_1h10_Natv)
        return Build.MANUFACTURER.equals("UNISOC", ignoreCase = true) &&
            Build.MODEL.lowercase(Locale.ROOT).startsWith("uis")
    }

    private class LauncherApp(val pkg: String, val label: String, val activity: String)

    @Suppress("DEPRECATION")
    private fun launcherApps(c: Context): List<LauncherApp> = try {
        val pm = c.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map {
            LauncherApp(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.activityInfo.name)
        }
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * אפליקציית ההגדרות של מערכת הרכב (שבה "הגדרות יצרן"): סמל "הגדרות" במסך האפליקציות,
     * ועדיפות להגדרות של FYT על פני ההגדרות הרגילות של אנדרואיד.
     */
    private fun carSettingsApp(c: Context): LauncherApp? {
        fun score(a: LauncherApp): Int {
            val label = a.label.lowercase(Locale.ROOT)
            val pkg = a.pkg.lowercase(Locale.ROOT)
            if (!("הגדרות" in label || "setting" in label || "设置" in label)) return 0
            var s = 3
            if (pkg.startsWith("com.syu.") || pkg.startsWith("com.fyt.")) s += 2
            if ("setting" in pkg) s += 1
            return s
        }
        return launcherApps(c).filter { it.pkg != c.packageName }.maxByOrNull { score(it) }?.takeIf { score(it) > 0 }
    }

    /** פותח את ההגדרות של מערכת הרכב, ובועה אומרת לאן להיכנס ומה לסמן. */
    fun openSleepSettings(c: Context) {
        val fyt = launcherApps(c).filter { it.pkg.startsWith("com.syu.") || it.pkg.startsWith("com.fyt.") }
        AppLog.log("אבחון", "אפליקציות FYT במסך האפליקציות: " + fyt.joinToString(", ") { "${it.label} (${it.pkg})" }.ifEmpty { "אין" })
        val app = carSettingsApp(c)
        val opened = app != null && try {
            c.startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(ComponentName(app.pkg, app.activity))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            AppLog.log("הגדרות", "פותח את ההגדרות של מערכת הרכב: ${app.label} (${app.pkg}/${app.activity})")
            true
        } catch (e: Exception) {
            AppLog.log("הגדרות", "פתיחת ${app.pkg} נכשלה: ${e.javaClass.simpleName}")
            false
        }
        if (!opened) {
            AppLog.log("הגדרות", "לא נמצאה אפליקציית ההגדרות של מערכת הרכב. פותח את ההגדרות הרגילות")
            Permissions.openSettings(c, Settings.ACTION_SETTINGS, false)
        }
        BubbleOverlay.showToast(c, BUBBLE, 45_000)
    }

    // ---------- מצב ----------

    /** המשתמש אישר שסימן את האפליקציה ב"תוכנת שינה". */
    fun userConfirmed(c: Context) {
        prefs(c).edit().putLong(K_USER, System.currentTimeMillis()).apply()
        AppLog.log("שינה", "המשתמש אישר: \"תפילת הדרך\" מסומנת ב\"תוכנת שינה\". ייבדק בכיבוי הרכב הבא")
    }

    fun verdict(c: Context): SleepVerdict {
        val p = prefs(c)
        return SleepCheck.verdict(p.getLong(K_USER, 0), p.getLong(K_SURVIVED, 0), p.getLong(K_KILLED, 0))
    }

    /** השלב באשף הושלם: אומת, או שהמשתמש אמר שסימן (עד שכיבוי יראה אחרת). */
    fun done(c: Context): Boolean = verdict(c).let { it == SleepVerdict.VERIFIED || it == SleepVerdict.USER_SAID }

    /** שורת הסבר לפי המצב, לאשף ולמסך ההגדרות. */
    fun describe(c: Context): String {
        val p = prefs(c)
        return when (verdict(c)) {
            SleepVerdict.VERIFIED -> "✓ נבדק בכיבוי הרכב (${fmt(p.getLong(K_SURVIVED, 0))}): האפליקציה נשארה פועלת."
            SleepVerdict.USER_SAID -> "סימנת. האפליקציה תבדוק לבד בכיבוי הרכב הבא."
            SleepVerdict.FAILED ->
                "בכיבוי הרכב (${fmt(p.getLong(K_KILLED, 0))}) המערכת סגרה את האפליקציה. צריך לסמן: $PATH."
            SleepVerdict.UNKNOWN -> "בהגדרות של מערכת הרכב: $PATH. כך כיבוי הרכב לא סוגר את האפליקציה."
        }
    }

    // ---------- אירועים מהשירות ----------

    private fun bootCount(c: Context): Long = try {
        Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT).toLong()
    } catch (_: Exception) {
        -1L
    }

    private fun bootWallMs(now: Long) = now - SystemClock.elapsedRealtime()

    /** פעימה מהשירות (כל 30 שנ'): מתי התהליך היה חי, ובאיזו עלייה של המערכת. */
    fun heartbeat(c: Context, now: Long) {
        prefs(c).edit()
            .putLong("lastAlive", now)
            .putLong(K_BOOT, bootCount(c))
            .putLong(K_BOOT_WALL, bootWallMs(now))
            .apply()
    }

    /** ה-GPS כובה. במערכת הרכב זה קורה בכיבוי הרכב, לפני השינה. נשמר מיד, כי ייתכן שהתהליך ייסגר תוך שניות. */
    fun carOff(c: Context) {
        prefs(c).edit().putLong(K_CAR_OFF, System.currentTimeMillis()).commit()
    }

    fun serviceStarted(c: Context) {
        prefs(c).edit().putBoolean(K_CLEAN, false).apply()
    }

    fun serviceStopped(c: Context) {
        prefs(c).edit().putBoolean(K_CLEAN, true).commit()
    }

    /** התעוררות משינה, והתהליך נשאר חי: אם השינה התחילה בכיבוי הרכב, זו הוכחה שהסימון עובד. */
    fun onWake(c: Context, lastTickMs: Long, now: Long) {
        val carOff = prefs(c).getLong(K_CAR_OFF, 0)
        if (!SleepCheck.survivedCarOff(lastTickMs, now, carOff)) return
        prefs(c).edit().putLong(K_SURVIVED, now).apply()
        AppLog.log(
            "שינה",
            "✓ האפליקציה נשארה פועלת כשהרכב היה כבוי (%.0f דקות)".format((now - lastTickMs) / 60_000.0) +
                if (isFyt(c)) ". הסימון ב\"תוכנת שינה\" עובד" else "",
        )
    }

    /** בעליית תהליך חדש (App.onCreate): למה נעלם התהליך הקודם. */
    fun onProcessStart(c: Context) {
        try {
            val p = prefs(c)
            val now = System.currentTimeMillis()
            val lastAlive = p.getLong("lastAlive", 0)
            val carOff = p.getLong(K_CAR_OFF, 0)
            val same = SleepCheck.sameBoot(p.getLong(K_BOOT, -1), bootCount(c), p.getLong(K_BOOT_WALL, 0), bootWallMs(now))
            val updatedAt = try {
                c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime
            } catch (_: Exception) {
                0L
            }
            when (SleepCheck.classify(lastAlive, same, updatedAt, p.getBoolean(K_CLEAN, false), carOff)) {
                PrevEnd.KILLED_AFTER_CAR_OFF -> {
                    p.edit().putLong(K_KILLED, carOff).apply()
                    AppLog.log(
                        "שינה",
                        "✘ בכיבוי הרכב (${fmt(carOff)}) המערכת סגרה את האפליקציה" +
                            if (isFyt(c)) ". כדי למנוע: $PATH" else "",
                    )
                }
                PrevEnd.KILLED_OTHER -> AppLog.log("שינה", "האפליקציה נסגרה ב-${fmt(lastAlive)} בערך (לא בכיבוי הרכב)")
                PrevEnd.REBOOT -> AppLog.log("שינה", "המערכת הופעלה מחדש מאז הריצה הקודמת")
                else -> {}
            }
        } catch (e: Exception) {
            AppLog.log("שינה", "בדיקת הסגירה הקודמת נכשלה: ${e.message}")
        }
    }
}
