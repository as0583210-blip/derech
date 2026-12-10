package com.derech.poc

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.derech.poc.logic.Gpx
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * העתקת הנסיעות המוקלטות והלוג אל מחוץ לאפליקציה, כדי להעביר אותם למחשב.
 * לדיסק און קי: בפעם הראשונה בוחרים אותו (מסך התיקיות של המערכת), ומאז מספיקה לחיצה אחת.
 * כל העתקה יוצרת תיקייה חדשה derech-תאריך, ובה כל הנסיעות והלוג.
 */
object TripExport {
    private fun prefs(c: Context) = c.getSharedPreferences("export", Context.MODE_PRIVATE)

    private fun folderName() = "derech-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())

    private fun filesToCopy(c: Context): List<Pair<File, String>> {
        val out = TripRecorder.list(c).map { it to "application/octet-stream" }.toMutableList()
        AppLog.logFile()?.takeIf { it.exists() }?.let { out += it to "text/plain" }
        // קבצי אבחון (למשל מבנה של אפליקציה אחרת שעולה לבד)
        AutoStartDoctor.diagDir(c).listFiles()?.filter { it.isFile }?.forEach { out += it to "application/octet-stream" }
        return out
    }

    /** התיקייה (בדיסק און קי) שנבחרה בפעם הקודמת, או null. */
    fun savedTree(c: Context): Uri? = prefs(c).getString("tree", null)?.let { Uri.parse(it) }

    /** שומר את הבחירה, כדי שבפעם הבאה לא צריך לבחור שוב. */
    fun rememberTree(c: Context, uri: Uri) {
        try {
            c.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: Exception) {
        }
        prefs(c).edit().putString("tree", uri.toString()).apply()
    }

    /** מעתיק לתיקייה שנבחרה. מחזיר הודעה למשתמש, או null אם התיקייה לא זמינה (צריך לבחור שוב). */
    fun exportToTree(c: Context, tree: Uri): String? {
        val resolver = c.contentResolver
        return try {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val name = folderName()
            val folder = DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
                ?: return null
            val files = filesToCopy(c)
            var count = 0
            var failed = 0
            for ((f, mime) in files) {
                val doc = DocumentsContract.createDocument(resolver, folder, mime, f.name) ?: continue
                if (writeAndSync(c, doc, f)) count++ else failed++
            }
            val trips = files.count { it.first.name.endsWith(".gpx") }
            AppLog.log("ייצוא", "הועתקו $count קבצים לתיקייה $name" + if (failed > 0) ", $failed נכשלו" else "")
            if (failed > 0) "⚠ $failed קבצים לא הועתקו עד הסוף. ראה בלוג, ונסה שוב"
            else "✔ הועתקו $trips נסיעות והלוג לתיקייה $name. אפשר להוציא את הדיסק און קי"
        } catch (e: Exception) {
            AppLog.log("ייצוא", "ההעתקה לתיקייה שנבחרה נכשלה: ${e.message}")
            null
        }
    }

    /**
     * כותב את הקובץ ומוודא שהוא נשמר פיזית בדיסק און קי (sync), ולא רק בזיכרון של המערכת.
     * בלי זה, דיסק און קי שהוצא מיד אחרי ההעתקה נשאר עם קבצים ריקים (קרה ב-7.10 וב-20.10).
     * בסוף בודק שהגודל בדיסק און קי כמו המקור.
     */
    private fun writeAndSync(c: Context, doc: Uri, src: File): Boolean {
        return try {
            // "wt": כתיבה מחדש מההתחלה (קובץ קיים נמחק קודם, גם כשהחדש קצר ממנו)
            val pfd = c.contentResolver.openFileDescriptor(doc, "wt") ?: return false
            pfd.use { fd ->
                java.io.FileOutputStream(fd.fileDescriptor).use { out ->
                    src.inputStream().use { it.copyTo(out) }
                    out.flush()
                    fd.fileDescriptor.sync()
                }
            }
            val size = sizeOf(c, doc)
            if (size != null && size != src.length()) {
                AppLog.log("ייצוא", "${src.name}: נכתבו $size מתוך ${src.length()} בתים")
                false
            } else true
        } catch (e: Exception) {
            AppLog.log("ייצוא", "${src.name}: ההעתקה נכשלה: ${e.message}")
            false
        }
    }

    /** הגודל של הקובץ בדיסק און קי, או null אם המערכת לא מדווחת. */
    private fun sizeOf(c: Context, doc: Uri): Long? = try {
        c.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { cur ->
            if (cur.moveToFirst() && !cur.isNull(0)) cur.getLong(0) else null
        }
    } catch (_: Exception) {
        null
    }

    // ---------- העתקה אוטומטית ----------

    /** התיקייה בדיסק און קי שאליה מועתק הכול אוטומטית. במחשב מעתיקים אותה לתיקייה trips. */
    const val AUTO_FOLDER = "derech"

