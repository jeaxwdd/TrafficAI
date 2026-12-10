package com.trafficai.lpr.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.trafficai.lpr.track.Track

/**
 * Draws the HUD over the preview. Boxes are mapped from the analysis frame to
 * screen coordinates with center-crop; HUD text stays in screen space,
 * so it is readable on every device.
 */
class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val renderer = HudRenderer(context)

    @Volatile var tracks: List<Track> = emptyList()
    @Volatile var objects: List<Track> = emptyList()
    @Volatile var stats: HudStats = HudStats()
    @Volatile var recording: Boolean = false
    @Volatile var elapsedMs: Long = 0L
    @Volatile var frameW: Int = 0
    @Volatile var frameH: Int = 0
    @Volatile var controlsHidden: Boolean = false

    fun submit(t: List<Track>, o: List<Track>, s: HudStats, rec: Boolean, elapsed: Long, fw: Int, fh: Int) {
        tracks = t
        objects = o
        stats = s
        recording = rec
        elapsedMs = elapsed
        frameW = fw
        frameH = fh
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        runCatching { drawHud(canvas) }
    }

    private fun drawHud(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val fw = frameW
        val fh = frameH
        if (fw <= 0 || fh <= 0) {
            renderer.draw(
                canvas, w, h, emptyList(), stats, recording, elapsedMs,
                showHost = !controlsHidden
            )
            return
        }
        val scale = maxOf(w / fw, h / fh)
        val ox = (w - fw * scale) / 2f
        val oy = (h - fh * scale) / 2f
        renderer.draw(
            canvas, w, h, tracks, stats, recording, elapsedMs,
            { r ->
                RectF(ox + r.left * scale, oy + r.top * scale, ox + r.right * scale, oy + r.bottom * scale)
            },
            showHost = !controlsHidden,
            objects = objects
        )
    }
}
