package com.derech.poc

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.derech.poc.logic.AlertMode
import com.derech.poc.logic.Effect
import com.derech.poc.logic.Gpx
import com.derech.poc.logic.GpxTrack
import com.derech.poc.logic.Phase
import com.derech.poc.logic.PrayerEvent
import com.derech.poc.logic.PrayerMachine
import com.derech.poc.logic.PrayerState
import com.derech.poc.logic.Sample
import com.derech.poc.logic.SpeedEstimator
import com.derech.poc.logic.TripDetector
import com.derech.poc.logic.TripEvent
import com.derech.poc.logic.TripText
import com.derech.poc.logic.ZmanAlerts
import com.derech.poc.logic.ZmanDue
import com.derech.poc.logic.ZmanSettings
import java.time.Instant
import java.time.ZoneId

/**
 * שירות הרקע: מקבל מיקום, מזהה נסיעה ויציאה מהעיר,
 * ומפעיל את תפילת הדרך לפי מכונת המצבים.
 */
class TripService : Service(), LocationListener {

    private lateinit var locationManager: LocationManager
    private lateinit var audio: AudioPlayer
    private lateinit var recorder: TripRecorder
    private val main = Handler(Looper.getMainLooper())
    private val detector = TripDetector({ CityStore.get(this) }) { Prefs.settings(this) }
    private var lastTickMs = 0L
    private var prayer = PrayerState()
    private var receiverRegistered = false
    private val speedEstimator = SpeedEstimator()
    private var computedSpeedLogged = false

    // אבחון: מה ה-GPS מוסר, נכתב ללוג כל שתי דקות
    private var diagCount = 0
    private var diagReported: Double? = null
    private var diagSpeed = 0.0
    private var diagMaxSpeed = 0.0
    private var diagAcc = 0f
    private var diagLastMs = 0L

    // סימולציה
    private var simulating = false
    private var backupPrayer: PrayerState? = null
    private var backupDetector: com.derech.poc.logic.DetectorSnapshot? = null
    private var simStep: Runnable? = null

