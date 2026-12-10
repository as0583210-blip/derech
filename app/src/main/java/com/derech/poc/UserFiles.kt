package com.derech.poc

import android.content.Context
import android.net.Uri
import com.derech.poc.logic.CityMap
import java.io.File

/**
 * קבצים שהמשתמש בחר מהדיסק און קי (הקלטות, קובץ גבולות).
 * הם מועתקים לזיכרון הפנימי של האפליקציה, וגוברים על הקבצים שבאו עם האפליקציה.
 */
object UserFiles {
    const val CITIES_FILE = "cities.txt"

    fun file(c: Context, name: String) = File(File(c.filesDir, "custom"), name)

    fun hasCustom(c: Context, name: String): Boolean = file(c, name).let { it.exists() && it.length() > 0 }

    fun hasBuiltIn(c: Context, name: String): Boolean = try {
        c.assets.open(name).close()
        true
    } catch (e: Exception) {
        false
    }

    /** מעתיק קובץ שנבחר. מחזיר הודעה למשתמש. */
    fun import(c: Context, uri: Uri, name: String): String {
        val target = file(c, name)
        val temp = File(target.parentFile, "$name.tmp")
        return try {
            target.parentFile?.mkdirs()
            val input = c.contentResolver.openInputStream(uri) ?: return "לא ניתן לפתוח את הקובץ"
            input.use { inp -> temp.outputStream().use { inp.copyTo(it) } }
            if (temp.length() == 0L) {
                temp.delete()
                return "הקובץ ריק"
            }
            if (name == CITIES_FILE) {
                val count = CityMap.parse(temp.readText()).size
                if (count == 0) {
                    temp.delete()
                    return "לא נמצאו גבולות יישובים בקובץ"
                }
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            AppLog.log("קבצים", "הוחלף $name (${target.length() / 1024} KB)")
            if (name == CITIES_FILE) CityStore.load(c)
            "✔ הקובץ הוחלף"
        } catch (e: Exception) {
            temp.delete()
            AppLog.log("קבצים", "החלפת $name נכשלה: ${e.message}")
            "ההחלפה נכשלה: ${e.message}"
        }
    }

    /** מוחק את הקובץ שהמשתמש בחר, וחוזר לקובץ שבא עם האפליקציה. */
    fun reset(c: Context, name: String) {
        file(c, name).delete()
        AppLog.log("קבצים", "$name: חזרה לקובץ המקורי")
        if (name == CITIES_FILE) CityStore.load(c)
    }
}

/** גבולות היישובים שנטענו (מהקובץ שבחר המשתמש, או מזה שבא עם האפליקציה). */
object CityStore {
    @Volatile
    var map: CityMap? = null
        private set
    @Volatile
    var loaded = false
        private set

    @Synchronized
    fun load(c: Context) {
        val text = try {
            val custom = UserFiles.file(c, UserFiles.CITIES_FILE)
            if (custom.exists()) custom.readText()
            else c.assets.open(UserFiles.CITIES_FILE).bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            null
        }
        val parsed = text?.let { CityMap.parse(it) }
        map = parsed?.takeIf { it.size > 0 }
        loaded = true
        AppLog.log("גבולות", map?.let { "נטענו גבולות של ${it.size} יישובים" } ?: "אין קובץ גבולות. היציאה מהעיר תזוהה לפי מרחק")
    }

    fun get(c: Context): CityMap? {
        if (!loaded) load(c)
        return map
    }
}
