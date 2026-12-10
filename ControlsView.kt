package com.trafficai.lpr.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.trafficai.lpr.R

/**
 * Small control strip: REC / STOP / SAVE and a tiny arrow that hides the strip.
 * All transitions are smoothly animated.
 */
class ControlsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onStart: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onSave: (() -> Unit)? = null
    var onZoomOut: (() -> Unit)? = null
    var onZoomIn: (() -> Unit)? = null
    var onLang: (() -> Unit)? = null
    var onQuality: ((View) -> Unit)? = null
    var onGps: (() -> Unit)? = null
    var onCountry: (() -> Unit)? = null
    var onPlates: (() -> Unit)? = null
    var onHiddenChanged: ((Boolean) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val pill = LinearLayout(context)
    private val zoomPill = LinearLayout(context)
    private val row = LinearLayout(context)
    private val btnRec = button(context.getString(R.string.btn_rec), 0xFFFF3B30.toInt())
    private val btnStop = button(context.getString(R.string.btn_stop), 0xFFFFFFFF.toInt())
    private val btnSave = button(context.getString(R.string.btn_save), 0xFF34C759.toInt())
    private val btnZoomOut = button("\u2212", 0xFFFFFFFF.toInt())
    private val btnZoomIn = button("+", 0xFFFFFFFF.toInt())
    private val btnLang = button(com.trafficai.lpr.util.LocaleHelper.current(context).uppercase(java.util.Locale.ROOT), 0xFF7FE7FF.toInt())
    private val btnQuality = button("1080p\n30", 0xE6FFFFFF.toInt()).apply { fit(8f, 2) }
    private val btnGps = button(context.getString(R.string.btn_gps), 0xE6FFFFFF.toInt())
    private val btnCountry = button("--", 0xE6FFFFFF.toInt())
    private val btnPlates = button(context.getString(R.string.btn_plates), 0xE6FFFFFF.toInt()).apply { fit(8f) }
    private val zoomLabel = TextView(context)
    private val toggle = TextView(context)

    private var hidden = false
    private var pulse: ObjectAnimator? = null

    init {
        setWillNotDraw(true)
        contentDescription = context.getString(R.string.a11y_controls)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        pill.orientation = LinearLayout.HORIZONTAL
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.setPadding(dp(4), dp(4), dp(4), dp(4))
        pill.background = rounded(0xCC0A0A0A.toInt(), dp(20).toFloat(), 0x55FFFFFF)

        btnRec.setOnClickListener { if (!hidden) onStart?.invoke() }
        btnStop.setOnClickListener { if (!hidden) onStop?.invoke() }
        btnSave.setOnClickListener { if (!hidden) onSave?.invoke() }
        btnZoomOut.setOnClickListener { if (!hidden) onZoomOut?.invoke() }
        btnZoomIn.setOnClickListener { if (!hidden) onZoomIn?.invoke() }
        btnLang.setOnClickListener { if (!hidden) onLang?.invoke() }
        btnQuality.setOnClickListener { if (!hidden) onQuality?.invoke(it) }
        btnQuality.contentDescription = context.getString(R.string.a11y_quality)
        btnGps.setOnClickListener { if (!hidden) onGps?.invoke() }
        btnCountry.setOnClickListener { if (!hidden) onCountry?.invoke() }
        btnPlates.setOnClickListener { if (!hidden) onPlates?.invoke() }
        btnPlates.contentDescription = context.getString(R.string.a11y_plates)
        btnRec.contentDescription = context.getString(R.string.a11y_record_start)
        btnStop.contentDescription = context.getString(R.string.a11y_record_stop)
        btnSave.contentDescription = context.getString(R.string.a11y_save_video)
        btnZoomOut.contentDescription = context.getString(R.string.a11y_zoom_out)
        btnZoomIn.contentDescription = context.getString(R.string.a11y_zoom_in)
        btnLang.contentDescription = context.getString(R.string.a11y_language)

        pill.addView(btnRec, lp(dp(52), dp(48), dp(2)))
        pill.addView(btnStop, lp(dp(52), dp(48), dp(2)))
        pill.addView(btnSave, lp(dp(52), dp(48), dp(2)))
        pill.addView(btnLang, lp(dp(48), dp(48), dp(2)))

        zoomLabel.text = "1.0x"
        zoomLabel.gravity = Gravity.CENTER
        zoomLabel.setTextColor(0xE6FFFFFF.toInt())
        zoomLabel.fit(9.5f)
        zoomLabel.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        zoomLabel.contentDescription = context.getString(R.string.a11y_zoom_level, zoomLabel.text)
        zoomLabel.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        zoomPill.orientation = LinearLayout.HORIZONTAL
        zoomPill.gravity = Gravity.CENTER_VERTICAL
        zoomPill.setPadding(dp(4), dp(4), dp(4), dp(4))
        zoomPill.background = rounded(0xCC0A0A0A.toInt(), dp(20).toFloat(), 0x55FFFFFF)
        zoomPill.addView(btnZoomOut, lp(dp(48), dp(48), dp(2)))
        zoomPill.addView(zoomLabel, lp(dp(46), dp(48), 0))
        zoomPill.addView(btnZoomIn, lp(dp(48), dp(48), dp(2)))

        toggle.text = "\u25BE"
        toggle.gravity = Gravity.CENTER
        toggle.setTextColor(0xE6FFFFFF.toInt())
        toggle.textSize = 16f
        toggle.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        toggle.background = rounded(0xCC0A0A0A.toInt(), dp(15).toFloat(), 0x55FFFFFF)
        toggle.contentDescription = context.getString(R.string.a11y_hide_controls)
        toggle.isClickable = true
        toggle.isFocusable = true
        toggle.setOnClickListener { toggleHidden() }

        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(zoomPill, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).also { it.marginEnd = dp(6) })
        row.addView(pill, lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 0))

        val rowLp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        rowLp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        rowLp.bottomMargin = dp(52)
        addView(row, rowLp)

        // The hide arrow is independent of the strip, just above it on the right;
        // in portrait it stays reachable like in landscape and does not overlap the TR button.
        val toggleLp = LayoutParams(dp(40), dp(40))
        toggleLp.gravity = Gravity.BOTTOM or Gravity.END
        toggleLp.bottomMargin = dp(114)
        toggleLp.marginEnd = dp(10)
        addView(toggle, toggleLp)

        // Quality/FPS picker: a small button at the top right, just below the top bar.
        btnQuality.background = rounded(0xB30A0A0A.toInt(), dp(12).toFloat(), 0x55FFFFFF)
        val qLp = LayoutParams(dp(50), dp(38))
        qLp.gravity = Gravity.TOP or Gravity.END
        qLp.topMargin = dp(74)
        qLp.marginEnd = dp(10)
        addView(btnQuality, qLp)

        // GPS (own speed) toggle: left of the quality button (below it, it covered the recent-reads panel in landscape).
        val gLp = LayoutParams(dp(50), dp(38))
        gLp.gravity = Gravity.TOP or Gravity.END
        gLp.topMargin = dp(74)
        gLp.marginEnd = dp(66)
        addView(btnGps, gLp)
        setGps(false)

        // Country (plate rules): left of the GPS button; picked from the location, can be changed by hand.
        btnCountry.background = rounded(0xB30A0A0A.toInt(), dp(12).toFloat(), 0x55FFFFFF)
        val cLp = LayoutParams(dp(50), dp(38))
        cLp.gravity = Gravity.TOP or Gravity.END
        cLp.topMargin = dp(74)
        cLp.marginEnd = dp(122)
        addView(btnCountry, cLp)

        // Saved plates (time, photo, where they are kept): left of the country button.
        btnPlates.background = rounded(0xB30A0A0A.toInt(), dp(12).toFloat(), 0x55FFFFFF)
        val pLp = LayoutParams(dp(50), dp(38))
        pLp.gravity = Gravity.TOP or Gravity.END
        pLp.topMargin = dp(74)
        pLp.marginEnd = dp(178)
        addView(btnPlates, pLp)

        setRecording(false)
        setSaveReady(false)
    }

    private fun lp(w: Int, h: Int, margin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h).also {
            it.marginStart = margin
            it.marginEnd = margin
        }

    private fun button(label: String, accent: Int): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        fit(9.5f, label.lines().size)
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        setTextColor(accent)
        background = rounded(0x1AFFFFFF, dp(16).toFloat(), accent and 0x66FFFFFF)
        isClickable = true
        isFocusable = true
        setOnFocusChangeListener { view, hasFocus ->
            (view.background as? GradientDrawable)?.setStroke(
                dp(if (hasFocus) 3 else 1),
                if (hasFocus) 0xFFFFFFFF.toInt() else accent and 0x66FFFFFF
            )
        }
    }

    /**
     * The buttons have a fixed size: with the largest system font the label used to wrap ("KAYI/T").
     * Now it follows the font size but shrinks to fit on its line(s).
     */
    private fun TextView.fit(maxSp: Float, lines: Int = 1) {
        maxLines = lines
        val px = { sp: Float -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics).toInt() }
        setAutoSizeTextTypeUniformWithConfiguration(px(5f), maxOf(px(5f) + 1, px(maxSp)), 1, TypedValue.COMPLEX_UNIT_PX)
    }

    private fun rounded(color: Int, radius: Float, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(color)
            setStroke(dp(1), strokeColor)
        }

    private fun dp(v: Int): Int = (v * d).toInt()

    fun setRecording(rec: Boolean) {
        btnRec.alpha = if (rec) 0.35f else 1f
        btnStop.alpha = if (rec) 1f else 0.35f
        btnRec.isEnabled = !rec
        btnStop.isEnabled = rec
        btnQuality.isEnabled = !rec
        btnQuality.alpha = if (rec) 0.35f else 1f
        if (rec) startPulse() else stopPulse()
    }

    fun setSaveReady(enabled: Boolean) {
        btnSave.alpha = if (enabled) 1f else 0.35f
        btnSave.isEnabled = enabled
    }

    private fun startPulse() {
        if (pulse != null || !ValueAnimator.areAnimatorsEnabled()) return
        pulse = ObjectAnimator.ofPropertyValuesHolder(
            btnRec,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.10f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.10f)
        ).apply {
            duration = 620
            repeatMode = ObjectAnimator.REVERSE
            repeatCount = ObjectAnimator.INFINITE
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        btnRec.scaleX = 1f
        btnRec.scaleY = 1f
    }

    fun flashSaved() {
        btnSave.animate().scaleX(1.22f).scaleY(1.22f).setDuration(120)
            .withEndAction {
                btnSave.animate().scaleX(1f).scaleY(1f).setDuration(180)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
    }

    /** Quality cannot be changed while recording. */
    fun setQuality(text: String) {
        btnQuality.text = text
    }

    /** GPS button: green when on. */
    fun setGps(on: Boolean) {
        val accent = if (on) 0xFF34C759.toInt() else 0xE6FFFFFF.toInt()
        btnGps.setTextColor(accent)
        btnGps.background = rounded(if (on) 0x3334C759 else 0xB30A0A0A.toInt(), dp(12).toFloat(), if (on) accent else 0x55FFFFFF)
        btnGps.contentDescription = context.getString(if (on) R.string.a11y_gps_on else R.string.a11y_gps_off)
    }

    /** Country button: the code in use; cyan when picked by hand (not from the location). */
    fun setCountry(code: String?, manual: Boolean) {
        btnCountry.text = code ?: "--"
        btnCountry.setTextColor(if (manual) 0xFF7FE7FF.toInt() else 0xE6FFFFFF.toInt())
        btnCountry.contentDescription = context.getString(R.string.a11y_country, code ?: "--")
    }

    fun setZoom(text: String) {
        zoomLabel.text = text
        zoomLabel.contentDescription = context.getString(R.string.a11y_zoom_level, text)
    }

    private fun toggleHidden() {
        hidden = !hidden
        btnQuality.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        btnGps.visibility = btnQuality.visibility
        btnCountry.visibility = btnQuality.visibility
        btnPlates.visibility = btnQuality.visibility
        onHiddenChanged?.invoke(hidden)
        if (hidden) {
            toggle.contentDescription = context.getString(R.string.a11y_show_controls)
            pill.animate().alpha(0f).translationY(dp(26).toFloat()).scaleX(0.82f).scaleY(0.82f)
                .setDuration(if (ValueAnimator.areAnimatorsEnabled()) 200 else 0)
                .withEndAction { pill.visibility = View.INVISIBLE }.start()
            zoomPill.animate().alpha(0f).translationY(dp(26).toFloat()).scaleX(0.82f).scaleY(0.82f)
                .setDuration(if (ValueAnimator.areAnimatorsEnabled()) 200 else 0)
                .withEndAction { zoomPill.visibility = View.INVISIBLE }.start()
            toggle.text = "\u25B4"
        } else {
            toggle.contentDescription = context.getString(R.string.a11y_hide_controls)
            pill.visibility = View.VISIBLE
            pill.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(if (ValueAnimator.areAnimatorsEnabled()) 240 else 0)
                .setInterpolator(OvershootInterpolator()).start()
            zoomPill.visibility = View.VISIBLE
            zoomPill.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(if (ValueAnimator.areAnimatorsEnabled()) 240 else 0)
                .setInterpolator(OvershootInterpolator()).start()
            toggle.text = "\u25BE"
        }
        toggle.animate().rotationBy(180f)
            .setDuration(if (ValueAnimator.areAnimatorsEnabled()) 240 else 0).start()
    }
}
