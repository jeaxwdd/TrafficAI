package com.trafficai.lpr.ml

/**
 * TR plate rules (pure Kotlin, no Android): validation and voting.
 * The web port is web/plate.js; both are checked against testdata/plate_cases.tsv.
 */
object PlateRules {
    private val nonAlnum = Regex("[^A-Z0-9]")
    private val candidate = Regex("\\d{2}[A-Z]{1,3}\\d{2,4}")
    /** Character pairs OCR commonly mixes up. */
    private val PLATE_CONFUSIONS = listOf("0O", "1I", "1L", "5S", "8B", "2Z", "6G").map { it.toSet() }.toSet()
    private val TO_DIGIT = mapOf(
        'O' to '0', 'Q' to '0', 'D' to '0', 'U' to '0', 'I' to '1', 'L' to '1',
        'Z' to '2', 'S' to '5', 'B' to '8', 'G' to '6', 'T' to '7'
    )
    private val TO_LETTER = mapOf('0' to 'O', '1' to 'I', '2' to 'Z', '5' to 'S', '8' to 'B', '6' to 'G')

    /** The whole OCR line must be a valid TR plate; null otherwise. */
    fun parse(raw: String): String? {
        var s = raw.uppercase().replace(nonAlnum, "")
        // The "TR" on the blue strip sometimes sticks to the start of the plate.
        if (s.startsWith("TR")) s = s.substring(2)
        if (s.length < 5) return null
        // Whole match only: a plate-looking substring inside other text (phone number, sticker) is a false positive.
        for (cand in listOf(s, fixConfusions(s))) {
            if (candidate.matches(cand) && valid(cand)) return cand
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

    /**
     * Plate to show: reads that differ by one character support each other with half
     * a vote (OCR mixes up 0/O, 8/B). No plate is written without at least 2
     * consistent reads; a single wrong read never reaches the screen.
     */
    fun bestPlate(votes: Map<String, Int>): String? {
        // Only reads differing by one OCR-confusable character support each other (A/B do not).
        // ponytail: heuristic, not proof that two reads are the same plate.
        fun near(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var diff = 0
            for (i in a.indices) {
                if (a[i] == b[i]) continue
                if (++diff > 1 || setOf(a[i], b[i]) !in PLATE_CONFUSIONS) return false
            }
            return diff == 1
        }
        val scored = votes.keys.map { k ->
            k to votes[k]!! + 0.5f * votes.entries.filter { near(it.key, k) }.sumOf { it.value }
        }
        val best = scored.maxWithOrNull(compareBy<Pair<String, Float>> { it.second }.thenBy { votes[it.first]!! }) ?: return null
        return if (best.second >= 2f) best.first else null
    }
}
