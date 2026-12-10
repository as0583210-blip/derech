package com.derech.poc

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.min

/** בועה צפה מעל כל האפליקציות, כולל Waze. */
object BubbleOverlay {
    private var current: View? = null
    /** איך הבועה הנוכחית מוצבת, כדי להציג אותה שוב אחרי הסתרה. */
    private var currentParams: WindowManager.LayoutParams? = null
    /** בועת ההשמעה מוסתרת (בהגה): ההשמעה ממשיכה, ואפשר לעצור או להציג אותה שוב בהגה. */
    private var playerHidden = false
    private var animator: ValueAnimator? = null
    private var updater: Runnable? = null
    private val main = Handler(Looper.getMainLooper())

    /** צבעי הבועה. */
    private class Palette(
        val bg: Int,
        val text: Int,
        val button: Int,
        val buttonText: Int,
        val default: Int,
        val defaultText: Int,
        val ring: Int,
        val track: Int,
    )

    // אותם צבעים כמו באפליקציה (Theme.kt): אספלט בלילה, לבן ביום, כפתור ברירת המחדל בכחול של שלט שירות,
    // וטבעת הספירה לאחור בצהוב של סימון נתיבים
    private val DARK = Palette(
        bg = 0xF21F272F.toInt(), text = 0xFFE9EDF0.toInt(),
        button = 0xFF2E3943.toInt(), buttonText = 0xFFE9EDF0.toInt(),
        default = 0xFF1B4E9B.toInt(), defaultText = 0xFFFFFFFF.toInt(),
        ring = 0xFFF0B23A.toInt(), track = 0x55FFFFFF,
    )
    private val LIGHT = Palette(
        bg = 0xF7FFFFFF.toInt(), text = 0xFF1A2530.toInt(),
        button = 0xFFE3E8EC.toInt(), buttonText = 0xFF1A2530.toInt(),
        default = 0xFF1B4E9B.toInt(), defaultText = 0xFFFFFFFF.toInt(),
        ring = 0xFFF0B23A.toInt(), track = 0x55FFFFFF,
    )

    /** בהיר ביום וכהה בלילה (לפי זריחה ושקיעה במיקום האחרון), או לפי מה שנבחר בהגדרות. כמו האפליקציה. */
    private fun palette(c: Context): Palette = if (darkFor(Prefs.settings(c).bubbleTheme)) DARK else LIGHT

    private var rubik: Typeface? = null

    /** הגופן של האפליקציה (Rubik), ואם לא נטען: הגופן המודגש של המערכת. */
    private fun font(c: Context): Typeface =
        rubik ?: (try {
            ResourcesCompat.getFont(c, R.font.rubik_medium)
        } catch (_: Exception) {
            null
        } ?: Typeface.DEFAULT_BOLD).also { rubik = it }

