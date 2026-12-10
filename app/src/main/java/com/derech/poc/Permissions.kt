package com.derech.poc

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

object Permissions {
    private fun granted(c: Context, p: String) =
        ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    fun hasLocation(c: Context) = granted(c, Manifest.permission.ACCESS_FINE_LOCATION)
    fun hasBackgroundLocation(c: Context) = granted(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    fun hasPostNotifications(c: Context) =
        Build.VERSION.SDK_INT < 33 || granted(c, Manifest.permission.POST_NOTIFICATIONS)
    fun canOverlay(c: Context) = Settings.canDrawOverlays(c)
    fun isBatteryExempt(c: Context) =
        (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(c.packageName)

    /** "חזרה אוטומטית אחרי הנעה": גישה להתראות. */
    fun hasAutoStart(c: Context) = AutoStartListener.isEnabled(c)

    /** "חזרה אוטומטית (נגישות)": שירות הנגישות הופעל. */
    fun hasA11y(c: Context) = AutoStartA11y.isEnabled(c)

    /** פותח את מסך "גישה להתראות": ישר למתג של האפליקציה (אנדרואיד 11 ומעלה), ואם אין, לרשימה. */
    fun openAutoStartSettings(c: Context) {
        if (Build.VERSION.SDK_INT >= 30) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    android.content.ComponentName(c, AutoStartListener::class.java).flattenToString(),
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                c.startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        openSettings(c, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, false)
    }

    /** פותח מסך הגדרות. במערכות רכב חלק מהמסכים לא קיימים, ולכן זה נרשם בלוג. */
    fun openSettings(c: Context, action: String, withPackage: Boolean) {
        val intent = Intent(action).apply {
            if (withPackage) data = Uri.parse("package:${c.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            c.startActivity(intent)
        } catch (e: Exception) {
            AppLog.log("הרשאות", "מסך ההגדרות לא קיים במכשיר: $action")
        }
    }
}

data class PermissionSnapshot(
    val location: Boolean,
    val backgroundLocation: Boolean,
    val postNotifications: Boolean,
    val overlay: Boolean,
    val batteryExempt: Boolean,
    /** חזרה אוטומטית אחרי הנעה (גישה להתראות). לא חובה, אבל בלעדיה האפליקציה לא עולה לבד בחלק מהמערכות. */
    val autoStart: Boolean = false,
) {
    val allRequired get() = location && backgroundLocation && overlay

    companion object {
        fun read(c: Context) = PermissionSnapshot(
            location = Permissions.hasLocation(c),
            backgroundLocation = Permissions.hasBackgroundLocation(c),
            postNotifications = Permissions.hasPostNotifications(c),
            overlay = Permissions.canOverlay(c),
            batteryExempt = Permissions.isBatteryExempt(c),
            autoStart = Permissions.hasAutoStart(c),
        )
    }
}
