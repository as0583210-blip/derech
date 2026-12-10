package com.derech.poc

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import kotlin.math.roundToInt

/**
 * משמיע צליל התראה וקבצי שמע: question.mp3 (השאלה), nusach.mp3 (הנוסח), extra.mp3 (פסוקים).
 * קובץ שהמשתמש בחר מהדיסק און קי גובר על הקובץ שבא עם האפליקציה.
 */
class AudioPlayer(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var onDone: ((Boolean) -> Unit)? = null
    private var savedVolume: Int? = null

    fun hasFile(name: String): Boolean = UserFiles.hasCustom(app, name) || UserFiles.hasBuiltIn(app, name)

    fun chime() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 90)
            WheelButtons.markOwnSound()
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
            main.postDelayed({ tone.release() }, 800)
        } catch (e: Exception) {
            AppLog.log("שמע", "צליל ההתראה נכשל: ${e.message}")
        }
    }

    /** צליל עלייה: שני צפצופים קצרים, שונה מצליל השאלה. */
    fun startupChime() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            WheelButtons.markOwnSound()
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 300)
            main.postDelayed({ tone.release() }, 800)
        } catch (e: Exception) {
            AppLog.log("שמע", "צליל העלייה נכשל: ${e.message}")
        }
    }

    /** האם מושמע עכשיו קובץ (שאלה, נוסח או פסוקים). */
    fun isPlaying(): Boolean = player != null

    /** המיקום בהשמעה הנוכחית, במילישניות של ההקלטה (לא תלוי במהירות ההקראה). */
    fun positionMs(): Long = try {
        player?.currentPosition?.toLong() ?: 0L
    } catch (e: Exception) {
        0L
    }

    /** אורך ההקלטה הנוכחית במילישניות (0 אם אין). */
    fun durationMs(): Long = try {
        player?.duration?.toLong()?.coerceAtLeast(0) ?: 0L
    } catch (e: Exception) {
        0L
    }

    /** כמה מההשמעה הנוכחית כבר הושמע, מ-0 עד 1. */
    fun progress(): Float = try {
        val mp = player
        if (mp == null || mp.duration <= 0) 0f else (mp.currentPosition.toFloat() / mp.duration).coerceIn(0f, 1f)
    } catch (e: Exception) {
        0f
    }

    /**
     * משמיע קובץ. duck=true: המוזיקה מונמכת (לשאלה). duck=false: המוזיקה נעצרת (לנוסח).
     * speedPct: מהירות באחוזים. volumePct: עוצמת המערכת בזמן ההשמעה (0 = בלי לשנות).
     * onDone(true) אם הסתיים עד הסוף, onDone(false) אם נעצר או נכשל.
     */
    fun play(name: String, duck: Boolean, speedPct: Int = 100, volumePct: Int = 0, onDone: (Boolean) -> Unit) {
        // עצירת השמעה קודמת, בלי להפעיל את הקריאה החוזרת שלה
        this.onDone = null
        release()

        if (!hasFile(name)) {
            AppLog.log("שמע", "הקובץ $name לא נמצא")
            main.post { onDone(false) }
            return
        }
        val request = AudioFocusRequest.Builder(
            if (duck) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        ).setAudioAttributes(attrs).build()
        audio.requestAudioFocus(request)
        focus = request
        if (volumePct > 0) raiseVolume(volumePct)

        val mp = MediaPlayer()
        try {
            val custom = UserFiles.file(app, name)
            if (UserFiles.hasCustom(app, name)) {
                mp.setDataSource(custom.absolutePath)
            } else {
                app.assets.openFd(name).use { fd -> mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
            }
            mp.setAudioAttributes(attrs)
            mp.setOnCompletionListener { finish(true) }
            mp.setOnErrorListener { _, what, extra ->
                AppLog.log("שמע", "שגיאה בהשמעת $name ($what/$extra)")
                finish(false)
                true
            }
            mp.prepare()
            player = mp
            this.onDone = onDone
            if (speedPct != 100) {
                // שינוי מהירות בלי לשנות את גובה הקול
                try {
                    mp.playbackParams = mp.playbackParams.setSpeed(speedPct / 100f).setPitch(1f)
                } catch (e: Exception) {
                    AppLog.log("שמע", "המערכת לא תומכת בשינוי מהירות: ${e.message}")
                }
            }
            // כדי שמעקב כפתורי ההגה לא יחשוב שזה נגן אחר
            WheelButtons.markOwnSound()
            if (!mp.isPlaying) mp.start()
        } catch (e: Exception) {
            AppLog.log("שמע", "לא ניתן להשמיע את $name: ${e.message}")
            mp.release()
            release()
            main.post { onDone(false) }
        }
    }

    /** קפיצה למקום בהשמעה הנוכחית (במילישניות של ההקלטה). */
    fun seekTo(ms: Long) {
        try {
            player?.seekTo(ms, MediaPlayer.SEEK_CLOSEST)
        } catch (e: Exception) {
            AppLog.log("שמע", "קפיצה בהקלטה נכשלה: ${e.message}")
        }
    }

    /** עוצר השמעה. מפעיל onDone(false). */
    fun stop() {
        if (player != null) finish(false)
    }

    private fun raiseVolume(pct: Int) {
        try {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = (max * pct / 100.0).roundToInt().coerceIn(1, max)
            val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (current != target) {
                savedVolume = current
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            }
        } catch (e: Exception) {
            AppLog.log("שמע", "לא ניתן לשנות עוצמה: ${e.message}")
        }
    }

    private fun finish(completed: Boolean) {
        release()
        val cb = onDone
        onDone = null
        cb?.invoke(completed)
    }

    private fun release() {
        player?.let {
            try {
                it.stop()
            } catch (_: Exception) {
            }
            it.release()
        }
        player = null
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        savedVolume?.let {
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0)
            } catch (_: Exception) {
            }
        }
        savedVolume = null
    }
}