    private val autoRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * מעתיק לבד את הנסיעות והלוג לתיקייה derech בדיסק און קי שנבחר, רק מה שחדש או שהשתנה.
     * רץ ברקע. אם אין דיסק און קי (או שלא נבחר), לא קורה כלום.
     * onDone מקבל כמה נסיעות חדשות הועתקו (נקרא רק אם הועתקו נסיעות).
     */
    fun autoExportAsync(c: Context, why: String, onDone: (Int) -> Unit = {}) {
        val app = c.applicationContext
        if (!Prefs.settings(app).autoExport || savedTree(app) == null) return
        if (!autoRunning.compareAndSet(false, true)) return
        Thread {
            try {
                val trips = autoExport(app, why)
                if (trips != null && trips > 0) onDone(trips)
            } finally {
                autoRunning.set(false)
            }
        }.start()
    }

    /** מחזיר כמה נסיעות הועתקו, או null אם הדיסק און קי לא זמין. */
    private fun autoExport(c: Context, why: String): Int? {
        val tree = savedTree(c) ?: return null
        val resolver = c.contentResolver
        return try {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
            val folder = children(c, tree, rootId)[AUTO_FOLDER]?.first
                ?: DocumentsContract.createDocument(resolver, root, DocumentsContract.Document.MIME_TYPE_DIR, AUTO_FOLDER)
                ?: return null
            val existing = children(c, tree, DocumentsContract.getDocumentId(folder))
            var trips = 0
            var other = 0
            var failed = 0
            for ((f, mime) in filesToCopy(c)) {
                val ex = existing[f.name]
                if (ex != null && ex.second == f.length()) continue // כבר שם, באותו גודל
                val doc = ex?.first ?: DocumentsContract.createDocument(resolver, folder, mime, f.name)
                if (doc == null) {
                    failed++
                    continue
                }
                if (writeAndSync(c, doc, f)) {
                    if (f.name.endsWith(".gpx")) trips++ else other++
                } else failed++
            }
            val msg = "העתקה אוטומטית ($why): $trips נסיעות" + (if (other > 0) " והלוג" else "") +
                (if (failed > 0) ", $failed נכשלו" else "")
            if (trips > 0 || failed > 0) AppLog.log("ייצוא", msg)
            prefs(c).edit().putLong("autoMs", System.currentTimeMillis()).putString("autoMsg", msg).apply()
            trips
        } catch (e: Exception) {
            // בדרך כלל: הדיסק און קי לא מחובר
            null
        }
    }

    /** הילדים של תיקייה בדיסק און קי: שם → (כתובת, גודל). */
    private fun children(c: Context, tree: Uri, parentId: String): Map<String, Pair<Uri, Long>> {
        val out = HashMap<String, Pair<Uri, Long>>()
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        c.contentResolver.query(
            uri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
            ),
            null, null, null,
        )?.use { cur ->
            while (cur.moveToNext()) {
                val id = cur.getString(0) ?: continue
                val name = cur.getString(1) ?: continue
                val size = if (cur.isNull(2)) -1L else cur.getLong(2)
                out[name] = DocumentsContract.buildDocumentUriUsingTree(tree, id) to size
            }
        }
        return out
    }

    /** ההעתקה האוטומטית האחרונה: (זמן, תיאור), להצגה במסך. */
    fun lastAuto(c: Context): Pair<Long, String>? {
        val p = prefs(c)
        val ms = p.getLong("autoMs", 0)
        return if (ms > 0) ms to (p.getString("autoMsg", "") ?: "") else null
    }

    /** מעתיק לתיקיית ההורדות (Download/derech-תאריך). */
    fun exportToDownloads(c: Context): String {
        val name = folderName()
        val resolver = c.contentResolver
        var count = 0
        val files = filesToCopy(c)
        for ((f, mime) in files) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + name)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: continue
                resolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
                count++
            } catch (e: Exception) {
                AppLog.log("ייצוא", "שמירת ${f.name} נכשלה: ${e.message}")
            }
        }
        AppLog.log("ייצוא", "נשמרו $count קבצים ב-Download/$name")
        return if (count > 0) "✔ נשמרו ${files.count { it.first.name.endsWith(".gpx") }} נסיעות והלוג ב-Download/$name"
        else "השמירה נכשלה, ראה בלוג"
    }

    /** מוסיף נסיעה מקובץ GPX (למשל מסלול שהוכן במחשב), כדי להריץ אותה כסימולציה. */
    fun importGpx(c: Context, uri: Uri): String {
        return try {
            val text = c.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
                ?: return "לא ניתן לפתוח את הקובץ"
            val track = Gpx.parse(text)
            if (track.points.size < 2) return "לא נמצאה נסיעה בקובץ (צריך נקודות עם שעה)"
            val f = File(TripRecorder.dir(c), "imported-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".gpx")
            f.parentFile?.mkdirs()
            f.writeText(text, Charsets.UTF_8)
            AppLog.log("קבצים", "נוספה נסיעה מקובץ: ${track.points.size} נקודות")
            "✔ נוספה נסיעה (${track.points.size} נקודות)"
        } catch (e: Exception) {
            "ההוספה נכשלה: ${e.message}"
        }
    }
}
