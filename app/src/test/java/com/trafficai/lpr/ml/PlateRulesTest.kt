package com.trafficai.lpr.ml

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Same cases as web/test.mjs: if Kotlin and JS plate logic drift apart, one side fails. */
class PlateRulesTest {
    @Test
    fun sharedCases() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "testdata/plate_cases.tsv") }.first { it.exists() }
        var n = 0
        for (line in file.readLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val (kind, input, want) = line.split('\t')
            val expected = want.takeIf { it != "-" }
            val got = when (kind) {
                "parse" -> PlateRules.parse(input, "TR")
                "parseG" -> PlateRules.parse(input, "US")
                "best" -> PlateRules.bestPlate(input.split(',').associate { it.substringBefore('=') to it.substringAfter('=').toInt() })
                // parse.<country>: the country's plate formats (e.g. parse.DE)
                else -> if (kind.startsWith("parse.")) PlateRules.parse(input, kind.substringAfter('.')) else error("unknown case: $line")
            }
            assertEquals(line, expected, got)
            n++
        }
        assert(n > 0)
    }
}
