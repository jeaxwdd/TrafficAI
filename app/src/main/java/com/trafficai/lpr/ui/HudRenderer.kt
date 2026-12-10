package com.trafficai.lpr.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Path
import android.graphics.Typeface
import com.trafficai.lpr.R
import com.trafficai.lpr.track.Track
import com.trafficai.lpr.util.Framing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HudStats(
    val vehicles: Int = 0,
    val moving: Int = 0,
    val plates: Int = 0,
    val fps: Int = 0,
    val capacity: Int = 1,
    val hostConf: Float = 0f,
    val zoom: Float = 1f,
    /** A close pedestrian in our path: warning banner on screen. */
    val pedWarning: Boolean = false,
    /** The vehicle ahead is approaching fast (short time to collision). */
    val fcwWarning: Boolean = false,
    /** A close animal in our path. */
    val animalWarning: Boolean = false,
    /** Own speed from GPS in km/h: -1 = GPS off, NaN = waiting for a fix. */
    val gpsKmh: Float = -1f,
    /** No GPS fix (tunnel): [gpsKmh] is estimated from the last fix. */
    val gpsEstimated: Boolean = false,
    /** Speeds in mph (country from the location). */
    val mph: Boolean = false,
    /** Following too close to the vehicle ahead (time gap under 2 s). */
    val headwayWarning: Boolean = false,
    /** Time gap to the vehicle ahead in seconds; NaN without GPS or a vehicle ahead. */
    val headwayS: Float = Float.NaN
)

/**
 * Draws the same HUD on both the live preview and the recorded video.
 * Coordinates are always in "frame pixels".
 */
class HudRenderer(context: Context) {

