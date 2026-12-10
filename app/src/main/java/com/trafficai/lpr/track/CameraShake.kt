package com.trafficai.lpr.track

import android.graphics.Bitmap

/**
 * Frame-to-frame camera translation (hand shake) at preview rate, from the row/column
 * brightness profiles of a small frame. Lets boxes follow the shake between detections.
 * ponytail: translation only (no roll/zoom); a large moving object biases it slightly.
 */
class CameraShake(private val range: Int = 12) {
    private var prevCol: FloatArray? = null
    private var prevRow: FloatArray? = null
    private var px = IntArray(0)

    /** Content shift (dx, dy) since the previous call, in [bmp] pixels; 0 on the first call or when unsure. */
    fun update(bmp: Bitmap): FloatArray {
        val w = bmp.width; val h = bmp.height
        if (px.size != w * h) px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val col = FloatArray(w); val row = FloatArray(h)
        for (y in 0 until h) for (x in 0 until w) {
            val c = px[y * w + x]
            val g = ((c shr 16 and 255) + (c shr 8 and 255) * 2 + (c and 255)).toFloat()
            col[x] += g; row[y] += g
        }
        val out = floatArrayOf(prevCol?.let { shift(it, col) } ?: 0f, prevRow?.let { shift(it, row) } ?: 0f)
        prevCol = col; prevRow = row
        return out
    }

    fun reset() { prevCol = null; prevRow = null }

    /** s where b[i] ≈ a[i - s] (mean removed: auto exposure); sub-pixel by parabola fit. */
    internal fun shift(a: FloatArray, b: FloatArray): Float {
        val r = minOf(range, a.size / 4)
        val ma = a.average().toFloat(); val mb = b.average().toFloat()
        val cost = FloatArray(2 * r + 1)
        for (s in -r..r) {
            var sum = 0f; var n = 0
            for (i in maxOf(0, s) until minOf(b.size, a.size + s)) { sum += kotlin.math.abs(b[i] - mb - a[i - s] + ma); n++ }
            cost[s + r] = sum / n
        }
        var k = 0
        for (i in cost.indices) if (cost[i] < cost[k]) k = i
        // Minimum at the edge of the range: motion too large/unclear, do not move the boxes.
        if (k == 0 || k == cost.size - 1) return 0f
        val den = cost[k - 1] - 2 * cost[k] + cost[k + 1]
        val sub = if (den > 0f) 0.5f * (cost[k - 1] - cost[k + 1]) / den else 0f
        return k - r + sub.coerceIn(-0.5f, 0.5f)
    }
}
