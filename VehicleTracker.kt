package com.trafficai.lpr.track

import android.graphics.Bitmap
import android.graphics.RectF
import android.os.SystemClock
import com.trafficai.lpr.ml.Detection

class Track(val id: Int) {
    /** Ekranda cizilen kutu: tahmine her karede yumusak yaklasir, ziplamaz. */
    val box = RectF()
    /** Merkez hizi, px/ms. */
    var vx = 0f
    var vy = 0f
    var missed = 0
    var hits = 0
    var lastSeen = 0L
    var conf = 0f
    /** YOLO sinifi (2 car, 3 motorcycle, 5 bus, 7 truck); oylanir. */
    var classId = 2
    val classVotes = HashMap<Int, Float>()
    var plate: String? = null
    val plateVotes = HashMap<String, Int>()
    var plateAttempts = 0
    var lastPlateAt = 0L
    /** Yalnizca trafik isigi: RED/YELLOW/GREEN. */
    var colorName: String? = null
    val colorVotes = HashMap<String, Float>()
    var thumb: Bitmap? = null
    var thumbScore = 0f
    var moving = false
    var distanceM = 0f
    /** Aracin en net/buyuk kirpintisi; plaka okuma bunun uzerinde calisir. */
    var bestCrop: Bitmap? = null
    var bestScore = 0f
    var bestAt = 0L
    /** Filtre durumu (son olcum zamanindaki kutu); [box] buna yumusakca yaklasir. */
    val state = RectF()

    val area: Float get() = box.width() * box.height()
    /** Iki isabet ya da tek ama cok emin tespit: kalabalikta hepsi hemen cizilir. */
    val confirmed: Boolean get() = hits >= 2 || conf >= 0.45f
    /** Yaya yolumuzda ve yakin (uyari). */
    var danger = false
    /** Kutu yuksekliginin buyume hizi (1/s, EMA): >0 yaklasiyor. */
    var growth = 0f
    /** Son ham tespit yuksekligi/zamani: buyume filtreden bagimsiz olculur. */
    var detH = 0f
    var detW = 0f
    var detAt = 0L
    /** Dogrulama sayaci (DUR levhasi renk kontrolu). */
    var verifyHits = 0
}

/**
 * Alfa-beta filtreli takip.
 *
 * - Filtre durumu ([Track.state]) yalnizca tespit zamaninda, kare zamani
 *   ekseninde guncellenir. Ekrandaki kutu ([Track.box]) her vsync'te durumun
 *   "simdi"ye tasinmis tahminine ussel olarak yaklasir: tespit geldiginde
 *   kutu ziplamaz, hiz tahmini asinca geri sekmez (git-gel yok).
 * - Ileri tahmin kutu boyunun [MAX_EXTRAP] orani ve [COAST_MS] ile sinirli.
 * - Eslesme: IoU, tutmazsa boyuta gore normalize merkez mesafesi.
 * - Tek karelik yanlis tespit cizilmez (en az 2 isabet).
 */