    private fun placement(c: Context, params: WindowManager.LayoutParams, margin: Int) {
        params.gravity = when (Prefs.settings(c).bubblePosition) {
            1 -> Gravity.TOP or Gravity.LEFT
            2 -> Gravity.BOTTOM or Gravity.RIGHT
            3 -> Gravity.BOTTOM or Gravity.LEFT
            else -> Gravity.TOP or Gravity.RIGHT
        }
        params.x = margin
        params.y = margin
    }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        cornerRadius = radius
        setColor(color)
    }

    /** הכפתורים שבבועה הפתוחה, כדי ללחוץ עליהם גם מכפתורי ההגה. */
    private var pressable: Map<String, (String) -> Unit> = emptyMap()

    /**
     * לחיצה על כפתור בבועה הפתוחה בלי לגעת במסך (כפתורי ההגה). source: לרישום בלוג.
     * מחזיר false אם אין כפתור כזה עכשיו.
     */
    fun press(label: String, source: String): Boolean {
        val action = pressable[label] ?: return false
        action(source)
        return true
    }

    /**
     * buttons: כפתורים (ריק = בועת מידע). timeoutMs <= 0: בלי סגירה אוטומטית.
     * defaultButton: הכפתור שייבחר כשהזמן נגמר. סביבו מסתובב קו שמראה כמה זמן נשאר.
     * hint: שורה קטנה מתחת לשאלה (למשל מה עושים כפתורי ההגה).
     */
    fun show(
        context: Context,
        message: String,
        buttons: List<String> = emptyList(),
        timeoutMs: Long = 10_000,
        defaultButton: String? = null,
        onButton: (String) -> Unit = {},
        onTimeout: () -> Unit = {},
        hint: String? = null,
    ) {
        val app = context.applicationContext
        if (!Settings.canDrawOverlays(app)) {
            AppLog.log("בועה", "אין הרשאת הצגה מעל אפליקציות")
            return
        }
        hide(app)
        hideToast(app)
        val requestedAt = SystemClock.elapsedRealtime()
        val metrics = app.resources.displayMetrics
        fun dp(v: Int) = (v * metrics.density).toInt()
        val pal = palette(app)

        val root = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(24), dp(16), dp(24), dp(16))
            background = rounded(pal.bg, dp(24).toFloat())
            elevation = dp(8).toFloat()
        }
        root.addView(TextView(app).apply {
            text = message
            textSize = 26f
            setTextColor(pal.text)
            typeface = font(app)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        if (hint != null && buttons.isNotEmpty()) {
            root.addView(TextView(app).apply {
                text = hint
                textSize = 15f
                setTextColor(pal.text)
                alpha = 0.7f
                typeface = font(app)
                textDirection = View.TEXT_DIRECTION_RTL
                setPadding(0, dp(4), 0, 0)
            })
        }

        var ringButton: CountdownButton? = null
        val actions = HashMap<String, (String) -> Unit>()
        if (buttons.isNotEmpty()) {
            val row = LinearLayout(app).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            buttons.forEach { label ->
                val isDefault = label == defaultButton && timeoutMs > 0
                val button = CountdownButton(app, dp(4).toFloat(), dp(18).toFloat(), pal.ring).apply {
                    text = label
                    textSize = 22f
                    isAllCaps = false
                    setTextColor(if (isDefault) pal.defaultText else pal.buttonText)
                    typeface = font(app)
                    stateListAnimator = null
                    background = rounded(if (isDefault) pal.default else pal.button, dp(18).toFloat())
                }
                val action: (String) -> Unit = { source ->
                    AppLog.log("בועה", "נלחץ$source: $label")
                    hide(app)
                    onButton(label)
                }
                actions[label] = action
                button.setOnClickListener { action("") }
                if (isDefault) ringButton = button
                row.addView(button, LinearLayout.LayoutParams(0, dp(88), 1f).apply {
                    setMargins(dp(6), dp(12), dp(6), 0)
                })
            }
            root.addView(row)
        }

        val width = if (buttons.isNotEmpty()) min(dp(560), (metrics.widthPixels * 0.6).toInt())
        else WindowManager.LayoutParams.WRAP_CONTENT
        if (!attach(app, root, width, dp(24), message, requestedAt)) return
        pressable = actions

        if (timeoutMs > 0) {
            ringButton?.let { b ->
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = timeoutMs
                    interpolator = LinearInterpolator()
                    addUpdateListener { b.progress = it.animatedValue as Float }
                    start()
                }
            }
            main.postDelayed({
                if (current === root) {
                    if (defaultButton != null) AppLog.log("בועה", "לא נלחץ כלום: נבחר \"$defaultButton\"")
                    hide(app)
                    onTimeout()
                }
            }, timeoutMs)
        }
    }

    /** האם בועת ההשמעה מוסתרת עכשיו (ההשמעה ממשיכה). */
    val isPlayerHidden: Boolean get() = playerHidden && current != null

    /**
     * בועה קטנה בזמן ההשמעה: שם, פס התקדמות וכפתור עצירה. לא מסתירה את המפה.
     * progress: מ-0 עד 1, נקרא כמה פעמים בשנייה.
     * text: אם יש, מעל השורה מוצג נוסח התפילה בחלון של כשלוש שורות, נגלל ברצף לפי ההקלטה.
     * הקטע שנקרא עכשיו מודגש, מה שכבר נקרא דהוי. אי אפשר לגלול אותו ביד (כדי שלא יפריע).
     * hint: שורה קטנה מתחת לשם (מה עושים כפתורי ההגה).
     * keepHidden: אם בועת ההשמעה הקודמת הוסתרה (למשל הנוסח, ועכשיו הפסוקים), גם זו נשארת מוסתרת.
     *
     * בלי מגע (כפתורי ההגה, press): "עצור" עוצר גם כשהבועה מוסתרת, ו-WheelMap.HIDE מסתיר או מציג אותה.
     */
    fun showPlayer(
        context: Context,
        title: String,
        progress: () -> Float,
        onStop: () -> Unit,
        text: TextFollower? = null,
        hint: String? = null,
        keepHidden: Boolean = false,
    ) {
        val app = context.applicationContext
        if (!Settings.canDrawOverlays(app)) {
            AppLog.log("בועה", "אין הרשאת הצגה מעל אפליקציות")
            return
        }
        val startHidden = keepHidden && isPlayerHidden
        hide(app)
        hideToast(app)
        val requestedAt = SystemClock.elapsedRealtime()
        val metrics = app.resources.displayMetrics
        fun dp(v: Int) = (v * metrics.density).toInt()
        val pal = palette(app)
        var stopAction: ((String) -> Unit)? = null

        val row = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        val texts = LinearLayout(app).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(app).apply {
            this.text = title
            textSize = 20f
            setTextColor(pal.text)
            typeface = font(app)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        if (hint != null) {
            texts.addView(TextView(app).apply {
                this.text = hint
                textSize = 14f
                setTextColor(pal.text)
                alpha = 0.7f
                typeface = font(app)
                textDirection = View.TEXT_DIRECTION_RTL
                setPadding(0, dp(2), 0, 0)
            })
        }
        val bar = ProgressBar(app, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 1000
            progressTintList = ColorStateList.valueOf(if (pal === LIGHT) pal.default else pal.ring)
            progressBackgroundTintList = ColorStateList.valueOf(pal.track)
        }
        texts.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).apply {
            topMargin = dp(8)
        })
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Button(app).apply {
            this.text = "עצור"
            textSize = 20f
            isAllCaps = false
            setTextColor(pal.buttonText)
            typeface = font(app)
            stateListAnimator = null
            background = rounded(pal.button, dp(16).toFloat())
        }.also { button ->
            val action: (String) -> Unit = { source ->
                AppLog.log("בועה", "נלחץ$source: עצור")
                hide(app)
                onStop()
            }
            button.setOnClickListener { action("") }
            stopAction = action
        }, LinearLayout.LayoutParams(dp(110), dp(64)).apply { marginStart = dp(14) })

        val root = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(10), dp(12), dp(10))
            background = rounded(pal.bg, dp(20).toFloat())
            elevation = dp(8).toFloat()
        }
        val prompter = text?.let { Prompter(app, it, pal, ::dp) }
        prompter?.let {
            root.addView(it.scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, it.viewport).apply {
                bottomMargin = dp(8)
            })
        }
        root.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val width = if (prompter != null) min(dp(560), (metrics.widthPixels * 0.5).toInt())
        else min(dp(440), (metrics.widthPixels * 0.45).toInt())
        if (!attach(app, root, width, dp(20), title, requestedAt, addNow = !startHidden)) return
        playerHidden = startHidden
        val actions = HashMap<String, (String) -> Unit>()
        stopAction?.let { actions["עצור"] = it }
        actions[WheelMap.HIDE] = { source -> setPlayerHidden(app, root, !playerHidden, source) }
        pressable = actions

        // עם טקסט: עדכון 25 פעמים בשנייה, כדי שהגלילה תהיה רציפה
        val period = if (prompter != null) 40L else 300L
        val tick = object : Runnable {
            override fun run() {
                if (current !== root) return
                if (!playerHidden) {
                    bar.progress = (progress() * 1000).toInt()
                    prompter?.update()
                }
                main.postDelayed(this, period)
            }
        }
        updater = tick
        main.post(tick)
    }

    /** חלון הטקסט שנגלל: כשלוש שורות, עם קצוות דהויים למעלה ולמטה. */
    private class Prompter(app: Context, private val follower: TextFollower, pal: Palette, dp: (Int) -> Int) {
        val viewport = dp(112)
        private val anchor = (viewport * 0.28).toInt()
        private val views = ArrayList<TextView>()
        private val column = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            // ריווח בתחילה ובסוף, כדי שגם השורה הראשונה והאחרונה יגיעו למקום הקריאה
            setPadding(0, anchor, 0, viewport)
        }
        val scroll = android.widget.ScrollView(app).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(26))
            overScrollMode = View.OVER_SCROLL_NEVER
            setOnTouchListener { _, _ -> true } // לא נגלל ביד
            addView(column)
        }
        private var highlighted = Int.MIN_VALUE

        init {
            follower.phrases.forEach { p ->
                val tv = TextView(app).apply {
                    this.text = p.text
                    textSize = if (p.note) 17f else 21f
                    setTextColor(pal.text)
                    typeface = font(app)
                    textDirection = View.TEXT_DIRECTION_RTL
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    setLineSpacing(0f, 1.25f) // מקום לניקוד
                    alpha = if (p.note) NOTE_ALPHA else NEXT_ALPHA
                    setPadding(0, dp(1), 0, dp(3))
                }
                views += tv
                column.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
        }

        /** הגובה (בתוך הטקסט) של תחילת קטע k. k = מספר הקטעים: סוף הטקסט. */
        private fun top(k: Int): Float = when {
            views.isEmpty() -> 0f
            k < views.size -> views[k].top.toFloat()
            else -> views.last().bottom.toFloat()
        }

        fun update() {
            if (views.isEmpty() || column.height == 0) return
            val pos = follower.position()
            val k = pos.toInt().coerceIn(0, views.size)
            val frac = (pos - k).toFloat()
            val y = top(k) + frac * (top((k + 1).coerceAtMost(views.size)) - top(k))
            scroll.scrollTo(0, (y - anchor).toInt().coerceAtLeast(0))

            val cur = follower.current()
            if (cur != highlighted) {
                highlighted = cur
                views.forEachIndexed { i, tv ->
                    val target = when {
                        i == cur -> 1f
                        cur >= 0 && i < cur -> PAST_ALPHA
                        follower.phrases[i].note -> NOTE_ALPHA
                        else -> NEXT_ALPHA
                    }
                    tv.animate().alpha(target).setDuration(250).start()
                }
            }
        }

        companion object {
            const val PAST_ALPHA = 0.32f
            const val NEXT_ALPHA = 0.62f
            const val NOTE_ALPHA = 0.45f
        }
    }

    /** מסתיר את בועת ההשמעה (ההשמעה ממשיכה) או מציג אותה שוב. source: לרישום בלוג (" בהגה"). */
    private fun setPlayerHidden(app: Context, root: View, hidden: Boolean, source: String) {
        if (current !== root || playerHidden == hidden) return
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            if (hidden) wm.removeView(root) else wm.addView(root, currentParams)
        } catch (e: Exception) {
            AppLog.log("בועה", (if (hidden) "הסתרה" else "הצגה") + " נכשלה: ${e.message}")
            return
        }
        playerHidden = hidden
        AppLog.log("בועה", if (hidden) "הוסתרה$source. ההשמעה ממשיכה" else "הוצגה שוב$source")
    }

    /** addNow=false: הבועה מוכנה אבל לא מוצגת (בועת השמעה שממשיכה מוסתרת). */
    private fun attach(
        app: Context,
        root: View,
        width: Int,
        margin: Int,
        what: String,
        requestedAt: Long,
        addNow: Boolean = true,
    ): Boolean {
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )
        placement(app, params, margin)
        currentParams = params
        if (!addNow) {
            current = root
            AppLog.log("בועה", "נשארת מוסתרת: $what")
            return true
        }
        try {
            wm.addView(root, params)
        } catch (e: Exception) {
            AppLog.log("בועה", "הצגה נכשלה: ${e.message}")
            return false
        }
        current = root
        root.post { AppLog.log("בועה", "הוצגה תוך ${SystemClock.elapsedRealtime() - requestedAt} מ\"ש: $what") }
        return true
    }

    private var toastView: View? = null
    private var toastRemover: Runnable? = null

    /**
     * בועונת קטנה שמופיעה לכמה שניות ונעלמת לבד. לא נוגעים בה (לחיצות עוברות דרכה)
     * ולא מוצגת אם כבר פתוחה בועה אחרת.
     */
    fun showToast(context: Context, message: String, durationMs: Long = 3_000) {
        val app = context.applicationContext
        if (!Settings.canDrawOverlays(app)) return
        if (current != null) return
        hideToast(app)
        val metrics = app.resources.displayMetrics
        fun dp(v: Int) = (v * metrics.density).toInt()
        val pal = palette(app)

        val view = TextView(app).apply {
            text = message
            textSize = 16f
            setTextColor(pal.text)
            typeface = font(app)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = rounded(pal.bg, dp(18).toFloat())
            elevation = dp(4).toFloat()
            alpha = 0f
        }
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        )
        placement(app, params, dp(16))
        try {
            wm.addView(view, params)
        } catch (e: Exception) {
            AppLog.log("בועה", "הצגת בועונת נכשלה: ${e.message}")
            return
        }
        toastView = view
        view.animate().alpha(1f).setDuration(250).start()
        val remover = Runnable {
            if (toastView === view) view.animate().alpha(0f).setDuration(300).withEndAction { hideToast(app) }.start()
        }
        toastRemover = remover
        main.postDelayed(remover, durationMs)
    }

    private fun hideToast(context: Context) {
        toastRemover?.let { main.removeCallbacks(it) }
        toastRemover = null
        val view = toastView ?: return
        toastView = null
        try {
            (context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(view)
        } catch (_: Exception) {
        }
    }

    fun hide(context: Context) {
        animator?.cancel()
        animator = null
        updater?.let { main.removeCallbacks(it) }
        updater = null
        pressable = emptyMap()
        val wasHidden = playerHidden
        playerHidden = false
        currentParams = null
        val view = current ?: return
        current = null
        if (wasHidden) return // כבר לא מוצגת
        try {
            (context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(view)
        } catch (_: Exception) {
        }
    }

    /** כפתור שמצייר סביבו קו שמתמלא עם הזמן (progress מ-0 עד 1), כמו ב-Waze. */
    private class CountdownButton(context: Context, private val stroke: Float, private val radius: Float, ringColor: Int) :
        Button(context) {
        var progress = 0f
            set(value) {
                field = value
                invalidate()
            }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            color = ringColor
        }
        private val outline = Path()
        private val segment = Path()
        private val measure = PathMeasure()

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val inset = stroke / 2
            outline.reset()
            // מתחיל באמצע הקצה העליון ומתקדם עם כיוון השעון
            val r = RectF(inset, inset, w - inset, h - inset)
            val rr = radius - inset
            outline.moveTo(r.centerX(), r.top)
            outline.lineTo(r.right - rr, r.top)
            outline.arcTo(RectF(r.right - 2 * rr, r.top, r.right, r.top + 2 * rr), 270f, 90f)
            outline.lineTo(r.right, r.bottom - rr)
            outline.arcTo(RectF(r.right - 2 * rr, r.bottom - 2 * rr, r.right, r.bottom), 0f, 90f)
            outline.lineTo(r.left + rr, r.bottom)
            outline.arcTo(RectF(r.left, r.bottom - 2 * rr, r.left + 2 * rr, r.bottom), 90f, 90f)
            outline.lineTo(r.left, r.top + rr)
            outline.arcTo(RectF(r.left, r.top, r.left + 2 * rr, r.top + 2 * rr), 180f, 90f)
            outline.lineTo(r.centerX(), r.top)
            measure.setPath(outline, false)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (progress <= 0f) return
            segment.reset()
            measure.getSegment(0f, measure.length * progress, segment, true)
            canvas.drawPath(segment, paint)
        }
    }
}
