package com.trafficai.lpr.ml

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/**
 * Plate OCR: ML Kit (on-device). The crop is upscaled; the result is validated line by line
 * against the TR plate rule (province code 01-81, letter/digit layout).
 */
class PlateOcr : AutoCloseable {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val contrast = ColorMatrixColorFilter(ColorMatrix().apply {
        setSaturation(0f)
        postConcat(
            ColorMatrix(
                floatArrayOf(
                    1.7f, 0f, 0f, 0f, -90f,
                    0f, 1.7f, 0f, 0f, -90f,
                    0f, 0f, 1.7f, 0f, -90f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    })

    private val nonAlnum = Regex("[^A-Z0-9]")
    private val candidate = Regex("\\d{2}[A-Z]{1,3}\\d{2,4}")

    fun read(plateCrop: Bitmap, deadline: Long = 0L): String? {
        if (plateCrop.width < 16 || plateCrop.height < 8) return null
        // ML Kit cannot read characters under ~20 px high; the plate is scaled to
        // ~400 px wide (characters ~50 px).
        val scale = (400f / plateCrop.width).coerceIn(1f, 6f)
        val w = (plateCrop.width * scale).toInt()
        val h = (plateCrop.height * scale).toInt()
        for (variant in 0..1) {
            if (deadline > 0L && SystemClock.elapsedRealtime() > deadline) break
            val r = runVariant(plateCrop, w, h, variant)
            if (r != null) return r
        }
        return null
    }

    private fun runVariant(src: Bitmap, w: Int, h: Int, variant: Int): String? {
        // Margin around the edges: ML Kit drops characters touching the border.
        val pad = h / 3
        val up = Bitmap.createBitmap(w + pad * 2, h + pad * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(up)
        c.drawColor(android.graphics.Color.WHITE)
        paint.colorFilter = if (variant == 1) contrast else null
        c.drawBitmap(src, null, RectF(pad.toFloat(), pad.toFloat(), (pad + w).toFloat(), (pad + h).toFloat()), paint)
        paint.colorFilter = null

        val task = recognizer.process(InputImage.fromBitmap(up, 0))
        val result = try {
            Tasks.await(task, 1000, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            null
        } finally {
            if (task.isComplete) up.recycle()
        } ?: return null

        // Single line first, then the full text (for two-line plates).
        val texts = ArrayList<String>()
        for (b in result.textBlocks) for (l in b.lines) texts.add(l.text)
        texts.add(result.text)
        for (raw in texts) {
            val p = parse(raw)
            if (p != null) return p
        }
        return null
    }

    /** Extracts a valid TR plate from raw text; null otherwise. */
    internal fun parse(raw: String): String? {
        var s = raw.uppercase().replace(nonAlnum, "")
        // The "TR" on the blue strip sometimes sticks to the start of the plate.
        if (s.startsWith("TR") && s.length >= 9) s = s.substring(2)
        if (s.length < 5) return null
        for (cand in listOf(s, fixConfusions(s))) {
            for (m in candidate.findAll(cand)) {
                if (valid(m.value)) return m.value
            }
        }
        return null
    }

    private fun valid(p: String): Boolean {
        val city = p.substring(0, 2).toIntOrNull() ?: return false
        if (city !in 1..81) return false
        val letters = p.drop(2).takeWhile { it.isLetter() }
        val digits = p.length - 2 - letters.length
        if (letters.any { it == 'Q' || it == 'W' || it == 'X' }) return false
        return when (letters.length) {
            1 -> digits == 4
            2 -> digits == 3 || digits == 4
            3 -> digits == 2 || digits == 3
            else -> false
        }
    }

    /**
     * Fixes positions where OCR mixes up letters and digits: the first two characters
     * and everything after the last letter must be digits, the middle letters.
     */
    private fun fixConfusions(s: String): String {
        val chars = s.toCharArray()
        for (i in 0 until minOf(2, chars.size)) chars[i] = TO_DIGIT[chars[i]] ?: chars[i]
        var firstDigitAfter = -1
        for (i in 2 until chars.size) {
            if (chars[i].isDigit() && i > 2) { firstDigitAfter = i; break }
            chars[i] = TO_LETTER[chars[i]] ?: chars[i]
        }
        if (firstDigitAfter > 0) {
            for (i in firstDigitAfter until chars.size) chars[i] = TO_DIGIT[chars[i]] ?: chars[i]
        }
        return String(chars)
    }

    override fun close() {
        recognizer.close()
    }

    companion object {
        private val TO_DIGIT = mapOf(
            'O' to '0', 'Q' to '0', 'D' to '0', 'U' to '0', 'I' to '1', 'L' to '1',
            'Z' to '2', 'S' to '5', 'B' to '8', 'G' to '6', 'T' to '7'
        )
        private val TO_LETTER = mapOf('0' to 'O', '1' to 'I', '2' to 'Z', '5' to 'S', '8' to 'B', '6' to 'G')
    }
}