class VehicleTracker(
    private val maxMissed: Int = 6,
    /** true: yalnizca ayni sinif eslesir/birlesir (yaya, bisiklet, isik ayri kalir). */
    private val strictClass: Boolean = false,
    /** Olcume guven: yaya/motosiklet gibi hizli yon degistirenlerde yuksek. */
    private val posGain: Float = 0.55f,
    private val sizeGain: Float = 0.30f,
    /** Ekran kutusunun tahmine yaklasma zaman sabiti (ms). */
    private val displayTau: Float = 70f,
    /** Ekrana en fazla bu kadar iz (yakindan uzaga). */
    private val maxDrawn: Int = 8,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) {
    /** Kendi aracimiz hareketli mi (arka plan akisindan, disaridan verilir). */
    @Volatile var egoMoving = false
    private val tracks = ArrayList<Track>()
    private var nextId = 1
    private val lock = Any()
    private val tmp = RectF()

    companion object {
        private const val COAST_MS = 400L
        private const val MAX_EXTRAP = 0.4f
        private const val VEL_GAIN = 0.4f
        /** Onizleme + tespit gecikmesi: ekran kutusu bu kadar ileri tahmin edilir. */
        private const val LEAD_MS = 70L
    }

    fun snapshot(): List<Track> = synchronized(lock) {
        ArrayList(
            tracks.filter { it.confirmed && it.missed <= 2 }
                .sortedByDescending { it.area }
                .take(maxDrawn)
        )
    }

    /** Durumun [at] anina ileri tahmini (sinirli). */
    private fun predict(t: Track, at: Long, out: RectF): RectF {
        out.set(t.state)
        val dt = (at - t.lastSeen).coerceIn(0L, COAST_MS + LEAD_MS).toFloat()
        val dx = (t.vx * dt).coerceIn(-t.state.width() * MAX_EXTRAP, t.state.width() * MAX_EXTRAP)
        val dy = (t.vy * dt).coerceIn(-t.state.height() * MAX_EXTRAP, t.state.height() * MAX_EXTRAP)
        out.offset(dx, dy)
        return out
    }

    /** [frameTime]: tespitin yapildigi karenin zamani (elapsedRealtime). */
    fun update(detections: List<Detection>, frameTime: Long): List<Track> = synchronized(lock) {
        val dets = dedupe(detections)
        for (t in tracks) t.missed++

        val pairs = ArrayList<Triple<Int, Int, Float>>()
        for (ti in tracks.indices) {
            val pred = predict(tracks[ti], frameTime, RectF())
            for (di in dets.indices) {
                if (strictClass && dets[di].classId != tracks[ti].classId) continue
                val s = matchScore(pred, dets[di].box)
                if (s > 0f) pairs.add(Triple(ti, di, s))
            }
        }
        pairs.sortByDescending { it.third }
        val usedT = BooleanArray(tracks.size)
        val usedD = BooleanArray(dets.size)
        for ((ti, di, _) in pairs) {
            if (usedT[ti] || usedD[di]) continue
            usedT[ti] = true
            usedD[di] = true
            correct(tracks[ti], dets[di], frameTime)
        }
        for (i in dets.indices) {
            if (usedD[i]) continue
            val d = dets[i]
            val t = Track(nextId++)
            t.state.set(d.box)
            t.box.set(d.box)
            t.conf = d.score
            t.hits = 1
            t.lastSeen = frameTime
            t.classId = d.classId
            t.classVotes[d.classId] = d.score
            tracks.add(t)
        }

        // Eslesmeyen iz: hiz sonumlenir, kutu tahminle kayip gitmez.
        for (i in tracks.indices) if (i < usedT.size && !usedT[i]) {
            tracks[i].vx *= 0.4f
            tracks[i].vy *= 0.4f
        }

        mergeDuplicates()
        val gone = tracks.filter { it.missed > maxMissed }
        for (t in gone) {
            t.thumb?.recycle()
            t.bestCrop?.recycle()
        }
        tracks.removeAll(gone.toSet())
        ArrayList(tracks.filter { it.missed == 0 })
    }

    private fun correct(t: Track, d: Detection, frameTime: Long) {
        val dtMs = (frameTime - t.lastSeen).coerceAtLeast(1L).toFloat()
        val pred = predict(t, frameTime, tmp)
        val rx = d.box.centerX() - pred.centerX()
        val ry = d.box.centerY() - pred.centerY()
        val size = maxOf(pred.width(), pred.height(), 1f)
        // Tespit kutusu her karede birkac piksel oynar (gurultu). Bu bant hiza
        // donusmez, yoksa duran kutu tahminle kayar.
        val noise = size * 0.03f
        val dzx = kotlin.math.sign(rx) * maxOf(0f, kotlin.math.abs(rx) - noise)
        val dzy = kotlin.math.sign(ry) * maxOf(0f, kotlin.math.abs(ry) - noise)
        if (dtMs < 600f) {
            if (t.hits == 1) {
                // Ikinci tespit: hiz dogrudan yer degisiminden (yavas yakinsama = geride kalan kutu).
                t.vx = dzx / dtMs.coerceAtLeast(33f)
                t.vy = dzy / dtMs.coerceAtLeast(33f)
            } else {
                t.vx += VEL_GAIN * dzx / dtMs.coerceAtLeast(33f)
                t.vy += VEL_GAIN * dzy / dtMs.coerceAtLeast(33f)
            }
            val maxV = maxOf(d.box.width(), d.box.height()) / 250f
            t.vx = t.vx.coerceIn(-maxV, maxV)
            t.vy = t.vy.coerceIn(-maxV, maxV)
            // El titremesi kadar kucuk hizlar sifirlanir: duran arac kaymaz.
            val still = d.box.width() * 0.12f / 1000f
            if (kotlin.math.abs(t.vx) < still) t.vx = 0f
            if (kotlin.math.abs(t.vy) < still) t.vy = 0f
        } else {
            t.vx = 0f; t.vy = 0f
        }
        val gdt = (frameTime - t.detAt).toFloat()
        if (t.detH > 1f && t.detW > 1f && gdt in 1f..600f) {
            // Yakin arac kare kenarinda kesilir: kesilmeyen boyut (daha cok buyuyen) esas alinir.
            val ratio = maxOf(d.box.height() / t.detH, d.box.width() / t.detW)
            val g = (ratio - 1f) * 1000f / gdt.coerceAtLeast(33f)
            // Zaman sabitli EMA (~0.3 sn): tek karelik kutu titremesi uyari tetiklemesin.
            val k = gdt / (gdt + 300f)
            t.growth = t.growth * (1f - k) + g.coerceIn(-3f, 3f) * k
        }
        t.detH = d.box.height(); t.detW = d.box.width(); t.detAt = frameTime
        // Uyarlanir kazanc: gurultu boyutundaki farkta yumusak (titreme yok),
        // buyuk/tutarli farkta posGain ile hizli yakalama (geride kalma yok).
        val e = Math.hypot(rx.toDouble(), ry.toDouble()).toFloat() / size
        val k = ((e - 0.03f) / 0.12f).coerceIn(0f, 1f)
        val pg = 0.3f + (posGain - 0.3f) * k
        val sg = 0.2f + (sizeGain - 0.2f) * k
        val cx = pred.centerX() + rx * pg
        val cy = pred.centerY() + ry * pg
        val w = pred.width() + (d.box.width() - pred.width()) * sg
        val h = pred.height() + (d.box.height() - pred.height()) * sg
        t.state.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)

        t.conf = t.conf * 0.6f + d.score * 0.4f
        t.classVotes[d.classId] = (t.classVotes[d.classId] ?: 0f) + d.score
        if (!strictClass) t.classId = t.classVotes.maxByOrNull { it.value }!!.key
        t.hits++
        t.missed = 0
        t.lastSeen = frameTime
        val speed = Math.hypot(t.vx.toDouble(), t.vy.toDouble()) * 1000.0 // px/s
        // Histerezis: hareketli/duruyor etiketi esik civarinda titremesin.
        // Kutu buyuyup kuculuyorsa (yaklasma/uzaklasma) da hareketli sayilir.
        val ref = maxOf(t.state.width(), 40f)
        t.moving = if (egoMoving) {
            // Biz hareketliyken goruntu hizi goreli: bizimle giden arac yerinde durur,
            // park etmis arac bize hizla yaklasir (kutu buyur) ve kenara kayar.
            // ponytail: yalnizca buyume esigi; karsi seritten gelen arac da "duruyor" okunabilir.
            if (t.moving) t.growth < 0.35f else t.growth < 0.2f
        } else {
            val approach = kotlin.math.abs(t.growth)
            if (t.moving) speed > ref * 0.07f || approach > 0.08f
            else speed > ref * 0.15f || approach > 0.18f
        }
    }

    /** Ekran yenileme hizinda: ekran kutusu tahmine ussel olarak yaklasir. */
    fun advance(dtMs: Float) = synchronized(lock) {
        val now = clock()
        val a = 1f - kotlin.math.exp(-dtMs.coerceIn(0f, 100f) / displayTau)
        for (t in tracks) {
            val p = predict(t, now + LEAD_MS, tmp)
            t.box.set(
                t.box.left + (p.left - t.box.left) * a,
                t.box.top + (p.top - t.box.top) * a,
                t.box.right + (p.right - t.box.right) * a,
                t.box.bottom + (p.bottom - t.box.bottom) * a
            )
        }
    }

    fun clear() = synchronized(lock) {
        for (t in tracks) {
            t.thumb?.recycle()
            t.bestCrop?.recycle()
        }
        tracks.clear()
    }

    /** Ayni karedeki cakisan tespitleri teke indirir (yuksek skor kalir). */
    private fun dedupe(detections: List<Detection>): List<Detection> {
        if (detections.size < 2) return detections
        val kept = ArrayList<Detection>(detections.size)
        for (d in detections.sortedByDescending { it.score }) {
            if (kept.none { (!strictClass || it.classId == d.classId) && sameVehicle(it.box, d.box) }) kept.add(d)
        }
        return kept
    }

    /** Ayni araca dusen iki izi birlestirir; oturmus (hits yuksek) olan kalir. */
    private fun mergeDuplicates() {
        if (tracks.size < 2) return
        val drop = HashSet<Track>()
        for (i in tracks.indices) {
            val a = tracks[i]
            if (a in drop) continue
            for (j in i + 1 until tracks.size) {
                val b = tracks[j]
                if (b in drop || !sameVehicle(a.state, b.state)) continue
                if (strictClass && a.classId != b.classId) continue
                val keep = if (a.hits >= b.hits) a else b
                val lose = if (keep === a) b else a
                if (keep.plate == null) keep.plate = lose.plate
                if (keep.colorName == null) keep.colorName = lose.colorName
                if (keep.thumb == null) { keep.thumb = lose.thumb; lose.thumb = null }
                if (lose.bestScore > keep.bestScore) {
                    keep.bestCrop?.recycle()
                    keep.bestCrop = lose.bestCrop
                    keep.bestScore = lose.bestScore
                    keep.bestAt = lose.bestAt
                    lose.bestCrop = null
                }
                for ((k, v) in lose.plateVotes) keep.plateVotes[k] = (keep.plateVotes[k] ?: 0) + v
                for ((k, v) in lose.colorVotes) keep.colorVotes[k] = (keep.colorVotes[k] ?: 0f) + v
                keep.hits = maxOf(keep.hits, lose.hits)
                keep.missed = minOf(keep.missed, lose.missed)
                lose.thumb?.recycle()
                lose.bestCrop?.recycle()
                drop.add(lose)
                if (lose === a) break
            }
        }
        if (drop.isNotEmpty()) tracks.removeAll(drop)
    }

    /** Iki kutu ayni araci mi gosteriyor (cift kutu / ic ice parca kutu). */
    private fun sameVehicle(a: RectF, b: RectF): Boolean {
        if (iou(a, b) >= 0.5f) return true
        if (containment(a, b) >= 0.85f) {
            // Uzaktaki kucuk arac yakindaki aracin kutusuna dusebilir; yalnizca
            // boyutlari yakin kutular birlestirilir.
            val ratio = minOf(a.width(), b.width()) / maxOf(a.width(), b.width(), 1f)
            return ratio > 0.6f
        }
        return false
    }

    private fun matchScore(a: RectF, b: RectF): Float {
        val i = iou(a, b)
        if (i >= 0.15f) return 2f + i
        val dx = (a.centerX() - b.centerX()) / maxOf(a.width(), b.width(), 1f)
        val dy = (a.centerY() - b.centerY()) / maxOf(a.height(), b.height(), 1f)
        val dist = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val ratio = minOf(a.width(), b.width()) / maxOf(a.width(), b.width(), 1f)
        return if (dist < 0.6f && ratio > 0.6f) 1f - dist else 0f
    }

    private fun iou(a: RectF, b: RectF): Float {
        val ix = maxOf(0f, minOf(a.right, b.right) - maxOf(a.left, b.left))
        val iy = maxOf(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
        val inter = ix * iy
        val union = a.width() * a.height() + b.width() * b.height() - inter
        return if (union <= 0f) 0f else inter / union
    }

    private fun containment(a: RectF, b: RectF): Float {
        val ix = maxOf(0f, minOf(a.right, b.right) - maxOf(a.left, b.left))
        val iy = maxOf(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
        val small = minOf(a.width() * a.height(), b.width() * b.height())
        return if (small <= 0f) 0f else ix * iy / small
    }
}
