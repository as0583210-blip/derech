package com.derech.poc

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder
import kotlin.math.log10

/**
 * עוצמת ההקלטה לאורך הזמן (dB בחלונות של 20 מ"ש), לסנכרון הטקסט.
 * מפענח את הקובץ (MP3 וכו') עם המפענח של המערכת. לוקח פחות משנייה להקלטה של דקה.
 * התוצאה נשמרת בזיכרון לפי הקובץ (שם, גודל ותאריך), כדי לא לפענח שוב בכל השמעה.
 */
object AudioEnvelope {
    const val FRAME_MS = 20

    private val cache = HashMap<String, FloatArray>()

    private fun key(c: Context, name: String): String {
        val f = UserFiles.file(c, name)
        return if (UserFiles.hasCustom(c, name)) "custom:$name:${f.length()}:${f.lastModified()}" else "asset:$name"
    }

    private val locks = HashMap<String, Any>()

    /** כבר נותחה (בזיכרון), בלי לחכות. */
    fun cached(c: Context, name: String): FloatArray? = synchronized(cache) { cache[key(c, name)] }

    /**
     * null אם הפענוח נכשל. אם אותה הקלטה כבר מפוענחת עכשיו (למשל ניתוח מראש ברקע), מחכים לה ולא מפענחים שוב.
     * נקרא מתהליך ברקע (הפענוח לוקח כמה שניות).
     */
    fun get(c: Context, name: String): FloatArray? {
        val k = key(c, name)
        synchronized(cache) { cache[k]?.let { return it } }
        val lock = synchronized(locks) { locks.getOrPut(k) { Any() } }
        synchronized(lock) {
            synchronized(cache) { cache[k]?.let { return it } }
            val t0 = android.os.SystemClock.elapsedRealtime()
            val env = try {
                decode(c, name)
            } catch (e: Exception) {
                AppLog.log("טקסט", "ניתוח ההקלטה $name נכשל: ${e.javaClass.simpleName}. הטקסט יתקדם לפי אורך ההקלטה בלבד")
                null
            } ?: return null
            synchronized(cache) { cache[k] = env }
            AppLog.log("טקסט", "ההקלטה $name נותחה (%.1f שנ')".format((android.os.SystemClock.elapsedRealtime() - t0) / 1000.0))
            return env
        }
    }

    /** ניתוח מראש ברקע, כדי שהטקסט והדילוג על פסוקים יהיו מוכנים מתחילת ההשמעה. */
    fun prefetch(c: Context, vararg names: String) {
        val app = c.applicationContext
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            for (n in names) if (UserFiles.hasCustom(app, n) || UserFiles.hasBuiltIn(app, n)) get(app, n)
        }.start()
    }

    private fun decode(c: Context, name: String): FloatArray? {
        val ex = MediaExtractor()
        try {
            if (UserFiles.hasCustom(c, name)) {
                ex.setDataSource(UserFiles.file(c, name).absolutePath)
            } else {
                c.assets.openFd(name).use { fd -> ex.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
            }
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var frameSamples = rate * FRAME_MS / 1000 * channels
            val out = ArrayList<Float>(4000)
            var sum = 0.0
            var count = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            try {
                while (!outputDone) {
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!
                            val size = ex.readSampleData(buf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                            frameSamples = rate * FRAME_MS / 1000 * channels
                        }
                        o >= 0 -> {
                            val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            if (isFloat) {
                                val fb = buf.asFloatBuffer()
                                while (fb.hasRemaining()) {
                                    val v = fb.get().toDouble()
                                    sum += v * v
                                    if (++count >= frameSamples) {
                                        out += toDb(sum / count)
                                        sum = 0.0
                                        count = 0
                                    }
                                }
                            } else {
                                val sb = buf.asShortBuffer()
                                while (sb.hasRemaining()) {
                                    val v = sb.get() / 32768.0
                                    sum += v * v
                                    if (++count >= frameSamples) {
                                        out += toDb(sum / count)
                                        sum = 0.0
                                        count = 0
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            } finally {
                codec.stop()
                codec.release()
            }
            return if (out.isEmpty()) null else out.toFloatArray()
        } finally {
            ex.release()
        }
    }

    private fun toDb(meanSquare: Double): Float = (10 * log10(meanSquare + 1e-12)).toFloat()
}
