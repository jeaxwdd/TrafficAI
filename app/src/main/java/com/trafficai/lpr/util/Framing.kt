package com.trafficai.lpr.util

/**
 * Frame capacity for a portrait (9:16) phone camera.
 * A typical vehicle box is taken as ~1.55:1 (width/height); the label panel
 * takes 34% of the box. From the box + label pair it computes how many vehicles
 * fit on screen at once while staying readable.
 */
object Framing {

    const val VEHICLE_ASPECT = 1.55f
    private const val LABEL_RATIO = 0.34f
    private const val GAP = 1.14f

    fun capacity(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1
        // Same calculation in a landscape frame: short side is the width, long side the height.
        val w = minOf(width, height).toFloat()
        val h = maxOf(width, height).toFloat()
        val boxW = w * 0.44f
        val boxH = boxW / VEHICLE_ASPECT
        val cellH = (boxH + boxH * LABEL_RATIO) * GAP
        val cols = (w / (boxW * GAP)).toInt().coerceAtLeast(1)
        val rows = (h / cellH).toInt().coerceAtLeast(1)
        return (cols * rows).coerceIn(1, 12)
    }

    /** Readable label text size for a given box width. */
    fun labelTextSize(boxWidth: Float, density: Float): Float =
        (boxWidth * 0.062f).coerceIn(8.5f * density, 13f * density)

    /** Smallest box width (px) needed to read the plate. */
    fun minReadableBoxWidth(width: Int): Float = width * 0.13f

    /** Short side: thresholds stay the same in landscape/portrait frames. */
    fun shortSide(width: Int, height: Int): Int = minOf(width, height)
}
