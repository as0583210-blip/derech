package com.derech.poc

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        val channel = NotificationChannel(CHANNEL_ID, "שירות רקע", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        AppLog.log(
            "מערכת",
            "האפליקציה עלתה, גרסה $VERSION. מכשיר: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, " +
                "אנדרואיד ${android.os.Build.VERSION.RELEASE}",
        )
        // למה נעלם התהליך הקודם: אם המערכת סגרה אותו בכיבוי הרכב, האשף יציע לסמן אותו ב"תוכנת שינה"
        SleepGuard.onProcessStart(this)
        // האם שירות הנגישות כובה מאז הריצה הקודמת (אנדרואיד מכבה אותו בעצירה בכוח)
        AutoStartA11y.checkOnProcessStart(this)
        Watchdog.schedule(this)
        // עדכון שכבר הורד: להציג אותו מיד במסך הראשי
        Updater.init(this)
    }

    companion object {
        const val CHANNEL_ID = "background"
        val VERSION: String = BuildConfig.VERSION_NAME
    }
}
