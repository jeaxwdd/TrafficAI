package com.trafficai.lpr.util

import kotlin.math.cos

/**
 * Offline country lookup and per-country settings. Pure Kotlin; the web port is web/country.js.
 * Borders: assets/countries.json from Natural Earth 1:50m (public domain), made by tools/make_countries.py:
 * {"TR":[[lon*100,lat*100,...],...],...}. Only the country code is kept, never the position.
 */
object Country {
    /** Speeds in mph (road signs in miles). */
    private val MPH = setOf("US", "GB", "LR", "PR", "VI", "GU", "AS", "MP", "IM", "JE", "GG")

    fun mph(code: String?) = code in MPH
    /** Turkish plate rules in Turkey (and while the country is unknown), a generic rule elsewhere. */
    fun trPlates(code: String?) = code == null || code == "TR"
    /** Default language when the user has not picked one. */
    fun lang(code: String?) = if (code == null || code == "TR") LocaleHelper.TR else LocaleHelper.EN

    /** Hand parser for the fixed countries.json shape (org.json is not available in JVM unit tests). */
    fun parse(json: String): Map<String, List<IntArray>> {
        val out = HashMap<String, MutableList<IntArray>>()
        val nums = ArrayList<Int>(4096)
        var code = ""
        var depth = 0
        var num = 0
        var neg = false
        var inNum = false
        var i = 0
        while (i < json.length) {
            val c = json[i]
            when {
                c == '"' -> { val e = json.indexOf('"', i + 1); code = json.substring(i + 1, e); i = e }
                c == '[' -> { depth++; if (depth == 2) nums.clear() }
                c == ']' -> {
                    if (inNum) { nums.add(if (neg) -num else num); inNum = false }
                    if (depth == 2) out.getOrPut(code) { ArrayList() }.add(nums.toIntArray())
                    depth--
                }
                c == '-' -> { inNum = true; neg = true; num = 0 }
                c in '0'..'9' -> { if (!inNum) { inNum = true; neg = false; num = 0 }; num = num * 10 + (c - '0') }
                c == ',' -> if (inNum) { nums.add(if (neg) -num else num); inNum = false }
            }
            i++
        }
        return out
    }

    /**
     * Country code at (lat, lon), or null at sea. Even-odd rule over all of a country's rings (holes such as
     * Lesotho inside South Africa work). Just off a coast or a border (borders are rounded to ~1 km):
     * the nearest border point within ~30 km.
     */
    fun find(map: Map<String, List<IntArray>>, lat: Double, lon: Double): String? {
        val x = lon * 100
        val y = lat * 100
        for ((code, rings) in map) {
            var inside = false
            for (r in rings) if (inRing(r, x, y)) inside = !inside
            if (inside) return code
        }
        val k = cos(Math.toRadians(lat))
        var best: String? = null
        var bestD = 30.0 * 30.0 // 0.3 deg in 0.01 deg units
        for ((code, rings) in map) for (r in rings) {
            var i = 0
            while (i < r.size) {
                val dx = (r[i] - x) * k
                val dy = r[i + 1] - y
                val d = dx * dx + dy * dy
                if (d < bestD) { bestD = d; best = code }
                i += 2
            }
        }
        return best
    }

    private fun inRing(r: IntArray, x: Double, y: Double): Boolean {
        var c = false
        var j = r.size - 2
        var i = 0
        while (i < r.size) {
            val xi = r[i].toDouble(); val yi = r[i + 1].toDouble()
            val xj = r[j].toDouble(); val yj = r[j + 1].toDouble()
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c
            j = i
            i += 2
        }
        return c
    }
}