    private val askRunnable = Runnable { dispatch(PrayerEvent.Tick) }
    private val questionAudio = Runnable {
        val st = Prefs.settings(this)
        audio.play(QUESTION_FILE, duck = true, speedPct = st.speechSpeedPct, volumePct = st.playbackVolumePct) {}
    }
    private val reminderAudio = Runnable {
        val st = Prefs.settings(this)
        audio.play(reminderFile(audio), duck = true, speedPct = st.speechSpeedPct, volumePct = st.playbackVolumePct) {}
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            // אם עבר הרבה יותר מחצי דקה מהפעם הקודמת, המערכת הייתה בשינה (למשל כשהרכב כבוי)
            if (lastTickMs > 0 && now - lastTickMs > 90_000) {
                val minutes = (now - lastTickMs) / 60_000.0
                AppLog.log("מערכת", "התעוררות אחרי שינה של כ-%.1f דקות".format(minutes))
                // אם השינה התחילה בכיבוי הרכב: הוכחה שהמערכת לא סוגרת את האפליקציה ("תוכנת שינה")
                SleepGuard.onWake(this@TripService, lastTickMs, now)
                Prefs.saveLastStart(this@TripService, "התעוררות משינה")
                showAliveToast(minutes)
            }
            lastTickMs = now
            if (now - diagLastMs >= 120_000) {
                if (diagLastMs > 0) logGpsDiag()
                diagLastMs = now
            }
            if (!simulating) {
                SleepGuard.heartbeat(this@TripService, now)
                handleTripEvents(detector.onTick(now))
                Prefs.saveDetector(this@TripService, detector.snapshot())
            }
            dispatch(PrayerEvent.Tick)
            if (!simulating) checkZmanim(now)
            // עדכון מ-GitHub: בודק בעצמו רק פעם בכמה שעות, וברקע
            if (!simulating) Updater.maybeCheck(this@TripService)
            main.postDelayed(this, 30_000)
        }
    }

    private val systemEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val name = when (intent.action) {
                Intent.ACTION_SCREEN_ON -> "המסך נדלק"
                Intent.ACTION_SCREEN_OFF -> "המסך כבה"
                Intent.ACTION_POWER_CONNECTED -> "חובר מתח"
                Intent.ACTION_POWER_DISCONNECTED -> "נותק מתח"
                Intent.ACTION_SHUTDOWN -> "המערכת נכבית"
                Intent.ACTION_TIME_CHANGED -> "השעה במערכת שונתה"
                else -> intent.action ?: "?"
            }
            AppLog.log("מערכת", name)
            // לפני כיבוי או שינה: שומרים את מצב הנסיעה ואת המיקום האחרון, להמשך אחרי ההנעה הבאה
            if (!simulating && intent.action?.let { it in SAVE_ON } == true) Prefs.saveDetector(this@TripService, detector.snapshot())
        }
    }

    /** חיבור דיסק און קי: מעתיקים אליו לבד את הנסיעות (אם זה הדיסק און קי שנבחר). */
    private val mediaEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            AppLog.log("מערכת", "חובר דיסק און קי")
            main.postDelayed({ autoExport("חיבור דיסק און קי") }, 5_000)
        }
    }
    private var mediaRegistered = false

    /** אירועי הנעה וכיבוי של מערכות רכב: רק נרשמים בלוג, כדי לדעת מה המערכת הזו שולחת. */
    private val carEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            AppLog.log("מערכת", "אירוע רכב: ${intent.action}")
        }
    }
    private var carRegistered = false

    /** העתקה אוטומטית ברקע, ובועונת כשהועתקו נסיעות. */
    private fun autoExport(why: String) {
        if (simulating) return
        TripExport.autoExportAsync(this, why) { n ->
            main.post {
                val busy = prayer.phase == Phase.ASKING || prayer.phase == Phase.PLAYING || prayer.phase == Phase.CONFIRM_STOP
                if (!busy) {
                    BubbleOverlay.showToast(this, if (n == 1) "✔ נסיעה אחת הועתקה לדיסק און קי" else "✔ $n נסיעות הועתקו לדיסק און קי", 4_000)
                }
            }
        }
    }

    private fun logGpsDiag() {
        val rep = diagReported?.let { "%.0f".format(it) } ?: "לא מדווחת"
        // בלי נקודות בשתי הדקות האלה: המהירות והדיוק האחרונים כבר לא נכונים, ולכן לא מציגים אותם
        val gps = if (diagCount == 0) "ב-2 דקות: אין נקודות GPS. "
        else "ב-2 דקות: $diagCount נקודות GPS. מהירות %.0f (מקסימום %.0f) קמ\"ש, מהמערכת: $rep. דיוק %.0f מ'. ".format(diagSpeed, diagMaxSpeed, diagAcc)
        AppLog.log(
            "אבחון",
            gps +
                (if (detector.inTrip) "בנסיעה, מוצא: ${detector.originName ?: "לא ידוע"}, %.1f ק\"מ מחוץ ליישוב".format(detector.drivenOutsideKm) else "לא בנסיעה"),
        )
        diagCount = 0
        diagMaxSpeed = 0.0
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        audio = AudioPlayer(this)
        recorder = TripRecorder(this)

        val lastAlive = getSharedPreferences("state", MODE_PRIVATE).getLong("lastAlive", 0)
        if (lastAlive > 0) {
            createdOffMin = (System.currentTimeMillis() - lastAlive) / 60_000.0
            AppLog.log("שירות", "עלה אחרי הפסקה של כ-%.1f דקות".format(createdOffMin))
        }

        // המשך מהמצב השמור
        detector.restore(Prefs.loadDetector(this))
        recorder.resume(detector.inTrip)
        prayer = Prefs.loadPrayer(this)
        // שאלה או השמעה שנקטעו באמצע (קריסה או כיבוי) חוזרות למצב "נדחה"
        if (prayer.phase == Phase.ASKING || prayer.phase == Phase.PLAYING || prayer.phase == Phase.CONFIRM_STOP) {
            prayer = prayer.copy(phase = Phase.SNOOZED, snoozeUntilMs = System.currentTimeMillis() + 60_000)
            AppLog.log("תפילת הדרך", "שאלה שנקטעה תחזור בעוד דקה")
        }
        publish()
        if (prayer.phase == Phase.SNOOZED) scheduleAsk(prayer.snoozeUntilMs)
        main.post(tick)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SHUTDOWN)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        ContextCompat.registerReceiver(this, systemEvents, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        try {
            val media = IntentFilter(Intent.ACTION_MEDIA_MOUNTED).apply { addDataScheme("file") }
            ContextCompat.registerReceiver(this, mediaEvents, media, ContextCompat.RECEIVER_EXPORTED)
            mediaRegistered = true
        } catch (e: Exception) {
            AppLog.log("מערכת", "לא ניתן להאזין לחיבור דיסק און קי: ${e.message}")
        }
        try {
            ContextCompat.registerReceiver(this, carEvents, AutoStartDoctor.carEventsFilter(), ContextCompat.RECEIVER_EXPORTED)
            carRegistered = true
        } catch (e: Exception) {
            AppLog.log("מערכת", "לא ניתן להאזין לאירועי הרכב: ${e.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val reason = intent?.getStringExtra(EXTRA_REASON) ?: if (intent == null) "הפעלה מחדש אוטומטית" else "פתיחת האפליקציה"
        if (!startInForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!StatusStore.serviceRunning.value) {
            AppLog.log("שירות", "השירות התחיל ($reason)")
            Prefs.saveLastStart(this, reason)
            SleepGuard.serviceStarted(this)
            StatusStore.serviceRunning.value = true
            Thread { CityStore.get(this); main.post { detector.resolveOriginCity() } }.start()
            // "חזרה אוטומטית": בדיקה שהמערכת באמת מחוברת, ותיקון אם לא
            AutoStartDoctor.check(this, main)
            // דוח על אפליקציות אחרות שעולות לבד (פעם אחת בכל עלייה של האפליקציה)
            if (!othersReported) {
                othersReported = true
                Thread { AutoStartDoctor.reportOthers(this) }.start()
            }
            // אחרי דקה (עד שהדיסק און קי מוכן): מעתיקים לבד את מה שחדש
            main.postDelayed({ autoExport("עלייה") }, 60_000)
            // ניתוח ההקלטות מראש ברקע (כמה שניות), כדי שהטקסט והדילוג על פסוקים יהיו מוכנים מתחילת ההשמעה
            main.postDelayed({ prefetchRecordings() }, 90_000)
        }
        startLocation()
        // אירוע הנעה או עליית מערכת (מגיע רק מ-BootReceiver). כמה זמן הייתה כבויה: בעלייה ראשונה של התהליך לפי
        // הפעימה האחרונה של התהליך הקודם, אחרת לפי ה-tick האחרון (התעוררות שה-tick עוד לא ראה)
        if (intent?.hasExtra(EXTRA_REASON) == true) {
            val off = if (firstStart) createdOffMin
            else if (lastTickMs > 0) (System.currentTimeMillis() - lastTickMs) / 60_000.0 else null
            showAliveToast(off)
        }
        firstStart = false

        when (intent?.action) {
            ACTION_TEST_QUESTION -> dispatch(PrayerEvent.ForceAsk)
            ACTION_ASK_AGAIN -> {
                // "לשאול שוב היום": השאלה תופיע ביציאה הבאה מהעיר, גם באמצע הנסיעה הנוכחית
                prayer = PrayerState(day = today(System.currentTimeMillis()))
                main.removeCallbacks(askRunnable)
                BubbleOverlay.hide(this)
                if (!simulating) {
                    detector.rearm()
                    Prefs.saveDetector(this, detector.snapshot())
                    recorder.note("המשתמש ביקש לשאול שוב היום")
                }
                AppLog.log(
                    "תפילת הדרך",
                    "לשאול שוב היום: השאלה תופיע ביציאה הבאה מהעיר" + (detector.originName?.let { " (מוצא: $it)" } ?: ""),
                )
                publish()
                StatusStore.trip.value = TripStatus(detector.inTrip, detector.lastDistanceKm, simulating, detector.originName)
            }
            ACTION_RESET_TODAY -> {
                prayer = PrayerState(day = today(System.currentTimeMillis()))
                main.removeCallbacks(askRunnable)
                BubbleOverlay.hide(this)
                AppLog.log("תפילת הדרך", "המצב של היום אופס ידנית")
                publish()
            }
            ACTION_SIMULATE -> startSimulation(intent.getStringExtra(EXTRA_SIM_FILE))
            ACTION_STOP_SIMULATION -> if (simulating) {
                simStep?.let { main.removeCallbacks(it) }
                AppLog.log("סימולציה", "נעצרה ידנית")
                finishSimulation(120)
            }
        }
        return START_STICKY
    }

    private var lastAliveToastMs = 0L
    /** כמה דקות התהליך הקודם לא פעל (לפי הפעימה האחרונה שלו), או null אם לא ידוע. */
    private var createdOffMin: Double? = null
    private var firstStart = true

    /**
     * בועונת קטנה וצליל קצר שמראים שהאפליקציה פועלת. לכל היותר פעם בדקה, גם אם הגיעו כמה אירועי הנעה.
     * offMinutes: כמה זמן המערכת הייתה כבויה (null = לא ידוע). הצליל רק אחרי כיבוי של startupSoundMinOffMin לפחות,
     * כדי שלא יישמע בכל עצירה קצרה באמצע נסיעה (לוג 23.10: 4 פעמים בשעה וחצי).
     */
    private fun showAliveToast(offMinutes: Double? = null) {
        val now = System.currentTimeMillis()
        if (now - lastAliveToastMs < 60_000) return
        lastAliveToastMs = now
        // השהיה קצרה כדי שהמסך של מערכת הרכב יספיק לעלות
        main.postDelayed({ BubbleOverlay.showToast(this, "✓ תפילת הדרך פועלת") }, 1_500)
        // הצליל קצת אחרי, כדי שהשמע של המערכת יספיק לעלות. נשמע גם בלי הרשאת בועה. לא בזמן שאלה או השמעה.
        main.postDelayed({
            val busy = prayer.phase == Phase.ASKING || prayer.phase == Phase.PLAYING || prayer.phase == Phase.CONFIRM_STOP
            val st = Prefs.settings(this)
            val longEnough = st.startupSoundMinOffMin <= 0 || offMinutes == null || offMinutes >= st.startupSoundMinOffMin
            if (st.startupSound && !busy && !audio.isPlaying()) {
                if (longEnough) {
                    audio.startupChime()
                    AppLog.log("שמע", "צליל עלייה")
                } else {
                    AppLog.log("שמע", "בלי צליל עלייה: כבויה רק %.0f דקות (פחות מ-%d)".format(offMinutes ?: 0.0, st.startupSoundMinOffMin))
                }
            }
        }, 2_500)
    }

    // ---------- מיקום ----------

    private fun startInForeground(): Boolean {
        // לחיצה על ההתראה (במסך ההתראות) פותחת את האפליקציה, כמו הסמל במסך האפליקציות
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, App.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("תפילת הדרך")
            .setContentText("פועל ברקע")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            true
        } catch (e: Exception) {
            AppLog.log("שירות", "לא ניתן להפעיל שירות רקע: ${e.message}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!Permissions.hasLocation(this)) {
            AppLog.log("GPS", "אין הרשאת מיקום")
            return
        }
        try {
            locationManager.removeUpdates(this)
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
        } catch (e: Exception) {
            AppLog.log("GPS", "שגיאה בהפעלת GPS: ${e.message}")
        }
    }

    override fun onLocationChanged(location: Location) {
        val now = System.currentTimeMillis()
        val previous = StatusStore.gps.value
        // מהירות מהמכשיר, ואם הוא לא מדווח (או מדווח תמיד 0): לפי המרחק בין הנקודות
        val reported = if (location.hasSpeed()) location.speed * 3.6 else null
        val speed = speedEstimator.speedKmh(
            location.elapsedRealtimeNanos / 1_000_000, location.latitude, location.longitude, reported,
        ).toFloat()
        if (speedEstimator.usingComputed && !computedSpeedLogged) {
            computedSpeedLogged = true
            AppLog.log("GPS", "המערכת לא מדווחת מהירות. המהירות מחושבת לפי המיקום")
        }
        diagCount++
        diagReported = reported
        diagSpeed = speed.toDouble()
        diagMaxSpeed = maxOf(diagMaxSpeed, diagSpeed)
        diagAcc = location.accuracy
        StatusStore.gps.value = GpsStatus(true, location.latitude, location.longitude, speed, location.accuracy, location.time, now)
        if (!previous.hasFix || now - previous.receivedAtMs > 10_000) {
            AppLog.log("GPS", "יש קליטה. דיוק %.0f מ'".format(location.accuracy))
        }
        if (simulating) return // בזמן סימולציה מתעלמים מה-GPS האמיתי
        handleSample(Sample(now, location.latitude, location.longitude, speed.toDouble(), location.accuracy.toDouble()))
    }

    override fun onProviderEnabled(provider: String) {
        AppLog.log("GPS", "ה-GPS הופעל")
    }

    override fun onProviderDisabled(provider: String) {
        AppLog.log("GPS", "ה-GPS כובה")
        // במערכת הרכב ה-GPS כבה בכיבוי הרכב. נשמר כדי לדעת אם המערכת סגרה את האפליקציה בגלל הכיבוי
        if (!simulating) SleepGuard.carOff(this)
        StatusStore.gps.value = StatusStore.gps.value.copy(hasFix = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
    }

    private fun handleSample(s: Sample) {
        val events = detector.onSample(s)
        if (!simulating) recorder.onSample(s, detector.inTrip, events.map { TripText.note(it, detector.originName, detector.drivenOutsideKm) })
        handleTripEvents(events)
        if (events.isNotEmpty() && !simulating) Prefs.saveDetector(this, detector.snapshot())
        StatusStore.trip.value = TripStatus(detector.inTrip, detector.lastDistanceKm, simulating, detector.originName)
    }

    private fun handleTripEvents(events: List<TripEvent>) {
        for (e in events) {
            when (e) {
                is TripEvent.Started -> AppLog.log("נסיעה", TripText.note(e, detector.originName, detector.drivenOutsideKm).text)
                is TripEvent.CityExit -> {
                    AppLog.log("נסיעה", TripText.note(e, detector.originName).text)
                    if (Prefs.settings(this).enabled) dispatch(PrayerEvent.CityExit)
                    else {
                        AppLog.log("תפילת הדרך", "התזכורת כבויה בהגדרות")
                        noteReal("התזכורת כבויה בהגדרות")
                    }
                }
                is TripEvent.Ended -> {
                    AppLog.log("נסיעה", "הנסיעה הסתיימה")
                    // סיום בלי נקודת GPS (עמידה ארוכה): סוגרים את קובץ הנסיעה
                    if (!simulating) {
                        recorder.finish(TripText.note(e, null))
                        main.postDelayed({ autoExport("סוף נסיעה") }, 3_000)
                    }
                    dispatch(PrayerEvent.TripEnded)
                }
                else -> AppLog.log("נסיעה", TripText.note(e, detector.originName).text)
            }
        }
        StatusStore.trip.value = TripStatus(detector.inTrip, detector.lastDistanceKm, simulating, detector.originName)
    }

    // ---------- תפילת הדרך ----------

    private fun today(nowMs: Long): String =
        Instant.ofEpochMilli(nowMs).atZone(ZoneId.of("Asia/Jerusalem")).toLocalDate().toString()

    private fun dispatch(event: PrayerEvent) {
        val now = System.currentTimeMillis()
        val result = PrayerMachine.reduce(prayer, event, now, today(now), Prefs.settings(this))
        val changed = result.state != prayer
        prayer = result.state
        if (changed) publish()
        result.effects.forEach { perform(it) }
    }

    private fun publish() {
        if (!simulating) Prefs.savePrayer(this, prayer)
        StatusStore.prayer.value = prayer
        syncWheel()
    }

    /**
     * כפתורי ההגה: מקשיבים רק בזמן השאלה, ההשמעה ושאלת "לתזכר שוב?". בשאר הזמן הם חוזרים לנגן המוזיקה.
     * לחיצה בהגה "לוחצת" על הכפתור המתאים בבועה (ראה WheelMap), גם כשבועת ההשמעה מוסתרת.
     * כל זמן שמקשיבים, המוזיקה נשארת מונמכת (או עצורה), כדי שנגן המוזיקה לא יחזור לנגן ויקח את הכפתורים.
     */
    private fun syncWheel() {
        val st = Prefs.settings(this)
        if (st.wheelButtons && WheelMap.listening(prayer.phase)) {
            // תזכורת על המסך בלבד: בלי שום שינוי בשמע (המוזיקה לא מונמכת)
            val visual = prayer.phase == Phase.ASKING && AlertMode.of(st.alertMode) == AlertMode.VISUAL_ONLY
            val why = when {
                simulating -> "סימולציה"
                visual -> "תזכורת על המסך"
                else -> "שאלה והשמעה"
            }
            WheelButtons.start(this, why, holdAudio = !visual) { key ->
                val label = WheelMap.label(prayer.phase, key, Prefs.settings(this).alertMode) ?: return@start
                if (!BubbleOverlay.press(label, " בהגה")) AppLog.log("הגה", "אין עכשיו כפתור \"$label\" בבועה")
            }
        } else {
            WheelButtons.stop()
        }
    }

    private fun perform(effect: Effect) {
        when (effect) {
            Effect.ShowQuestion -> showQuestion()
            Effect.PlayReminder -> playReminder()
            Effect.ShowVisualReminder -> showVisualReminder()
            Effect.PlayPrayer -> playPrayer()
            Effect.ShowStopQuestion -> showStopQuestion()
            Effect.CloseBubble -> BubbleOverlay.hide(this)
            is Effect.ScheduleAsk -> scheduleAsk(effect.atMs)
            is Effect.Log -> AppLog.log("תפילת הדרך", effect.text)
        }
    }

    private fun scheduleAsk(atMs: Long) {
        main.removeCallbacks(askRunnable)
        main.postDelayed(askRunnable, (atMs - System.currentTimeMillis()).coerceAtLeast(0))
    }

    private fun prefix() = if (simulating) "סימולציה: " else ""

    /** הערה בקובץ הנסיעה המוקלטת (רק בנסיעה אמיתית). */
    private fun noteReal(text: String) {
        if (!simulating) recorder.note(text)
    }

    private fun showQuestion() {
        val settings = Prefs.settings(this)
        noteReal("השאלה הוצגה")
        audio.chime()
        main.removeCallbacks(questionAudio)
        main.postDelayed(questionAudio, 600)
        BubbleOverlay.show(
            this, prefix() + "לומר עכשיו תפילת הדרך?",
            buttons = listOf("כן", "אחר כך", "לא"),
            timeoutMs = settings.bubbleTimeoutSec * 1000L,
            defaultButton = if (settings.noAnswerMeansYes) "כן" else "אחר כך",
            hint = if (settings.wheelButtons) WheelMap.hint(Phase.ASKING) else null,
            onButton = { label ->
                main.removeCallbacks(questionAudio)
                main.removeCallbacks(noAnswerRunnable)
                audio.stop()
                noteReal("תשובה: $label")
                dispatch(
                    when (label) {
                        "כן" -> PrayerEvent.Yes
                        "לא" -> PrayerEvent.No
                        else -> PrayerEvent.Later
                    }
                )
            },
            onTimeout = {
                main.removeCallbacks(questionAudio)
                audio.stop()
                noteReal("אין תשובה (" + (if (settings.noAnswerMeansYes) "כן" else "אחר כך") + ")")
                dispatch(PrayerEvent.NoAnswer)
            },
        )
        noBubbleFallback(settings.bubbleTimeoutSec * 1000L)
    }

    /**
     * בלי הרשאת בועה, הבועה לא מופיעה ולא נסגרת לבד, והשאלה הייתה נשארת פתוחה (וכפתורי ההגה תפוסים).
     * לכן אחרי הזמן של הבועה ממשיכים כמו "אין תשובה".
     */
    private fun noBubbleFallback(timeoutMs: Long) {
        if (android.provider.Settings.canDrawOverlays(this)) return
        AppLog.log("תפילת הדרך", "אין הרשאת הצגה מעל אפליקציות: הבועה לא מופיעה, ממשיך כמו \"אין תשובה\"")
        main.removeCallbacks(noAnswerRunnable)
        main.postDelayed(noAnswerRunnable, timeoutMs)
    }

    private val noAnswerRunnable = Runnable { if (prayer.phase == Phase.ASKING) dispatch(PrayerEvent.NoAnswer) }

    /** תזכורת קולית בלבד: צליל והקלטה קצרה. בלי בועה, בלי השמעת התפילה ובלי כפתורי ההגה. */
    private fun playReminder() {
        noteReal("תזכורת קולית")
        main.removeCallbacks(questionAudio)
        main.removeCallbacks(reminderAudio)
        audio.chime()
        main.postDelayed(reminderAudio, 600)
    }

    /**
     * תזכורת על המסך בלבד: בועה בלי צליל ובלי הקלטה. "אמרתי" סוגר את היום (נאמרה),
     * "אחר כך" או בלי תשובה: תזכורת חוזרת (אולי לא ראו אותה), "לא": בלי תזכורת נוספת היום.
     */
    private fun showVisualReminder() {
        val settings = Prefs.settings(this)
        noteReal("התזכורת הוצגה על המסך (בלי שמע)")
        main.removeCallbacks(questionAudio)
        main.removeCallbacks(reminderAudio)
        val timeoutMs = settings.visualBubbleSec * 1000L
        BubbleOverlay.show(
            this, prefix() + VISUAL_TEXT,
            buttons = listOf(WheelMap.SAID, "אחר כך", "לא"),
            timeoutMs = timeoutMs,
            defaultButton = "אחר כך",
            hint = if (settings.wheelButtons) WheelMap.hint(Phase.ASKING, AlertMode.VISUAL_ONLY) else null,
            onButton = { label ->
                main.removeCallbacks(noAnswerRunnable)
                noteReal("תשובה: $label")
                dispatch(
                    when (label) {
                        WheelMap.SAID -> PrayerEvent.SaidMyself
                        "לא" -> PrayerEvent.No
                        else -> PrayerEvent.Later
                    }
                )
            },
            onTimeout = {
                noteReal("אין תשובה (אחר כך)")
                dispatch(PrayerEvent.NoAnswer)
            },
        )
        noBubbleFallback(timeoutMs)
    }

    private fun showStopQuestion() {
        val settings = Prefs.settings(this)
        BubbleOverlay.show(
            this, prefix() + "לתזכר שוב בעוד ${settings.snoozeMinutes} דקות?",
            buttons = listOf("כן", "לא"),
            timeoutMs = settings.stopQuestionSec * 1000L,
            defaultButton = "לא",
            hint = if (settings.wheelButtons) WheelMap.hint(Phase.CONFIRM_STOP) else null,
            onButton = { label -> dispatch(if (label == "כן") PrayerEvent.RemindAgain else PrayerEvent.NoRemind) },
            onTimeout = { dispatch(PrayerEvent.NoRemind) },
        )
    }

    /** ניתוח ההקלטות שיושמעו (רק מה שצריך: טקסט על המסך, או דילוג על פסוקים). */
    private fun prefetchRecordings() {
        val st = Prefs.settings(this)
        if (AlertMode.of(st.alertMode) != AlertMode.FULL) return
        if (st.showPrayerText) AudioEnvelope.prefetch(this, Nusach.of(st.nusach).audioFile)
        if (st.playExtraVerses) ExtraVerses.prepare(this)
    }

    private fun playPrayer() {
        val st = Prefs.settings(this)
        // אם עוד לא נותחו (למשל מיד אחרי העלייה): מתחילים עכשיו, בזמן הנוסח
        if (st.playExtraVerses) ExtraVerses.prepare(this)
        val nusach = Nusach.of(st.nusach)
        val file = nusach.audioFile
        if (!audio.hasFile(file)) {
            AppLog.log("תפילת הדרך", "חסרה הקלטה לנוסח ${nusach.label} ($file)")
            BubbleOverlay.show(this, "חסרה הקלטת הנוסח (${nusach.label}). ראה במסך האפליקציה", timeoutMs = 10_000)
            dispatch(PrayerEvent.PlaybackFailed)
            return
        }
        // הטקסט על המסך, נגלל לפי ההקלטה (אם הופעל בהגדרות)
        val text = if (st.showPrayerText) TextFollower.phrasesFor(this, nusach)?.let { TextFollower(this, audio, it, file) } else null
        BubbleOverlay.showPlayer(
            this, prefix() + "תפילת הדרך", progress = { audio.progress() }, onStop = { audio.stop() }, text = text,
            hint = if (st.wheelButtons) WheelMap.hint(Phase.PLAYING) else null,
        )
        audio.play(file, duck = false, speedPct = st.speechSpeedPct, volumePct = st.playbackVolumePct) { completed ->
            if (completed && Prefs.settings(this).playExtraVerses && audio.hasFile(EXTRA_FILE) && ExtraVerses.anythingToPlay(this)) {
                playExtraVerses()
            } else {
                if (completed && Prefs.settings(this).playExtraVerses && audio.hasFile(EXTRA_FILE)) {
                    AppLog.log("תפילת הדרך", "כל הפסוקים הנוספים כבויים בהגדרות")
                }
                if (completed && Prefs.settings(this).playExtraVerses) {
                    AppLog.log("תפילת הדרך", "ההגדרה לפסוקים נוספים פעילה, אבל חסר הקובץ $EXTRA_FILE")
                }
                BubbleOverlay.hide(this)
                noteReal(if (completed) "הנוסח הושמע עד הסוף" else "ההשמעה נעצרה")
                dispatch(if (completed) PrayerEvent.PlaybackDone else PrayerEvent.PlaybackStopped)
            }
        }
    }

    /** הפסוקים הנוספים, אחרי שהנוסח הושמע עד הסוף. התפילה נחשבת שנאמרה גם אם עוצרים כאן. */
    private fun playExtraVerses() {
        val st = Prefs.settings(this)
        // הטקסט של הפסוקים על המסך, נגלל לפי ההקלטה (אם הופעל בהגדרות)
        val text = if (st.showPrayerText) {
            TextFollower.phrasesFromFile(this, Nusach.EXTRA_TEXT_FILE)?.let { TextFollower(this, audio, it, EXTRA_FILE) }
        } else null
        // אם הסתירו בהגה את הבועה של הנוסח, גם הבועה של הפסוקים נשארת מוסתרת
        BubbleOverlay.showPlayer(
            this, prefix() + "פסוקים נוספים", progress = { audio.progress() }, onStop = { audio.stop() }, text = text,
            hint = if (st.wheelButtons) WheelMap.hint(Phase.PLAYING) else null, keepHidden = true,
        )
        var stopSkipping: () -> Unit = {}
        audio.play(EXTRA_FILE, duck = false, speedPct = st.speechSpeedPct, volumePct = st.playbackVolumePct) {
            stopSkipping()
            BubbleOverlay.hide(this)
            dispatch(PrayerEvent.PlaybackDone)
        }
        // דילוג על הקבוצות שכובו בהגדרות (בסוף: עוצר, וזה נחשב כמו סוף ההשמעה)
        stopSkipping = ExtraVerses.follow(this, audio, main)
    }

    // ---------- התראות זמנים ----------

    /**
     * כל חצי דקה: האם הגיע זמן להתראה (סוף זמן קריאת שמע, הדלקת נרות וכו'), לפי המיקום וההגדרות.
     * לא בזמן שאלה או השמעה של תפילת הדרך (ההתראה מחכה, עד הזמן עצמו). כל התראה פעם אחת.
     */
    private fun checkZmanim(now: Long) {
        val z = Prefs.settings(this).zman
        if (!z.enabled) return
        if (z.onlyDriving && !detector.inTrip) return
        if (WheelMap.listening(prayer.phase) || audio.isPlaying()) return
        val (lat, lon) = ZmanPlace.location(this) ?: return
        val due = ZmanAlerts.due(now, lat, lon, z, ZmanPlace.isJerusalem(this, lat, lon), Prefs.zmanFired(this))
        val d = due.firstOrNull() ?: return
        Prefs.addZmanFired(this, d.keys, ZmanAlerts.dateOf(now))
        announceZman(d, z)
    }

    private fun announceZman(d: ZmanDue, z: ZmanSettings) {
        val text = ZmanAlerts.text(d)
        AppLog.log("זמנים", text)
        noteReal("זמנים: $text")
        val mode = AlertMode.of(z.alertMode)
        if (mode != AlertMode.VISUAL_ONLY) {
            audio.chime()
            // הקלטה לזמן הזה, אם הוספת בחלק "קבצים" (למשל zman-shema.mp3)
            val file = d.time.kind.file
            if (audio.hasFile(file)) {
                val st = Prefs.settings(this)
                main.postDelayed({ audio.play(file, duck = true, speedPct = st.speechSpeedPct, volumePct = st.playbackVolumePct) {} }, 600)
            }
        }
        if (mode != AlertMode.AUDIO_ONLY) BubbleOverlay.show(this, text, timeoutMs = ZMAN_BUBBLE_MS)
    }

    // ---------- סימולציה ----------

    /**
     * נסיעה מדומה מקובץ: file הוא נתיב לנסיעה מוקלטת, או "asset:שם" לקובץ מובנה (ברירת מחדל: sim-trip.gpx).
     * הזמנים כמו בקובץ, מואצים פי SIM_SPEEDUP. נקודות ה-GPS האמיתיות לא משפיעות בזמן הסימולציה.
     */
    private fun startSimulation(file: String?) {
        if (simulating) return
        val source = file ?: "asset:sim-trip.gpx"
        val track: GpxTrack = try {
            val text = if (source.startsWith("asset:")) {
                assets.open(source.removePrefix("asset:")).bufferedReader().use { it.readText() }
            } else {
                java.io.File(source).readText()
            }
            Gpx.parse(text)
        } catch (e: Exception) {
            AppLog.log("סימולציה", "לא ניתן לקרוא את קובץ הנסיעה: ${e.message}")
            return
        }
        val samples = track.samplesFrom(System.currentTimeMillis())
        if (samples.isEmpty()) {
            AppLog.log("סימולציה", "אין נקודות בקובץ הנסיעה")
            return
        }
        backupPrayer = prayer
        backupDetector = detector.snapshot()
        simulating = true
        detector.reset()
        prayer = PrayerState(day = today(System.currentTimeMillis()))
        main.removeCallbacks(askRunnable)
        AppLog.log(
            "סימולציה",
            "מתחילה: ${track.name ?: source.substringAfterLast('/')}, ${samples.size} נקודות, " +
                "${track.durationMs / 60_000} דקות נסיעה (מואץ פי $SIM_SPEEDUP)",
        )
        publish()

        var i = 0
        val step = object : Runnable {
            override fun run() {
                if (!simulating) return
                if (i >= samples.size) {
                    finishSimulation(0)
                    return
                }
                handleSample(samples[i])
                i++
                val wait = if (i < samples.size) (samples[i].timeMs - samples[i - 1].timeMs) / SIM_SPEEDUP else 0
                main.postDelayed(this, wait.coerceIn(10L, 2_000L))
            }
        }
        simStep = step
        main.post(step)
    }

    /** מחכה שהמשתמש יסיים לענות (עד 2 דקות), ואז מחזיר את המצב האמיתי. */
    private fun finishSimulation(waitedSec: Int) {
        if ((prayer.phase == Phase.ASKING || prayer.phase == Phase.PLAYING || prayer.phase == Phase.CONFIRM_STOP) && waitedSec < 120) {
            main.postDelayed({ finishSimulation(waitedSec + 1) }, 1000)
            return
        }
        AppLog.log("סימולציה", "הסתיימה. מצב סופי בסימולציה: ${prayer.phase}")
        audio.stop()
        BubbleOverlay.hide(this)
        main.removeCallbacks(askRunnable)
        simulating = false
        backupDetector?.let { detector.restore(it) }
        prayer = backupPrayer ?: prayer
        publish()
        if (prayer.phase == Phase.SNOOZED) scheduleAsk(prayer.snoozeUntilMs)
        StatusStore.trip.value = TripStatus(detector.inTrip, 0.0, false)
    }

    override fun onDestroy() {
        locationManager.removeUpdates(this)
        main.removeCallbacksAndMessages(null)
        audio.stop()
        WheelButtons.stop()
        if (receiverRegistered) unregisterReceiver(systemEvents)
        if (mediaRegistered) unregisterReceiver(mediaEvents)
        if (carRegistered) unregisterReceiver(carEvents)
        if (!simulating) Prefs.saveDetector(this, detector.snapshot())
        recorder.suspend()
        StatusStore.serviceRunning.value = false
        SleepGuard.serviceStopped(this)
        AppLog.log("שירות", "השירות נעצר")
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        const val QUESTION_FILE = "question.mp3"
        /** ההקלטה של נוסח אשכנז (לכל נוסח יש קובץ משלו, ראה Nusach). */
        const val NUSACH_FILE = "nusach.mp3"
        const val EXTRA_FILE = "extra.mp3"
        /** הקלטה קצרה לתזכורת הקולית בלבד (לא חובה). בלי הקובץ מושמעת הקלטת השאלה. */
        const val REMINDER_FILE = "reminder.mp3"
        /** כמה זמן בועת התראת הזמנים על המסך. */
        const val ZMAN_BUBBLE_MS = 10_000L
        /** הטקסט של התזכורת על המסך בלבד. */
        const val VISUAL_TEXT = "יצאת מהעיר. זה הזמן לומר תפילת הדרך"

        /** איזו הקלטה מושמעת בתזכורת הקולית: reminder.mp3, ואם אין: השאלה. */
        fun reminderFile(audio: AudioPlayer): String =
            if (audio.hasFile(REMINDER_FILE)) REMINDER_FILE else {
                AppLog.log("שמע", "אין הקלטת תזכורת ($REMINDER_FILE): מושמעת הקלטת השאלה במקומה")
                QUESTION_FILE
            }
        const val EXTRA_REASON = "reason"
        const val ACTION_TEST_QUESTION = "com.derech.poc.TEST_QUESTION"
        const val ACTION_RESET_TODAY = "com.derech.poc.RESET_TODAY"
        const val ACTION_ASK_AGAIN = "com.derech.poc.ASK_AGAIN"
        const val ACTION_SIMULATE = "com.derech.poc.SIMULATE"
        const val ACTION_STOP_SIMULATION = "com.derech.poc.STOP_SIMULATION"
        /** לסימולציה: נתיב לקובץ נסיעה, או "asset:שם" לקובץ מובנה. */
        const val EXTRA_SIM_FILE = "simFile"
        private const val SIM_SPEEDUP = 30L
        /** הדוח על אפליקציות אחרות כבר נכתב בתהליך הזה. */
        private var othersReported = false
        private val SAVE_ON = setOf(Intent.ACTION_SCREEN_OFF, Intent.ACTION_SHUTDOWN, Intent.ACTION_POWER_DISCONNECTED)

        fun start(context: Context, action: String? = null, reason: String? = null, simFile: String? = null) {
            if (!Permissions.hasLocation(context)) {
                AppLog.log("שירות", "לא הופעל: חסרה הרשאת מיקום")
                return
            }
            val intent = Intent(context, TripService::class.java)
            if (reason != null) intent.putExtra(EXTRA_REASON, reason)
            if (action != null) intent.action = action
            if (simFile != null) intent.putExtra(EXTRA_SIM_FILE, simFile)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                AppLog.log("שירות", "הפעלה נכשלה: ${e.message}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TripService::class.java))
        }
    }
}
