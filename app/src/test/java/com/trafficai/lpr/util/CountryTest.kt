package com.trafficai.lpr.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Same cases as web/test.mjs (testdata/country_cases.tsv), on the real assets/countries.json. */
class CountryTest {
    private fun find(name: String) = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, name) }.first { it.exists() }

    @Test
    fun sharedCases() {
        val map = Country.parse(find("app/src/main/assets/countries.json").readText())
        var n = 0
        for (line in find("testdata/country_cases.tsv").readLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val (lat, lon, want) = line.split('\t')
            assertEquals(line, want.takeIf { it != "-" }, Country.find(map, lat.toDouble(), lon.toDouble()))
            n++
        }
        assert(n > 0)
    }

    @Test fun settings() {
        assertEquals(true, Country.mph("US"))
        assertEquals(false, Country.mph("TR"))
        assertEquals(true, Country.trPlates(null))
        assertEquals(false, Country.trPlates("DE"))
        assertEquals("de", Country.lang("DE"))
        assertEquals("en", Country.lang("US"))
        assertEquals("es", Country.lang("MX"))
        assertEquals("tr", Country.lang("TR"))
    }
}