    private val d = context.resources.displayMetrics.density
    private val res = context.resources

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    }
    private val txtBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    private val labelSemi = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = runCatching { Typeface.createFromAsset(context.assets, "fonts/ChakraPetch-SemiBold.ttf") }.getOrDefault(Typeface.MONOSPACE)
    }
    private val labelBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = runCatching { Typeface.createFromAsset(context.assets, "fonts/ChakraPetch-Bold.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD)
    }
    private val tag = Path()
    private val cyan = 0xFF40F0FF.toInt()
    private val amber = 0xFFFFB628.toInt()
    private val idCol = 0xDB40F0FF.toInt()
    private val distCol = 0xDBB4DCE6.toInt()

    private val white = Color.WHITE
    private val dim = 0xB3FFFFFF.toInt()
    private val red = 0xFFFF3B30.toInt()
    private val green = 0xFF34C759.toInt()
    private val panel = 0xB3000000.toInt()
    private val panelSoft = 0x8C000000.toInt()

    private val clock = SimpleDateFormat("yyyy-MM-dd  HH:mm:ss.SS", Locale.US)

    /**
     * Height taken by the bottom control strip: dp(52) bottom gap +
     * dp(56) strip + dp(8) margin. The HUD's bottom blocks stay above this area.
     */
    private val bottomInset = 116f * d

    fun draw(
        canvas: Canvas,
        w: Float,
        h: Float,
        tracks: List<Track>,
        stats: HudStats,
        recording: Boolean,
        elapsedMs: Long,
        map: (RectF) -> RectF = { it },
        showHost: Boolean = true,
        objects: List<Track> = emptyList()
    ) {
        drawTopBar(canvas, w, h, stats, recording)
        speedMph = stats.mph
        drawSpeed(canvas, w, h, stats.gpsKmh, stats.gpsEstimated)
        for (o in objects) drawObject(canvas, w, h, o, map)
        placedLabels.clear()
        for (t in tracks.sortedByDescending { it.area }) drawTrack(canvas, w, h, t, map)
        when {
            stats.fcwWarning -> drawWarning(canvas, w, h, R.string.hud_fcw_warning)
            stats.pedWarning -> drawWarning(canvas, w, h, R.string.hud_ped_warning)
            stats.animalWarning -> drawWarning(canvas, w, h, R.string.hud_animal_warning)
            stats.headwayWarning -> drawWarning(canvas, w, h, res.getString(R.string.hud_headway_warning, stats.headwayS))
        }
        if (showHost) {
            drawHostPanel(canvas, w, h, stats)
            drawRecentReads(canvas, w, h, tracks)
        }
        drawBottomLine(canvas, w, h, stats, elapsedMs)
    }

    /**
     * Text/panel sizes follow the long side (L) and short side (S): in portrait
     * L = h, S = w, so the portrait look is unchanged; measuring by h in landscape
     * left the text unreadably small.
     */
    private fun longSide(w: Float, h: Float) = maxOf(w, h)
    private fun shortSide(w: Float, h: Float) = minOf(w, h)

    private fun drawTopBar(canvas: Canvas, w: Float, h: Float, s: HudStats, recording: Boolean) {
        val L = longSide(w, h)
        if (w > h) {
            // In landscape a bar covers too much of the image: transparent background, white text
            // with a shadow (black text was unreadable in dark scenes).
            val y1 = h * 0.065f
            val y2 = y1 + L * 0.0135f
            shadowOn()
            txtBold.color = white
            txtBold.textSize = L * 0.0105f
            txtBold.textAlign = Paint.Align.LEFT
            canvas.drawText(res.getString(R.string.hud_unit), w * 0.018f, y1, txtBold)
            txt.color = white
            txt.textSize = L * 0.0085f
            txt.textAlign = Paint.Align.LEFT
            canvas.drawText(clock.format(Date()), w * 0.018f, y2, txt)
            txtBold.textAlign = Paint.Align.RIGHT
            txtBold.color = if (recording) red else white
            canvas.drawText(
                res.getString(if (recording) R.string.hud_rec_live else R.string.hud_rec_idle),
                w * 0.982f, y1, txtBold
            )
            txt.textAlign = Paint.Align.RIGHT
            canvas.drawText(res.getString(R.string.hud_counts, s.vehicles, s.moving, s.plates), w * 0.982f, y2, txt)
            txt.textAlign = Paint.Align.LEFT
            txtBold.textAlign = Paint.Align.LEFT
            shadowOff()
            return
        }
        val barH = h * 0.072f
        fill.color = panel
        canvas.drawRect(0f, 0f, w, barH, fill)
        fill.color = red
        canvas.drawRect(0f, barH - 1.2f * d, w, barH, fill)

        txtBold.color = white
        txtBold.textSize = h * 0.0165f
        canvas.drawText(res.getString(R.string.hud_unit), w * 0.022f, barH * 0.44f, txtBold)

        txt.color = dim
        txt.textSize = h * 0.0122f
        canvas.drawText(clock.format(Date()), w * 0.022f, barH * 0.80f, txt)

        txtBold.textAlign = Paint.Align.RIGHT
        txtBold.color = if (recording) red else dim
        txtBold.textSize = h * 0.0165f
        canvas.drawText(
            res.getString(if (recording) R.string.hud_rec_live else R.string.hud_rec_idle),
            w * 0.978f, barH * 0.44f, txtBold
        )

        txt.textAlign = Paint.Align.RIGHT
        txt.color = dim
        txt.textSize = h * 0.0122f
        canvas.drawText(
            res.getString(R.string.hud_counts, s.vehicles, s.moving, s.plates),
            w * 0.978f, barH * 0.80f, txt
        )
        txt.textAlign = Paint.Align.LEFT
        txtBold.textAlign = Paint.Align.LEFT
    }

    /** GPS speed at the top left, under the top bar (also burned into the video). */
    /** Speeds in mph for this frame (set from the stats in draw). */
    private var speedMph = false
    private fun speedText(kmh: Float) = Math.round(if (speedMph) kmh / 1.609344f else kmh)
    private fun unit() = res.getString(if (speedMph) R.string.hud_mph else R.string.hud_kmh)

    private fun drawSpeed(canvas: Canvas, w: Float, h: Float, kmh: Float, estimated: Boolean) {
        if (kmh < 0f) return
        val L = longSide(w, h)
        val top = if (w > h) h * 0.065f + L * 0.0135f + L * 0.012f else h * 0.072f + L * 0.008f
        val x = w * 0.022f
        shadowOn()
        if (kmh.isNaN()) {
            txtBold.color = dim
            txtBold.textSize = L * 0.012f
            canvas.drawText(res.getString(R.string.hud_gps_wait), x, top + L * 0.014f, txtBold)
        } else {
            // Tunnel: estimated speed, dimmed with "~" and a "no GPS" note under it.
            txtBold.color = if (estimated) dim else white
            txtBold.textSize = L * 0.034f
            val num = (if (estimated) "~" else "") + speedText(kmh)
            canvas.drawText(num, x, top + L * 0.030f, txtBold)
            val nx = x + txtBold.measureText(num) + L * 0.006f
            txt.color = dim
            txt.textSize = L * 0.011f
            canvas.drawText(unit(), nx, top + L * 0.030f, txt)
            if (estimated) canvas.drawText(res.getString(R.string.hud_gps_lost), x, top + L * 0.046f, txt)
        }
        shadowOff()
    }

    private fun drawTrack(canvas: Canvas, w: Float, h: Float, t: Track, map: (RectF) -> RectF) {
        // A very close vehicle's box went off screen: it is clipped to the visible area
        // (corners and label always stay on screen).
        val b = RectF(map(t.box))
        val m = 3f * d
        val topLimit = if (w > h) m else h * 0.075f
        val bottomLimit = h - m
        if (!b.intersect(m, topLimit, w - m, bottomLimit)) return
        if (b.width() < 10f * d || b.height() < 10f * d) return

        // Vehicle: white corners only (clean in crowds); red when approaching.
        corners(canvas, b, minOf(b.width(), b.height()) * 0.20f, if (t.danger) red else white, 2f * d)

        // The label is INSIDE the box, top left, without a background (with vehicles side by side it is
        // always clear which text belongs to which box): #id (cyan), plate (white, glowing), distance.
        val s = Framing.labelTextSize(b.width(), d) * 0.98f
        val small = s * 0.82f
        val gap = s * 0.55f
        val pad = 4f * d
        val parts = ArrayList<Triple<String, Float, Int>>(3) // text, size, color
        parts.add(Triple(res.getString(R.string.hud_veh, t.id), small, idCol))
        t.plate?.let { parts.add(Triple(it, s, white)) }
        if (t.distanceM > 0.5f) parts.add(Triple(res.getString(R.string.hud_distance, t.distanceM.toInt()), small, distCol))
        fun width(): Float = parts.sumOf { (txt, px, _) -> labelPaint(px, txt == t.plate).measureText(txt).toDouble() }.toFloat() + gap * (parts.size - 1)
        while (parts.size > 1 && width() > b.width() - pad * 2) parts.removeAt(parts.size - 1)
        val tw = width()
        if (tw > b.width() - pad * 2 || b.height() < s * 2.5f) return
        val lx = b.left + pad
        val ly = b.top + pad + s
        val r = RectF(lx, ly - s, lx + tw, ly + 2f * d)
        if (placedLabels.any { RectF.intersects(it, r) }) return
        placedLabels.add(r)
        var x = lx
        for ((txt, px, col) in parts) {
            val plate = txt == t.plate
            val p = labelPaint(px, plate)
            p.color = col
            if (plate) p.setShadowLayer(6f * d, 0f, 0f, 0x9940F0FF.toInt()) else p.setShadowLayer(3f * d, 0f, 0f, 0xB3000000.toInt())
            canvas.drawText(txt, x, ly, p)
            x += p.measureText(txt) + gap
        }
        // 2nd line: MOVING (cyan) / STOPPED (amber) tag with a clipped corner; none until the track has enough history.
        if (t.motionKnown && b.height() > s * 4.2f) {
            val ts = s * 0.78f
            val col = if (t.moving) cyan else amber
            var state = res.getString(if (t.moving) R.string.hud_moving else R.string.hud_stopped)
            // GPS: its own speed, rounded to 5 km/h (the distance estimate is only ~±25%).
            if (t.moving && !t.speedMs.isNaN()) state += "  ~" + Math.round(speedText(t.speedMs * 3.6f) / 5f) * 5 + " " + unit()
            val p = labelPaint(ts, false)
            val y = ly + ts * 0.45f
            val th = ts * 1.35f
            val tp = ts * 0.45f
            val dot = ts * 0.3f
            val cut = ts * 0.35f
            val tw2 = tp + dot * 2 + ts * 0.4f + p.measureText(state) + tp
            tag.reset()
            tag.moveTo(lx + cut, y); tag.lineTo(lx + tw2, y); tag.lineTo(lx + tw2, y + th - cut)
            tag.lineTo(lx + tw2 - cut, y + th); tag.lineTo(lx, y + th); tag.lineTo(lx, y + cut); tag.close()
            fill.color = 0x99060C12.toInt()
            canvas.drawPath(tag, fill)
            stroke.color = col
            stroke.strokeWidth = maxOf(1f, ts * 0.08f)
            stroke.setShadowLayer(5f * d, 0f, 0f, col)
            canvas.drawPath(tag, stroke)
            stroke.clearShadowLayer()
            val dx = lx + tp + dot
            val dy = y + th / 2
            fill.color = col
            fill.setShadowLayer(4f * d, 0f, 0f, col)
            canvas.drawCircle(dx, dy, dot, fill)
            fill.clearShadowLayer()
            p.color = col
            p.setShadowLayer(2f * d, 0f, 0f, col)
            canvas.drawText(state, dx + dot + ts * 0.4f, dy - (p.ascent() + p.descent()) / 2, p)
            r.bottom = y + th
        }
    }

    /** Label paints (Chakra Petch from assets/fonts, same look as the web HUD). */
    private fun labelPaint(size: Float, bold: Boolean): Paint = (if (bold) labelBold else labelSemi).apply { textSize = size }

    private fun corners(canvas: Canvas, b: RectF, len: Float, color: Int, width: Float) {
        stroke.color = color
        stroke.strokeWidth = width
        canvas.drawLine(b.left, b.top, b.left + len, b.top, stroke)
        canvas.drawLine(b.left, b.top, b.left, b.top + len, stroke)
        canvas.drawLine(b.right, b.top, b.right - len, b.top, stroke)
        canvas.drawLine(b.right, b.top, b.right, b.top + len, stroke)
        canvas.drawLine(b.left, b.bottom, b.left + len, b.bottom, stroke)
        canvas.drawLine(b.left, b.bottom, b.left, b.bottom - len, stroke)
        canvas.drawLine(b.right, b.bottom, b.right - len, b.bottom, stroke)
        canvas.drawLine(b.right, b.bottom, b.right, b.bottom - len, stroke)
    }

    /**
     * Non-vehicle objects; no text, thinner/smaller marks than vehicles:
     *  - pedestrian (0): thin corners + arrow above the head; red when in our path
     *  - animal (16): thin white ellipse
     *  - bicycle (1) / motorcycle (3): thin corners that also cover the rider
     *  - traffic light (9): rounded frame + dot in the light's color
     */
    private fun drawObject(canvas: Canvas, w: Float, h: Float, o: Track, map: (RectF) -> RectF) {
        val b = RectF(map(o.box))
        if (!b.intersect(2f, 2f, w - 2f, h - 2f)) return
        if (b.width() < 4f * d || b.height() < 4f * d) return
        val len = minOf(b.width(), b.height()) * 0.25f
        when (o.classId) {
            // Pedestrian: thin short corners + small down arrow above the head.
            // Red and bold when in our path.
            0 -> {
                val c = if (o.danger) red else 0xE6FFFFFF.toInt()
                corners(canvas, b, minOf(b.width(), b.height()) * 0.22f, c, (if (o.danger) 2f else 1.2f) * d)
                val s = (b.width() * 0.16f).coerceIn(3f * d, 7f * d)
                val cx = b.centerX(); val ty = b.top - 3f * d
                chevron.reset()
                chevron.moveTo(cx - s, ty - s * 1.2f); chevron.lineTo(cx + s, ty - s * 1.2f); chevron.lineTo(cx, ty)
                chevron.close()
                fill.color = c
                canvas.drawPath(chevron, fill)
            }
            // Animal: thin white ellipse; red when in our path.
            16 -> {
                stroke.color = if (o.danger) red else 0xE6FFFFFF.toInt()
                stroke.strokeWidth = (if (o.danger) 2f else 1.3f) * d
                canvas.drawOval(b, stroke)
            }
            1, 3 -> {
                // Motorcycle/bicycle (+rider): thin corners, short red line at the bottom.
                corners(canvas, b, len * 0.7f, 0xD9FFFFFF.toInt(), 1.4f * d)
                fill.color = red
                val q = b.width() * 0.25f
                canvas.drawRect(b.left + q, b.bottom - 1f * d, b.right - q, b.bottom + 1f * d, fill)
            }
            11 -> {
                // STOP sign: only if it passed the color check, red octagon.
                if (o.colorName != "STOP") return
                val cx = b.centerX(); val cy = b.centerY()
                val rr = maxOf(b.width(), b.height()) * 0.62f
                chevron.reset()
                for (k in 0 until 8) {
                    val a = Math.toRadians(22.5 + 45.0 * k)
                    val x = cx + rr * kotlin.math.cos(a).toFloat()
                    val y = cy + rr * kotlin.math.sin(a).toFloat()
                    if (k == 0) chevron.moveTo(x, y) else chevron.lineTo(x, y)
                }
                chevron.close()
                stroke.color = red
                stroke.strokeWidth = 1.8f * d
                canvas.drawPath(chevron, stroke)
            }
            9 -> {
                // If no lit lamp was found it is not counted as a light (so signs/poles are not confused).
                if (o.colorName == null) return
                stroke.color = white
                stroke.strokeWidth = 1.2f * d
                val r = 3f * d
                canvas.drawRoundRect(b, r, r, stroke)
                val lc = when (o.colorName) {
                    "RED" -> red
                    "YELLOW" -> 0xFFFFCC00.toInt()
                    "GREEN" -> green
                    else -> 0x99FFFFFF.toInt()
                }
                val dotR = (minOf(b.width(), b.height()) * 0.22f).coerceIn(2.5f * d, 6f * d)
                fill.color = lc
                canvas.drawCircle(b.right + dotR + 3f * d, b.top + dotR, dotR, fill)
                stroke.color = white
                stroke.strokeWidth = 1f * d
                canvas.drawCircle(b.right + dotR + 3f * d, b.top + dotR, dotR, stroke)
            }
        }
    }

    private val placedLabels = ArrayList<RectF>()
    private val chevron = android.graphics.Path()


    /** Pedestrian in our path: blinking red warning banner in the middle of the screen. */
    private fun drawWarning(canvas: Canvas, w: Float, h: Float, textRes: Int) = drawWarning(canvas, w, h, res.getString(textRes))

    private fun drawWarning(canvas: Canvas, w: Float, h: Float, text: String) {
        if ((System.currentTimeMillis() / 350L) % 2L == 1L) return
        val L = longSide(w, h)
        txtBold.textSize = L * 0.016f
        txtBold.textAlign = Paint.Align.CENTER
        val tw = txtBold.measureText(text)
        val bh = txtBold.textSize * 2f
        val top = if (w > h) h * 0.14f else h * 0.10f
        fill.color = 0xD9FF3B30.toInt()
        canvas.drawRoundRect(w / 2f - tw / 2f - 14f * d, top, w / 2f + tw / 2f + 14f * d, top + bh, 4f * d, 4f * d, fill)
        txtBold.color = white
        canvas.drawText(text, w / 2f, top + bh * 0.68f, txtBold)
        txtBold.textAlign = Paint.Align.LEFT
    }

    private fun drawHostPanel(canvas: Canvas, w: Float, h: Float, s: HudStats) {
        val L = longSide(w, h)
        val pw = shortSide(w, h) * 0.30f
        val ph = L * 0.062f
        val px = w * 0.022f
        // A fixed h*0.83 position overlapped the zoom strip in portrait;
        // the panel now sits above the safe area measured from the bottom.
        val py = h - ph - bottomInset
        fill.color = panelSoft
        canvas.drawRect(px, py, px + pw, py + ph, fill)
        stroke.color = 0x66FFFFFF
        stroke.strokeWidth = 1f * d
        canvas.drawRect(px, py, px + pw, py + ph, stroke)

        txtBold.color = white
        txtBold.textSize = L * 0.0105f
        canvas.drawText(res.getString(R.string.hud_host_vehicle), px + 5f * d, py + ph * 0.38f, txtBold)

        txt.color = dim
        txt.textSize = L * 0.0105f
        canvas.drawText(
            res.getString(R.string.hud_match_conf, s.hostConf),
            px + 5f * d, py + ph * 0.78f, txt
        )

        val barW = pw - 10f * d
        fill.color = 0x33FFFFFF
        canvas.drawRect(px + 5f * d, py + ph * 0.86f, px + 5f * d + barW, py + ph * 0.92f, fill)
        fill.color = red
        canvas.drawRect(px + 5f * d, py + ph * 0.86f, px + 5f * d + barW * s.hostConf.coerceIn(0f, 1f), py + ph * 0.92f, fill)
    }

    private fun drawRecentReads(canvas: Canvas, w: Float, h: Float, tracks: List<Track>) {
        val withThumb = tracks.filter { it.thumb != null }.takeLast(4)
        if (withThumb.isEmpty()) return
        val L = longSide(w, h)
        val cell = shortSide(w, h) * 0.115f
        val gap = 4f * d
        val cols = 2
        val rows = 2
        val totalW = cols * cell + gap
        val totalH = rows * cell * 0.62f + gap
        val ox = w - totalW - w * 0.022f
        val oy = h - L * 0.062f - bottomInset - totalH - 6f * d

        txt.color = dim
        txt.textSize = L * 0.0095f
        canvas.drawText(res.getString(R.string.hud_recent_reads), ox, oy - 3f * d, txt)

        for (i in 0 until minOf(4, withThumb.size)) {
            val c = i % cols
            val r = i / cols
            val x = ox + c * (cell + gap)
            val y = oy + r * (cell * 0.62f + gap)
            val dst = RectF(x, y, x + cell, y + cell * 0.62f)
            fill.color = panelSoft
            canvas.drawRect(dst, fill)
            val bmp = withThumb[i].thumb
            if (bmp != null && !bmp.isRecycled) {
                canvas.drawBitmap(bmp, null, dst, fill)
            }
            stroke.color = 0x55FFFFFF
            stroke.strokeWidth = 1f * d
            canvas.drawRect(dst, stroke)
        }
    }

    private fun drawBottomLine(canvas: Canvas, w: Float, h: Float, s: HudStats, elapsedMs: Long) {
        val y = h * 0.985f
        txt.color = dim
        txt.textSize = longSide(w, h) * 0.0098f
        shadowOn()
        canvas.drawText(
            res.getString(
                R.string.hud_bottom,
                s.vehicles, s.moving, s.plates, s.capacity, s.fps, s.zoom
            ),
            w * 0.022f, y, txt
        )
        val secs = elapsedMs / 1000
        val frames = (elapsedMs % 1000) / 33
        txt.textAlign = Paint.Align.RIGHT
        canvas.drawText(
            res.getString(R.string.hud_prl, secs / 60, secs % 60, frames),
            w * 0.978f, y, txt
        )
        txt.textAlign = Paint.Align.LEFT
        shadowOff()
    }

    private fun shadowOn() {
        txt.setShadowLayer(3f * d, 0f, 1f * d, 0xCC000000.toInt())
        txtBold.setShadowLayer(3f * d, 0f, 1f * d, 0xCC000000.toInt())
    }

    private fun shadowOff() {
        txt.clearShadowLayer()
        txtBold.clearShadowLayer()
    }
}
