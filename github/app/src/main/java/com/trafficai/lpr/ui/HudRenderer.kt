package com.trafficai.lpr.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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
    /** Yolumuzda yakin yaya var: ekranda uyari bandi. */
    val pedWarning: Boolean = false,
    /** Onumuzdeki arac hizla yaklasiyor (carpisma suresi kisa). */
    val fcwWarning: Boolean = false,
    /** Yolumuzda yakin hayvan. */
    val animalWarning: Boolean = false
)

/**
 * Hem canli onizlemeye hem de kaydedilen videoya ayni HUD'u cizer.
 * Koordinatlar her zaman "cerceve pikseli" cinsindendir.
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

    private val white = Color.WHITE
    private val dim = 0xB3FFFFFF.toInt()
    private val red = 0xFFFF3B30.toInt()
    private val green = 0xFF34C759.toInt()
    private val panel = 0xB3000000.toInt()
    private val panelSoft = 0x8C000000.toInt()

    private val clock = SimpleDateFormat("yyyy-MM-dd  HH:mm:ss.SS", Locale.US)

    /**
     * Alt kontrol seridinin kapladigi yukseklik: dp(52) alt bosluk +
     * dp(56) serit + dp(8) pay. HUD'in alt bloklari bu alanin ustunde kalir.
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
        for (o in objects) drawObject(canvas, w, h, o, map)
        placedLabels.clear()
        for (t in tracks.sortedByDescending { it.area }) drawTrack(canvas, w, h, t, map)
        when {
            stats.fcwWarning -> drawWarning(canvas, w, h, R.string.hud_fcw_warning)
            stats.pedWarning -> drawWarning(canvas, w, h, R.string.hud_ped_warning)
            stats.animalWarning -> drawWarning(canvas, w, h, R.string.hud_animal_warning)
        }
        if (showHost) {
            drawHostPanel(canvas, w, h, stats)
            drawRecentReads(canvas, w, h, tracks)
        }
        drawBottomLine(canvas, w, h, stats, elapsedMs)
    }

    /**
     * Yazi/panel boyutlari uzun kenara (L) ve kisa kenara (S) gore: dikeyde
     * L = h, S = w oldugu icin dikey gorunum aynen kalir; yatayda h'ye gore
     * olcmek yazilari okunmaz kucuklukte birakiyordu.
     */
    private fun longSide(w: Float, h: Float) = maxOf(w, h)
    private fun shortSide(w: Float, h: Float) = minOf(w, h)

    private fun drawTopBar(canvas: Canvas, w: Float, h: Float, s: HudStats, recording: Boolean) {
        val L = longSide(w, h)
        if (w > h) {
            // Yatayda bar goruntuyu fazla kapatir: seffaf zemin, golgeli beyaz
            // yazi (siyah yazi karanlik sahnede okunmuyordu).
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

    private fun drawTrack(canvas: Canvas, w: Float, h: Float, t: Track, map: (RectF) -> RectF) {
        // Cok yakindaki aracin kutusu ekrandan tasiyordu: gorunur alana kirpilir
        // (koseler ve etiket hep ekranda kalir).
        val b = RectF(map(t.box))
        val m = 3f * d
        val topLimit = if (w > h) m else h * 0.075f
        val bottomLimit = h - m
        if (!b.intersect(m, topLimit, w - m, bottomLimit)) return
        if (b.width() < 10f * d || b.height() < 10f * d) return

        // Arac: yalnizca beyaz koseler (kalabalikta sade); yaklasiyorsa kirmizi.
        corners(canvas, b, minOf(b.width(), b.height()) * 0.20f, if (t.danger) red else white, 2f * d)

        // Etiket kutunun ICINDE, sol ustte, zeminsiz tek satir: yan yana
        // araclarda hangi yazinin hangi kutuya ait oldugu karismaz.
        val parts = listOfNotNull(
            res.getString(R.string.hud_veh, t.id),
            t.plate,
            if (t.distanceM > 0.5f) res.getString(R.string.hud_distance, t.distanceM.toInt()) else null
        )
        txt.textSize = Framing.labelTextSize(b.width(), d) * 0.85f
        val pad = 4f * d
        var label = parts.joinToString("  ")
        if (txt.measureText(label) > b.width() - pad * 2) label = parts.take(2).joinToString("  ")
        if (txt.measureText(label) > b.width() - pad * 2) label = parts[0]
        val tw = txt.measureText(label)
        if (tw > b.width() - pad * 2 || b.height() < txt.textSize * 2.5f) return
        val lx = b.left + pad
        val ly = b.top + pad + txt.textSize
        val r = RectF(lx, ly - txt.textSize, lx + tw, ly + 2f * d)
        if (placedLabels.any { RectF.intersects(it, r) }) return
        placedLabels.add(r)
        shadowOn()
        txt.color = 0xE6FFFFFF.toInt()
        canvas.drawText(label, lx, ly, txt)
        // 2. satir, kucuk ve soluk: hareketli (dolu nokta) / duruyor (bos nokta).
        val fs2 = txt.textSize * 0.78f
        if (b.height() > txt.textSize * 4.2f) {
            val sy = ly + fs2 * 1.35f
            val dotR = fs2 * 0.26f
            val dx = lx + dotR
            val dy = sy - fs2 * 0.33f
            if (t.moving) { fill.color = 0xCCFFFFFF.toInt(); canvas.drawCircle(dx, dy, dotR, fill) }
            else { stroke.color = 0xCCFFFFFF.toInt(); stroke.strokeWidth = 1f * d; canvas.drawCircle(dx, dy, dotR, stroke) }
            val size = txt.textSize
            txt.textSize = fs2
            txt.color = 0xB3FFFFFF.toInt()
            canvas.drawText(res.getString(if (t.moving) R.string.hud_moving else R.string.hud_stopped), dx + dotR * 2.2f, sy, txt)
            txt.textSize = size
            r.bottom = sy + 2f * d
        }
        shadowOff()
    }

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
     * Arac disi nesneler; yazisiz, araclardan ince/kucuk isaretler:
     *  - yaya (0): ince koseler + basin ustunde ok; yolumuzdaysa kirmizi
 *  - hayvan (16): ince beyaz elips
     *  - bisiklet (1) / motosiklet (3): surucuyu de kapsayan ince koseler
     *  - trafik isigi (9): yuvarlak koseli cerceve + isik rengi noktasi
     */
    private fun drawObject(canvas: Canvas, w: Float, h: Float, o: Track, map: (RectF) -> RectF) {
        val b = RectF(map(o.box))
        if (!b.intersect(2f, 2f, w - 2f, h - 2f)) return
        if (b.width() < 4f * d || b.height() < 4f * d) return
        val len = minOf(b.width(), b.height()) * 0.25f
        when (o.classId) {
            // Yaya: ince kisa koseler + basin ustunde kucuk asagi ok.
            // Yolumuzdaysa kirmizi ve kalin.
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
            // Hayvan: ince beyaz elips; yolumuzdaysa kirmizi.
            16 -> {
                stroke.color = if (o.danger) red else 0xE6FFFFFF.toInt()
                stroke.strokeWidth = (if (o.danger) 2f else 1.3f) * d
                canvas.drawOval(b, stroke)
            }
            1, 3 -> {
                // Motosiklet/bisiklet (+surucu): ince koseler, altta kisa kirmizi cizgi.
                corners(canvas, b, len * 0.7f, 0xD9FFFFFF.toInt(), 1.4f * d)
                fill.color = red
                val q = b.width() * 0.25f
                canvas.drawRect(b.left + q, b.bottom - 1f * d, b.right - q, b.bottom + 1f * d, fill)
            }
            11 -> {
                // DUR levhasi: yalnizca renk dogrulamasindan gectiyse, kirmizi sekizgen.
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
                // Yanan lamba bulunamadiysa isik sayilmaz (tabela/direk karismasin).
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


    /** Yolumuzda yaya: ekran ortasinda yanip sonen kirmizi uyari bandi. */
    private fun drawWarning(canvas: Canvas, w: Float, h: Float, textRes: Int) {
        if ((System.currentTimeMillis() / 350L) % 2L == 1L) return
        val L = longSide(w, h)
        val text = res.getString(textRes)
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
        // Sabit h*0.83 konumu dikeyde zoom seridiyle ust uste biniyordu;
        // panel artik alttan olculen guvenli alanin ustune oturur.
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
