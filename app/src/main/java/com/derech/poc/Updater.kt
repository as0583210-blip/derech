package com.derech.poc

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * עדכון אוטומטי מ-GitHub.
 *
 * כל כמה שעות (כשיש אינטרנט) בודק את הגרסה האחרונה שפורסמה במאגר ([BuildConfig.UPDATE_REPO]).
 * אם יש גרסה חדשה יותר, מוריד אותה ברקע, מוודא שזה באמת קובץ ההתקנה של האפליקציה הזו,
 * ומודיע (התראה + באנר במסך הראשי). ההתקנה עצמה רק בלחיצה, כי אנדרואיד דורש אישור.
 *
 * קובץ ההתקנה במאגר צריך להיקרא derech-<versionCode>.apk (כך הבנייה ב-GitHub קוראת לו).
 * בלי אינטרנט, או כשנטפרי חוסם: לא קורה כלום, ומנסים שוב מאוחר יותר.
 */
object Updater {
    private const val CHECK_EVERY_MS = 6 * 60 * 60_000L   // אחרי בדיקה שהצליחה
    private const val RETRY_MS = 30 * 60_000L              // אחרי בדיקה שנכשלה (אין אינטרנט וכו')
    private const val CHANNEL = "updates"
    private const val NOTIF_ID = 4077
    private val APK_NAME = Regex("""derech-(\d+)\.apk""")

    data class State(
        val readyCode: Int = 0,        // גרסה שהורדה ומוכנה להתקנה (0 = אין)
        val readyName: String = "",
        val checking: Boolean = false,
        val message: String = "",      // שורת מצב לתצוגה
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    @Volatile private var busy = false

    private fun dir(context: Context) = File(context.filesDir, "update").apply { mkdirs() }
    private fun prefs(context: Context) = context.getSharedPreferences("updater", Context.MODE_PRIVATE)

    /** בעליית התהליך: מנקה קבצים ישנים, ומציג עדכון שכבר הורד. */
    fun init(context: Context) {
        val current = BuildConfig.VERSION_CODE
        var best: File? = null
        var bestCode = 0
        dir(context).listFiles()?.forEach { f ->
            val code = APK_NAME.matchEntire(f.name)?.groupValues?.get(1)?.toIntOrNull()
            if (code == null || code <= current) f.delete()
            else if (code > bestCode) { best?.delete(); best = f; bestCode = code }
            else f.delete()
        }
        if (best != null) {
            _state.value = State(readyCode = bestCode, readyName = prefs(context).getString("readyName", "") ?: "")
        }
    }

    fun readyFile(context: Context): File? {
        val code = _state.value.readyCode
        if (code == 0) return null
        return File(dir(context), "derech-$code.apk").takeIf { it.exists() }
    }

    /** מה-tick של השירות: בודק רק אם עבר מספיק זמן מהבדיקה הקודמת. */
    fun maybeCheck(context: Context) {
        val p = prefs(context)
        val next = p.getLong("nextCheck", 0)
        if (System.currentTimeMillis() < next) return
        check(context, manual = false)
    }

    /** בדיקה עכשיו (גם מכפתור במסך הראשי). */
    fun check(context: Context, manual: Boolean = true) {
        if (busy || BuildConfig.UPDATE_REPO.isBlank()) return
        busy = true
        val app = context.applicationContext
        if (manual) _state.value = _state.value.copy(checking = true, message = "בודק אם יש גרסה חדשה...")
        Thread {
            var ok = false
            try {
                ok = runCheck(app)
            } catch (e: Exception) {
                AppLog.log("עדכון", "הבדיקה נכשלה: ${e.javaClass.simpleName} ${e.message ?: ""}")
                _state.value = _state.value.copy(message = "אין חיבור לשרת העדכונים כרגע")
            } finally {
                prefs(app).edit()
                    .putLong("nextCheck", System.currentTimeMillis() + if (ok) CHECK_EVERY_MS else RETRY_MS)
                    .apply()
                _state.value = _state.value.copy(checking = false)
                busy = false
            }
        }.start()
    }

    /** מחזיר true אם הבדיקה הושלמה (גם אם אין גרסה חדשה). */
    private fun runCheck(context: Context): Boolean {
        val conn = open("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        val code = conn.responseCode
        if (code != 200) {
            conn.disconnect()
            AppLog.log("עדכון", "שרת העדכונים החזיר קוד $code")
            _state.value = _state.value.copy(message = if (code == 404) "עוד לא פורסמה גרסה" else "שרת העדכונים לא זמין (קוד $code)")
            return code == 404
        }
        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        conn.disconnect()

        val assets = json.getJSONArray("assets")
        var newCode = 0
        var size = 0L
        var url = ""
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val c = APK_NAME.matchEntire(a.getString("name"))?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (c > newCode) {
                newCode = c
                size = a.getLong("size")
                url = a.getString("browser_download_url")
            }
        }
        val name = json.optString("name").ifBlank { json.optString("tag_name") }
        if (newCode <= BuildConfig.VERSION_CODE) {
            _state.value = _state.value.copy(message = "יש לך את הגרסה האחרונה (${BuildConfig.VERSION_NAME})")
            return true
        }
        val target = File(dir(context), "derech-$newCode.apk")
        if (_state.value.readyCode == newCode && target.length() == size) {
            _state.value = _state.value.copy(message = "")
            return true
        }

        AppLog.log("עדכון", "נמצאה גרסה חדשה: $name ($newCode). מוריד ${size / 1024} KB")
        _state.value = _state.value.copy(message = "מוריד את $name...")
        val tmp = File(dir(context), "download.tmp")
        val dl = open(url)
        if (dl.responseCode != 200) {
            val c = dl.responseCode
            dl.disconnect()
            AppLog.log("עדכון", "ההורדה נכשלה (קוד $c)")
            _state.value = _state.value.copy(message = "ההורדה נכשלה (קוד $c)")
            return false
        }
        dl.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        dl.disconnect()

        // בדיקה שזה באמת קובץ ההתקנה שלנו (ולא דף חסימה של סינון, או קובץ חלקי)
        val info = context.packageManager.getPackageArchiveInfo(tmp.absolutePath, 0)
        val infoCode = if (info == null) 0L else if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        if (tmp.length() != size || info == null || info.packageName != context.packageName || infoCode != newCode.toLong()) {
            AppLog.log("עדכון", "הקובץ שהורד לא תקין (גודל ${tmp.length()} מתוך $size). כנראה נחסם בדרך")
            tmp.delete()
            _state.value = _state.value.copy(message = "הקובץ שהורד לא תקין. אולי הסינון חוסם את ההורדה")
            return false
        }
        dir(context).listFiles()?.forEach { if (it.name != tmp.name) it.delete() }
        tmp.renameTo(target)
        prefs(context).edit().putString("readyName", name).apply()
        _state.value = State(readyCode = newCode, readyName = name)
        AppLog.log("עדכון", "$name הורדה ומוכנה להתקנה")
        notifyReady(context, name)
        return true
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "derech-app/${BuildConfig.VERSION_NAME}")
        }

