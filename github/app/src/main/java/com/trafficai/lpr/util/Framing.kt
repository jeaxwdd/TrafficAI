package com.trafficai.lpr.util

/**
 * Dikey (9:16) telefon kamerasi icin cerceve kapasitesi.
 * Tipik bir arac kutusu ~1.55:1 (en/boy) kabul edilir; etiket paneli
 * kutunun %34'u kadar yer kaplar. Kutu + etiket ciftine gore kac aracin
 * ayni anda okunabilir sekilde sigdigi hesaplanir.
 */
object Framing {

    const val VEHICLE_ASPECT = 1.55f
    private const val LABEL_RATIO = 0.34f
    private const val GAP = 1.14f

    fun capacity(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1
        // Yatay karede de ayni hesap: kisa kenar genislik, uzun kenar yukseklik.
        val w = minOf(width, height).toFloat()
        val h = maxOf(width, height).toFloat()
        val boxW = w * 0.44f
        val boxH = boxW / VEHICLE_ASPECT
        val cellH = (boxH + boxH * LABEL_RATIO) * GAP
        val cols = (w / (boxW * GAP)).toInt().coerceAtLeast(1)
        val rows = (h / cellH).toInt().coerceAtLeast(1)
        return (cols * rows).coerceIn(1, 12)
    }

    /** Kutu genisligine gore okunabilir etiket punto boyutu. */
    fun labelTextSize(boxWidth: Float, density: Float): Float =
        (boxWidth * 0.062f).coerceIn(8.5f * density, 13f * density)

    /** Plakanin okunabilmesi icin gereken en kucuk kutu genisligi (px). */
    fun minReadableBoxWidth(width: Int): Float = width * 0.13f

    /** Kisa kenar: yatay/dikey karede esikler ayni kalsin. */
    fun shortSide(width: Int, height: Int): Int = minOf(width, height)
}
