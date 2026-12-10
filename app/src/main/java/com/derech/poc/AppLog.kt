package com.derech.poc

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** לוג פשוט: נשמר בזיכרון (לתצוגה) ובקובץ (לשליחה למפתח). */
object AppLog {
    private const val MAX_LINES = 300
    private const val MAX_FILE_BYTES = 2L * 1024 * 1024

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines

    private var file: File? = null
    private val format = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)

    fun init(context: Context) {
        // זיכרון פנימי: זמין תמיד, גם מיד אחרי עליית המערכת
        file = File(context.filesDir, "derech-log.txt")
    }

    @Synchronized
    fun log(component: String, message: String) {
        val line = "${format.format(Date())} [$component] $message"
        Log.i("Derech", line)
        _lines.value = (_lines.value + line).takeLast(MAX_LINES)
        try {
            val f = file ?: return
            if (f.exists() && f.length() > MAX_FILE_BYTES) {
                // שומרים את החצי האחרון של הקובץ
                val keep = f.readLines().takeLast(5000)
                f.writeText(keep.joinToString("\n", postfix = "\n"))
            }
            f.appendText(line + "\n")
        } catch (_: Exception) {
        }
    }

    fun filePath(): String = file?.absolutePath ?: "-"

    fun logFile(): File? = file

    /**
     * שומר עותק של הלוג בתיקיית ההורדות (Download), שאליה מנהלי קבצים יכולים לגשת,
     * כדי שאפשר יהיה להעתיק אותו לדיסק און קי. לא דורש הרשאה מאנדרואיד 10.
     */
    fun exportToDownloads(context: Context): String? {
        val source = file ?: return null
        return try {
            val name = "derech-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                if (source.exists() && source.length() > 0) {
                    source.inputStream().use { it.copyTo(out) }
                } else {
                    // אם הקובץ חסר, לפחות השורות שבזיכרון
                    out.write(_lines.value.joinToString("\n", postfix = "\n").toByteArray())
                }
            }
            log("לוג", "נשמר עותק: Download/$name")
            "Download/$name"
        } catch (e: Exception) {
            log("לוג", "שמירת העותק נכשלה: ${e.message}")
            null
        }
    }
}
