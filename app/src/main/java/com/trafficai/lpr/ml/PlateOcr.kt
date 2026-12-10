package com.trafficai.lpr.ml

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Plate OCR, same engine as the web version: fast-plate-ocr ONNX (`plate_ocr.onnx`, 128x64 RGB uint8,
 * 10 character slots). Replaced ML Kit: on the same test video ML Kit read 0 plates, this one several.
 * The result is validated with [PlateRules.parse].
 */
class PlateOcr(context: Context) : AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        context.assets.open("plate_ocr.onnx").use { it.readBytes() },
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            addConfigEntry("session.intra_op.allow_spinning", "0")
        }
    )
    private val ocrPixels = IntArray(OCR_W * OCR_H)
    private val ocrBuf: ByteBuffer = ByteBuffer.allocateDirect(OCR_W * OCR_H * 3).order(ByteOrder.nativeOrder())

    fun read(plateCrop: Bitmap): String? {
        if (plateCrop.width < 16 || plateCrop.height < 8) return null
        return readOnnx(session, plateCrop)
    }

    /** Same as web ocrRead(): argmax per slot, '_' = empty slot, low-confidence reads dropped. */
    private fun readOnnx(session: OrtSession, src: Bitmap): String? {
        val small = Bitmap.createScaledBitmap(src, OCR_W, OCR_H, true)
        small.getPixels(ocrPixels, 0, OCR_W, 0, 0, OCR_W, OCR_H)
        if (small !== src) small.recycle()
        ocrBuf.clear()
        for (c in ocrPixels) { ocrBuf.put((c shr 16).toByte()); ocrBuf.put((c shr 8).toByte()); ocrBuf.put(c.toByte()) }
        ocrBuf.rewind()
        val text = StringBuilder()
        var minConf = 1f
        OnnxTensor.createTensor(env, ocrBuf, longArrayOf(1, OCR_H.toLong(), OCR_W.toLong(), 3), OnnxJavaType.UINT8).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { out ->
                val t = out.get(0) as OnnxTensor
                val shape = t.info.shape
                val slots = shape[1].toInt(); val n = shape[2].toInt()
                val probs = FloatArray(slots * n).also { t.floatBuffer.get(it) }
                for (s in 0 until slots) {
                    var best = 0
                    for (k in 1 until n) if (probs[s * n + k] > probs[s * n + best]) best = k
                    val ch = OCR_ALPHABET[best]
                    if (ch == '_') continue
                    text.append(ch)
                    minConf = minOf(minConf, probs[s * n + best])
                }
            }
        }
        return if (minConf >= OCR_MIN_CONF) PlateRules.parse(text.toString()) else null
    }

    override fun close() {
        session.close()
    }

    companion object {
        private const val OCR_W = 128
        private const val OCR_H = 64
        private const val OCR_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_"
        private const val OCR_MIN_CONF = 0.4f
    }
}
