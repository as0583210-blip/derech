package com.derech.poc

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent

/**
 * כפתורי ההגה.
 *
 * מערכת הרכב שולחת את כפתורי ההגה (הבא, הקודם, השהיה) כמו כפתורי מדיה, לאפליקציה שהתחילה להשמיע קול אחרונה
 * ויש לה "סשן מדיה" פעיל. לכן בזמן השאלה וההשמעה האפליקציה פותחת סשן כזה, ומיד אחרי זה סוגרת אותו,
 * כדי שהכפתורים יחזרו לנגן המוזיקה.
 *
 * למה זה עבד רק לפעמים (לוג 23.10): אחרי ההקלטה של השאלה (3 שניות) האפליקציה החזירה את השמע לנגן המוזיקה.
 * הנגן חזר לנגן, ולכן הוא היה "האחרון שהתחיל להשמיע", והכפתורים הלכו אליו (עוד לפני שענו לשאלה).
 * כשלא התנגנה מוזיקה, זה עבד. מה נעשה עכשיו, כל זמן שמקשיבים:
 * 1. האפליקציה מחזיקה את השמע (המוזיקה נשארת מונמכת או עצורה) עד שעונים, ולא רק בזמן ההקלטה.
 * 2. אם בכל זאת נגן אחר מתחיל להשמיע, האפליקציה משמיעה שקט קצר, וכך חוזרת להיות האחרונה. נרשם בלוג.
 * 3. ערוץ שני: שירות הנגישות של האפליקציה (אם מופעל) מקבל את הכפתורים לפני כל אפליקציה אחרת,
 *    אם מערכת הרכב שולחת אותם כמו לחיצה על מקש. רק בזמן שמקשיבים.
 *
 * כל כפתור שמגיע נרשם בלוג ("הגה"), עם הדרך שבה הגיע (סשן מדיה או נגישות).
 */
object WheelButtons {
    private var session: MediaSession? = null
    private var onKey: ((WheelKey) -> Unit)? = null
    private var lastKeyMs = 0L
    private val main = Handler(Looper.getMainLooper())

    private var audio: AudioManager? = null
    private var focus: AudioFocusRequest? = null
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null
    /** כמה נגנים פעילים יש מכל סוג (מוזיקה, ניווט...). עלייה = נגן שהתחיל להשמיע. */
    private var knownPlayers: Map<Int, Int> = emptyMap()

    // לסיכום בלוג בסוף כל חלון
    private var viaSession = 0
    private var viaA11y = 0
    private var reclaims = 0
    private var lastReclaimMs = 0L
    private var reclaimWhy = ""
    private var otherKeysLogged = 0
    private var diagnostic = false

    /** כמו בהקלטות של האפליקציה (AudioPlayer). */
    private val ATTRS: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** מתי האפליקציה עצמה התחילה להשמיע (שאלה, נוסח, צליל), כדי לא לחשוב שזה נגן אחר. */
    @Volatile
    private var ownSoundAtMs = 0L

    /** נקרא לפני כל השמעה של האפליקציה. */
    fun markOwnSound() {
        ownSoundAtMs = SystemClock.elapsedRealtime()
    }

    /** האם מקשיבים עכשיו. */
    val active: Boolean get() = session != null