    private fun notifyReady(context: Context, name: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "עדכונים", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("עדכון לתפילת הדרך")
            .setContentText("$name מוכנה להתקנה. לחץ כדי לפתוח")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(NOTIF_ID, n)
        } catch (_: SecurityException) {
            // אין הרשאת התראות: הבאנר במסך הראשי מספיק
        }
    }

    /** התקנה (בלחיצה מהמסך הראשי). אנדרואיד יציג חלון אישור. */
    fun install(context: Context) {
        val f = readyFile(context) ?: return
        val pm = context.packageManager
        if (!pm.canRequestPackageInstalls()) {
            _state.value = _state.value.copy(
                message = "צריך לאשר לתפילת הדרך \"התקנת אפליקציות לא מוכרות\", לחזור ולחץ שוב \"התקן\"",
            )
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (e: Exception) {
                AppLog.log("עדכון", "לא נפתח מסך האישור: ${e.message}")
            }
            return
        }
        val app = context.applicationContext
        _state.value = _state.value.copy(message = "מתקין...")
        Thread {
            try {
                val installer = pm.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("base.apk", 0, f.length()).use { out ->
                        f.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                    val pi = PendingIntent.getBroadcast(app, id, Intent(app, UpdateReceiver::class.java), flags)
                    AppLog.log("עדכון", "מתחיל התקנה של ${f.name}")
                    session.commit(pi.intentSender)
                }
            } catch (e: Exception) {
                AppLog.log("עדכון", "ההתקנה נכשלה: ${e.javaClass.simpleName} ${e.message ?: ""}")
                _state.value = _state.value.copy(message = "ההתקנה נכשלה: ${e.message ?: ""}")
            }
        }.start()
    }

    internal fun onInstallResult(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(confirm)
                    } catch (e: Exception) {
                        AppLog.log("עדכון", "לא נפתח חלון אישור ההתקנה: ${e.message}")
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> AppLog.log("עדכון", "ההתקנה הצליחה")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                AppLog.log("עדכון", "ההתקנה לא הושלמה (מצב $status) $msg")
                _state.value = _state.value.copy(
                    message = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "ההתקנה בוטלה"
                    else "ההתקנה נכשלה. אם הגרסה המותקנת נבנתה במחשב אחר, צריך להסיר אותה פעם אחת ולהתקין מחדש",
                )
            }
        }
    }
}

/** מקבל מאנדרואיד את תוצאת ההתקנה (כולל בקשת האישור מהמשתמש). */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updater.onInstallResult(context, intent)
}
