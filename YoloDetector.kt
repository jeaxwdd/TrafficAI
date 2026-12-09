package com.trafficai.lpr.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import java.nio.FloatBuffer

data class Detection(
    val box: RectF,
    val score: Float,
    val classId: Int,
    val label: String
)

/**
 * YOLOv8 / YOLOX style single-output detector. The output tensor layout
 * ([1, 4+C, N] or [1, N, 4+C]) is read at runtime, so models exported
 * in different ways work with the same code.
 */
class YoloDetector(
    context: Context,
    assetName: String,
    /** Side for a square model; for [rect] the long side (short side from the frame ratio, multiple of 32). */
    val inputSize: Int,
    private val labels: List<String>? = null,
    private val confThreshold: Float = 0.35f,
    private val iouThreshold: Float = 0.45f,
    private val classFilter: Set<Int>? = null,
    private val maxDetections: Int = 24,
    private val minBoxRatio: Float = 0f,
    threads: Int = 2,
    ep: String = "auto",
    /** Dynamic-input model: input in the frame's aspect ratio, no pixels wasted on grey padding. */
    private val rect: Boolean = false
) : AutoCloseable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String
    var epName: String = "cpu"
        private set

    private var inW = 0
    private var inH = 0
    private var pixels = IntArray(0)
    private var floats = FloatArray(0)
    private var letterboxed: Bitmap? = null
    private var lbCanvas: Canvas? = null
    private val lbPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

    /** Buffers are reallocated once when the input size changes (orientation/quality). */
    private fun ensureInput(w: Int, h: Int) {
        if (w == inW && h == inH) return
        letterboxed?.recycle()
        inW = w; inH = h
        pixels = IntArray(w * h)
        floats = FloatArray(3 * w * h)
        letterboxed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { lbCanvas = Canvas(it) }
    }

    init {
        val bytes = context.assets.open(assetName).use { it.readBytes() }
        val order = when (ep) {
            "cpu" -> listOf("cpu")
            "xnnpack" -> listOf("xnnpack")
            "nnapi" -> listOf("nnapi")
            else -> listOf("cpu", "nnapi", "xnnpack")
        }
        var created: OrtSession? = null
        var used = "cpu"
        for (candidate in order) {
            val opts = OrtSession.SessionOptions()
            opts.setIntraOpNumThreads(threads)
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // Threads must not spin and burn CPU after the work is done (battery/heat).
            opts.addConfigEntry("session.intra_op.allow_spinning", "0")
            val ok = try {
                when (candidate) {
                    "xnnpack" -> {
                        opts.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
                        true
                    }
                    "nnapi" -> {
                        opts.addNnapi()
                        true
                    }
                    else -> true
                }
            } catch (t: Throwable) {
                false
            }
            if (!ok) continue
            try {
                created = env.createSession(bytes, opts)
                used = candidate
                break
            } catch (t: Throwable) {
                Log.w("YoloDetector", "ep $candidate failed", t)
            }
        }
        session = created ?: throw IllegalStateException("ONNX oturumu acilamadi: $assetName")
        epName = used
        inputName = session.inputNames.first()
    }

    fun detect(source: Bitmap): List<Detection> {
        val sw = source.width
        val sh = source.height
        if (sw <= 0 || sh <= 0) return emptyList()

        val L = inputSize
        val shortSide = (((L * minOf(sw, sh).toFloat() / maxOf(sw, sh)) + 31f).toInt() / 32 * 32).coerceIn(32, L)
        val w = if (!rect) L else if (sw >= sh) L else shortSide
        val h = if (!rect) L else if (sw >= sh) shortSide else L
        ensureInput(w, h)
        val scale = minOf(w.toFloat() / sw, h.toFloat() / sh)
        val newW = (sw * scale).toInt().coerceAtLeast(1)
        val newH = (sh * scale).toInt().coerceAtLeast(1)
        val padX = (w - newW) / 2f
        val padY = (h - newH) / 2f

        val cv = lbCanvas!!
        cv.drawColor(Color.rgb(114, 114, 114))
        cv.drawBitmap(source, null, RectF(padX, padY, padX + newW, padY + newH), lbPaint)

        letterboxed!!.getPixels(pixels, 0, w, 0, 0, w, h)
        // Single pass: R/G/B planes in the same loop (faster than 3 separate passes).
        val plane = w * h
        val f = floats
        val inv = 1f / 255f
        for (i in 0 until plane) {
            val p = pixels[i]
            f[i] = (p shr 16 and 0xFF) * inv
            f[plane + i] = (p shr 8 and 0xFF) * inv
            f[2 * plane + i] = (p and 0xFF) * inv
        }

        val tensor = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(f), longArrayOf(1, 3, h.toLong(), w.toLong())
        )
        val raw = ArrayList<Detection>(maxDetections)
        tensor.use { t ->
            session.run(mapOf(inputName to t)).use { result ->
                val out = result[0] as OnnxTensor
                val shape = (out.info as TensorInfo).shape
                val buf = out.floatBuffer
                decode(buf, shape, scale, padX, padY, raw)
            }
        }
        val kept = nms(raw)
        if (minBoxRatio <= 0f) return kept
        val minW = sw * minBoxRatio
        val minH = sh * minBoxRatio
        return kept.filter { it.box.width() >= minW && it.box.height() >= minH }
    }

    private fun decode(
        buf: FloatBuffer,
        shape: LongArray,
        scale: Float,
        padX: Float,
        padY: Float,
        out: MutableList<Detection>
    ) {
        if (shape.size < 3) return
        val d1 = shape[1].toInt()
        val d2 = shape[2].toInt()
        val transposed = d1 < d2
        val anchors = if (transposed) d2 else d1
        val attrs = if (transposed) d1 else d2
        val classes = attrs - 4
        if (classes <= 0) return
        val rowStride = if (transposed) anchors else attrs

        for (i in 0 until anchors) {
            var best = -1
            var bestScore = confThreshold
            for (c in 0 until classes) {
                val idx = if (transposed) (4 + c) * anchors + i else i * rowStride + 4 + c
                val s = buf.get(idx)
                if (s > bestScore) { bestScore = s; best = c }
            }
            if (best < 0) continue
            if (classFilter != null && best !in classFilter) continue

            val cx = buf.get(if (transposed) i else i * rowStride)
            val cy = buf.get(if (transposed) anchors + i else i * rowStride + 1)
            val bw = buf.get(if (transposed) 2 * anchors + i else i * rowStride + 2)
            val bh = buf.get(if (transposed) 3 * anchors + i else i * rowStride + 3)

            val x1 = ((cx - bw / 2f) - padX) / scale
            val y1 = ((cy - bh / 2f) - padY) / scale
            val x2 = ((cx + bw / 2f) - padX) / scale
            val y2 = ((cy + bh / 2f) - padY) / scale
            if (x2 - x1 < 4f || y2 - y1 < 4f) continue

            out.add(
                Detection(
                    RectF(x1, y1, x2, y2),
                    bestScore,
                    best,
                    labels?.getOrNull(best) ?: best.toString()
                )
            )
        }
    }

    private fun nms(items: List<Detection>): List<Detection> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedByDescending { it.score }
        val kept = ArrayList<Detection>(maxDetections)
        val suppressed = BooleanArray(sorted.size)
        for (i in sorted.indices) {
            if (suppressed[i]) continue
            val a = sorted[i]
            kept.add(a)
            if (kept.size >= maxDetections) break
            for (j in i + 1 until sorted.size) {
                if (suppressed[j]) continue
                val b = sorted[j]
                if (iou(a.box, b.box) > iouThreshold) suppressed[j] = true
            }
        }
        return kept
    }

    private fun iou(a: RectF, b: RectF): Float {
        val ix = maxOf(0f, minOf(a.right, b.right) - maxOf(a.left, b.left))
        val iy = maxOf(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
        val inter = ix * iy
        val union = a.width() * a.height() + b.width() * b.height() - inter
        return if (union <= 0f) 0f else inter / union
    }

    override fun close() {
        session.close()
        letterboxed?.recycle()
    }
}