    /**
     * פותח (או מחליף את הפעולה של) ההקשבה. why: לרישום בלוג.
     * diagnostic: בבדיקת הכפתורים, כל מקש שמגיע דרך הנגישות נרשם בלוג (גם מקשים שאינם כפתורי מדיה).
     * holdAudio: להנמיך את המוזיקה כל זמן שמקשיבים (ראה למעלה). false בתזכורת על המסך בלבד (בלי שום שינוי בשמע):
     * בלי הבקשה, נגן המוזיקה לא נעצר ולא חוזר לנגן, ולכן השקט הקצר מספיק כדי שהכפתורים יגיעו לאפליקציה.
     */
    fun start(c: Context, why: String, diagnostic: Boolean = false, holdAudio: Boolean = true, handler: (WheelKey) -> Unit) {
        onKey = handler
        if (session != null) return
        val app = c.applicationContext
        try {
            val s = MediaSession(app, "derech-wheel")
            s.setCallback(callback, main)
            s.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "תפילת הדרך")
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "תפילת הדרך")
                    .build(),
            )
            s.setPlaybackState(state(PlaybackState.STATE_PLAYING))
            s.isActive = true
            session = s
        } catch (e: Exception) {
            AppLog.log("הגה", "לא ניתן להקשיב לכפתורי ההגה: ${e.message}")
            return
        }
        this.diagnostic = diagnostic
        viaSession = 0
        viaA11y = 0
        reclaims = 0
        lastReclaimMs = 0L
        otherKeysLogged = 0
        audio = app.getSystemService(AudioManager::class.java)
        if (holdAudio) holdFocus()
        watchOtherPlayers()
        val a11y = AutoStartA11y.setKeyFilter(true)
        AppLog.log(
            "הגה",
            "מקשיב לכפתורי ההגה ($why)" + (if (a11y) ", גם דרך הנגישות" else ", בלי הנגישות (לא מחוברת)") +
                if (holdAudio) "" else ", בלי להנמיך את המוזיקה",
        )
        // שקט קצר: כך האפליקציה היא האחרונה שהתחילה להשמיע, והמערכת שולחת אליה את הכפתורים
        playSilence()
    }

    /** סוגר את ההקשבה: הכפתורים והשמע חוזרים לנגן המוזיקה. */
    fun stop() {
        onKey = null
        val s = session ?: return
        session = null
        main.removeCallbacks(reclaimRunnable)
        AutoStartA11y.setKeyFilter(false)
        unwatchOtherPlayers()
        releaseFocus()
        try {
            s.isActive = false
            s.release()
        } catch (_: Exception) {
        }
        if (viaSession + viaA11y + reclaims > 0) {
            AppLog.log("הגה", "סיום הקשבה: $viaSession כפתורים דרך סשן המדיה, $viaA11y דרך הנגישות, $reclaims החזרות של הכפתורים")
        }
        audio = null
    }

    private fun state(st: Int): PlaybackState = PlaybackState.Builder()
        .setActions(
            PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP,
        )
        .setState(st, 0, 1f)
        .build()

    // ---------- להחזיק את השמע עד שעונים ----------

    private val focusListener = AudioManager.OnAudioFocusChangeListener { }

    /**
     * בקשת שמע (המוזיקה מונמכת, או נעצרת אם הנגן עוצר בהנמכה) לכל זמן ההקשבה.
     * עם listener משלה, כדי שלא תתבטל כשההקלטה של השאלה נגמרת (ל-AudioPlayer יש בקשה נפרדת).
     */
    private fun holdFocus() {
        val a = audio ?: return
        try {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(ATTRS)
                .setOnAudioFocusChangeListener(focusListener, main)
                .build()
            a.requestAudioFocus(req)
            focus = req
        } catch (e: Exception) {
            AppLog.log("הגה", "לא ניתן להחזיק את השמע: ${e.message}")
        }
    }

    private fun releaseFocus() {
        val req = focus ?: return
        focus = null
        try {
            audio?.abandonAudioFocusRequest(req)
        } catch (_: Exception) {
        }
    }

    // ---------- נגן אחר שמתחיל להשמיע ----------

    private fun countByUsage(configs: List<AudioPlaybackConfiguration>): Map<Int, Int> =
        configs.groupingBy { it.audioAttributes.usage }.eachCount()

    /**
     * המערכת מוסרת רק את הנגנים הפעילים, בלי לומר של מי הם. לכן סופרים כמה יש מכל סוג:
     * כשהמספר עולה, נגן התחיל להשמיע. אם זה לא קרה מיד אחרי השמעה של האפליקציה עצמה, זה נגן אחר.
     */
    private fun watchOtherPlayers() {
        val a = audio ?: return
        try {
            knownPlayers = countByUsage(a.activePlaybackConfigurations)
            val cb = object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                    val now = countByUsage(configs)
                    val started = now.filter { (usage, n) -> n > (knownPlayers[usage] ?: 0) }.keys
                    knownPlayers = now
                    if (started.isEmpty() || session == null) return
                    // השמעה שהאפליקציה עצמה התחילה עכשיו (שאלה, נוסח, צליל, שקט): לא נגן אחר
                    if (SystemClock.elapsedRealtime() - ownSoundAtMs < OWN_SOUND_MS) return
                    scheduleReclaim("נגן אחר התחיל להשמיע (" + started.joinToString { usageName(it) } + ")")
                }
            }
            a.registerAudioPlaybackCallback(cb, main)
            playbackCallback = cb
        } catch (e: Exception) {
            AppLog.log("הגה", "לא ניתן לעקוב אחרי נגנים אחרים: ${e.message}")
        }
    }

    private fun unwatchOtherPlayers() {
        val cb = playbackCallback ?: return
        playbackCallback = null
        try {
            audio?.unregisterAudioPlaybackCallback(cb)
        } catch (_: Exception) {
        }
        knownPlayers = emptyMap()
    }

    private fun usageName(usage: Int): String = when (usage) {
        AudioAttributes.USAGE_MEDIA -> "מוזיקה"
        AudioAttributes.USAGE_GAME -> "משחק"
        AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE -> "הוראות ניווט"
        AudioAttributes.USAGE_ASSISTANT -> "עוזר קולי"
        AudioAttributes.USAGE_NOTIFICATION -> "התראה"
        AudioAttributes.USAGE_VOICE_COMMUNICATION -> "שיחה"
        AudioAttributes.USAGE_ASSISTANCE_SONIFICATION -> "צליל מערכת"
        else -> "סוג $usage"
    }

    private val reclaimRunnable = Runnable { reclaimNow() }

    /** מחכים רגע (שהנגן האחר יסיים להתחיל), ולכל היותר פעם בשתי שניות. */
    private fun scheduleReclaim(why: String) {
        reclaimWhy = why
        main.removeCallbacks(reclaimRunnable)
        val since = SystemClock.elapsedRealtime() - lastReclaimMs
        main.postDelayed(reclaimRunnable, maxOf(RECLAIM_DELAY_MS, RECLAIM_GAP_MS - since))
    }

    private fun reclaimNow() {
        val s = session ?: return
        lastReclaimMs = SystemClock.elapsedRealtime()
        reclaims++
        if (reclaims > MAX_RECLAIMS) {
            if (reclaims == MAX_RECLAIMS + 1) AppLog.log("הגה", "יותר מדי החזרות בחלון הזה: מפסיק להחזיר")
            return
        }
        AppLog.log("הגה", "$reclaimWhy: מחזיר את כפתורי ההגה לתפילת הדרך")
        // "עצירה" ו"ניגון" מחדש: כך גם מערכת שבוחרת לפי הסשן האחרון שהתחיל לנגן תבחר בנו
        try {
            s.setPlaybackState(state(PlaybackState.STATE_PAUSED))
            s.setPlaybackState(state(PlaybackState.STATE_PLAYING))
        } catch (_: Exception) {
        }
        playSilence()
    }

    /** שקט של 0.3 שנ' (נגן רגיל של אנדרואיד, שהמערכת סופרת; צליל ToneGenerator לא נספר). */
    private fun playSilence() {
        try {
            val rate = 44_100
            val n = rate * 3 / 10
            val track = AudioTrack.Builder()
                .setAudioAttributes(ATTRS)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(n * 2)
                .build()
            track.write(ShortArray(n), 0, n)
            markOwnSound()
            track.play()
            main.postDelayed({
                try {
                    track.stop()
                } catch (_: Exception) {
                }
                track.release()
            }, 700)
        } catch (e: Exception) {
            AppLog.log("הגה", "השקט הקצר נכשל: ${e.message}")
        }
    }

    // ---------- כפתורים ----------

    private fun handle(key: WheelKey, source: String) {
        val now = SystemClock.elapsedRealtime()
        // חלק מהמערכות שולחות גם כפתור וגם פקודה על אותה לחיצה: מתעלמים מכפילות
        if (now - lastKeyMs < 400) return
        lastKeyMs = now
        AppLog.log("הגה", "התקבל: ${key.label} ($source)")
        onKey?.invoke(key)
    }

    private fun keyOf(code: Int): WheelKey? = when (code) {
        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> WheelKey.NEXT
        KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> WheelKey.PREVIOUS
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
        KeyEvent.KEYCODE_HEADSETHOOK -> WheelKey.PLAY_PAUSE
        KeyEvent.KEYCODE_MEDIA_STOP -> WheelKey.STOP
        else -> null
    }

    /**
     * מקש שהגיע דרך שירות הנגישות (לפני כל אפליקציה אחרת). מחזיר true אם המקש "נבלע":
     * כפתורי מדיה בזמן ההקשבה לא מגיעים לנגן המוזיקה. שאר המקשים (למשל עוצמה) ממשיכים כרגיל.
     */
    fun onA11yKey(ev: KeyEvent): Boolean {
        if (session == null) return false
        val key = keyOf(ev.keyCode)
        val first = ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0
        if (key == null) {
            if (first && (diagnostic || otherKeysLogged < 5)) {
                otherKeysLogged++
                AppLog.log("הגה", "נגישות: מקש אחר ${KeyEvent.keyCodeToString(ev.keyCode)} (לא נבלע)")
            }
            return false
        }
        if (first) {
            viaA11y++
            handle(key, "${KeyEvent.keyCodeToString(ev.keyCode)}, נגישות")
        }
        return true
    }

    private fun fromSession(key: WheelKey, source: String) {
        viaSession++
        handle(key, "$source, סשן מדיה")
    }

    private val callback = object : MediaSession.Callback() {
        override fun onMediaButtonEvent(intent: Intent): Boolean {
            val ev: KeyEvent? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
            }
            if (ev == null) return false
            if (ev.action != KeyEvent.ACTION_DOWN || ev.repeatCount > 0) return true
            val key = keyOf(ev.keyCode)
            if (key == null) {
                AppLog.log("הגה", "התקבל כפתור אחר: ${KeyEvent.keyCodeToString(ev.keyCode)}")
                return true
            }
            fromSession(key, KeyEvent.keyCodeToString(ev.keyCode))
            return true
        }

        // מערכות ששולחות פקודות במקום כפתורים
        override fun onSkipToNext() = fromSession(WheelKey.NEXT, "פקודה: הבא")
        override fun onSkipToPrevious() = fromSession(WheelKey.PREVIOUS, "פקודה: הקודם")
        override fun onPlay() = fromSession(WheelKey.PLAY_PAUSE, "פקודה: הפעלה")
        override fun onPause() = fromSession(WheelKey.PLAY_PAUSE, "פקודה: השהיה")
        override fun onStop() = fromSession(WheelKey.STOP, "פקודה: עצירה")
    }

    private const val OWN_SOUND_MS = 1_500L
    private const val RECLAIM_DELAY_MS = 400L
    private const val RECLAIM_GAP_MS = 2_000L
    private const val MAX_RECLAIMS = 15
}
