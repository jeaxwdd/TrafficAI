package com.trafficai.lpr.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class PlateLoggerTest {
    @Test
    fun keepsOnlyRecentRows() {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val now = fmt.parse("2026-12-10 12:00:00")!!.time
        val rows = listOf(
            "2026-12-09 12:59:59;34ABC123;;a.jpg", // 23 h 0 min 1 s old: dropped
            "2026-12-09 13:00:00;06A1234;;b.jpg", // exactly 23 h: kept
            "2026-12-10 11:00:00;35AB407;01:02;", // 1 h: kept
            "garbage line"
        )
        assertEquals(rows.subList(1, 3), PlateLogger.keepRecent(rows, now - PlateLogger.KEEP_MS))
    }
}
