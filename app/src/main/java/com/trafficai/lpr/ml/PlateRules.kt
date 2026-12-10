package com.trafficai.lpr.ml

/**
 * Plate rules: Turkish format in Turkey, a generic rule elsewhere ([country], set from the location).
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

    /** Country from the location (ISO code); null = unknown (Turkish rules). */
    @Volatile var country: String? = null

    /** The whole OCR line must be a valid plate (TR format in Turkey, the country's formats in Europe); null otherwise. */
    fun parse(raw: String, country: String? = this.country): String? = when {
        country == null || country == "TR" -> parseTr(raw)
        country in FORMATS -> parseFormat(raw, country)
        else -> parseGeneric(raw)
    }

    /**
     * Current plate formats per European country, letters and digits only (spaces, dashes and seals dropped).
     * L = letter, D = digit, X = either, [..] = one of these letters; {n} / {n,m} / ? = how many.
     * Shared with web/plate.js (FORMATS); cases in testdata/plate_cases.tsv.
     */
    val FORMATS: Map<String, List<String>> = mapOf(
        "DE" to listOf("L{2,5}D{1,4}[EH]?"),                       // B MW 1234, M AB 123E
        "AT" to listOf("L{1,2}D{1,5}L{1,3}", "L{2,7}D{1,3}", "L{2}D{4,5}"), // W 12345 A, G 123 AB, W FRANZ 1, BD 13815
        "CH" to listOf("L{2}D{1,6}"),                                // ZH 123456
        "LI" to listOf("L{2}D{1,5}"),                                // FL 12345
        "FR" to listOf("L{2}D{3}L{2}", "D{1,4}L{1,3}D{2}"),          // AB-123-CD, old 1234 AB 75
        "IT" to listOf("L{2}D{3}L{2}"),                              // AB 123 CD
        "SM" to listOf("LD{4}", "L{2}D{3}"),
        "ES" to listOf("D{4}[BCDFGHJKLMNPRSTVWXYZ]{3}"),            // 1234 BCD (since 2000)
        "PT" to listOf("L{2}D{2}L{2}", "D{2}L{2}D{2}", "D{4}L{2}", "L{2}D{4}"),
        "NL" to listOf("L{2}D{4}", "D{4}L{2}", "D{2}L{2}D{2}", "L{2}D{2}L{2}", "L{4}D{2}", "D{2}L{4}",
            "D{2}L{3}D", "DL{3}D{2}", "L{2}D{3}L", "LD{3}L{2}", "L{3}D{2}L", "DL{2}D{3}", "D{3}L{2}D"),
        "BE" to listOf("DL{3}D{3}", "[O]L{3}D{3}", "L{3}D{3}"),      // 1-ABC-123, O-ABC-123 oldtimer
        "LU" to listOf("L{2}D{4}"),
        "GB" to listOf("L{2}D{2}L{3}", "LD{1,3}L{3}", "L{3}D{1,3}L", "L{3}D{1,4}"), // AB12 CDE, Northern Ireland ABZ 1234
        "IE" to listOf("D{2,3}L{1,2}D{1,6}"),                        // 191-D-12345
        "DK" to listOf("L{2}D{5}"),
        "NO" to listOf("L{2}D{4,5}"),
        "SE" to listOf("L{3}D{2}X"),                                 // ABC 123, ABC 12A
        "FI" to listOf("L{2,3}D{1,3}"),
        "IS" to listOf("L{2}XD{2}"),
        "PL" to listOf("L{2,3}X{4,5}"),                              // WA 12345, KR 1AB23
        "CZ" to listOf("DLXD{4}"),                                   // 1A2 3456
        "SK" to listOf("L{2}D{3}L{2}"),
        "HU" to listOf("L{3}D{3}", "L{4}D{3}", "L{2}D{4}"),
        "SI" to listOf("L{2}X{4,5}"),
        "HR" to listOf("L{2}D{3,4}L{1,2}"),
        "RO" to listOf("L{1,2}D{2,3}L{3}"),                          // B 123 ABC
        "BG" to listOf("L{1,2}D{4}L{1,2}"),
        "GR" to listOf("L{3}D{4}"),
        "CY" to listOf("L{3}D{3}"),
        "MT" to listOf("L{3}D{3}"),
        "EE" to listOf("D{3}L{3}"),
        "LV" to listOf("L{2}D{1,4}"),
        "LT" to listOf("L{3}D{3}"),
        "RS" to listOf("L{2}D{3,5}L{2}"),
        "BA" to listOf("LD{2}LD{3}"),
        "ME" to listOf("L{4}D{3}"),
        "MK" to listOf("L{2}D{4}L{2}"),
        "AL" to listOf("L{2}D{3}L{2}"),
        "XK" to listOf("D{5}L{2}"),
        "MD" to listOf("L{3}D{3}"),
        "UA" to listOf("L{2}D{4}L{2}"),
        "BY" to listOf("D{4}L{2}D"),
    )

    /** Country letters on the blue EU strip: OCR sometimes reads them in front of the plate. */
    private val BAND = mapOf(
        "DE" to "D", "AT" to "A", "CH" to "CH", "FR" to "F", "IT" to "I", "ES" to "E", "PT" to "P", "NL" to "NL",
        "BE" to "B", "LU" to "L", "GB" to "UK", "IE" to "IRL", "DK" to "DK", "NO" to "N", "SE" to "S", "FI" to "FIN",
        "PL" to "PL", "CZ" to "CZ", "SK" to "SK", "HU" to "H", "SI" to "SLO", "HR" to "HR", "RO" to "RO", "BG" to "BG",
        "GR" to "GR", "CY" to "CY", "MT" to "M", "EE" to "EST", "LV" to "LV", "LT" to "LT", "RS" to "SRB", "BA" to "BIH",
        "ME" to "MNE", "MK" to "NMK", "AL" to "AL", "MD" to "MD", "UA" to "UA", "BY" to "BY", "IS" to "IS", "XK" to "RKS"
    )

    private class Tok(val kind: Char, val set: String?, val min: Int, val max: Int) {
        fun accepts(c: Char) = when (kind) {
            'D' -> c in '0'..'9'
            'L' -> c in 'A'..'Z' && (set == null || c in set)
            else -> c in '0'..'9' || c in 'A'..'Z'
        }
    }

    private val compiled = HashMap<String, List<Tok>>()

    private fun compile(p: String): List<Tok> = compiled.getOrPut(p) {
        val out = ArrayList<Tok>()
        var i = 0
        while (i < p.length) {
            var kind: Char
            var set: String? = null
            if (p[i] == '[') { val e = p.indexOf(']', i); set = p.substring(i + 1, e); kind = 'L'; i = e + 1 }
            else { kind = p[i]; i++ }
            var min = 1; var max = 1
            if (i < p.length && p[i] == '?') { min = 0; i++ }
            else if (i < p.length && p[i] == '{') {
                val e = p.indexOf('}', i)
                val parts = p.substring(i + 1, e).split(',')
                min = parts[0].toInt(); max = parts.getOrElse(1) { parts[0] }.toInt()
                i = e + 1
            }
            out += Tok(kind, set, min, max)
        }
        out
    }

    /**
     * Best match of [s] to a format, fixing OCR letter/digit mix-ups where the format says which
     * one belongs there (each fix costs 1). Returns the fixed plate and its cost, or null.
     */
    private fun match(s: String, toks: List<Tok>): Pair<String, Int>? {
        fun rec(i: Int, t: Int): Pair<String, Int>? {
            if (t == toks.size) return if (i == s.length) "" to 0 else null
            val tok = toks[t]
            var best: Pair<String, Int>? = null
            val sb = StringBuilder()
            var cost = 0
            var k = 0
            while (true) {
                if (k >= tok.min) rec(i + k, t + 1)?.let { (rest, c) ->
                    if (best == null || cost + c < best!!.second) best = sb.toString() + rest to cost + c
                }
                if (k == tok.max || i + k >= s.length) break
                val ch = s[i + k]
                val fixed = if (tok.accepts(ch)) ch else when (tok.kind) {
                    'D' -> TO_DIGIT[ch]
                    'L' -> TO_LETTER[ch]
                    else -> null
                }?.takeIf { tok.accepts(it) } ?: break
                if (fixed != ch) cost++
                sb.append(fixed)
                k++
            }
            return best
        }
        return rec(0, 0)
    }

    /**
     * The plate in one of the country's formats: at most 1 OCR mix-up fixed from 6 characters, 2 from 8 (short text must read exactly:
     * more fixes made random text fit); the EU strip letters in front are dropped when the plate does not fit with them.
     */
    private fun maxFixes(len: Int) = if (len >= 8) 2 else if (len >= 6) 1 else 0

    fun parseFormat(raw: String, country: String): String? {
        val formats = FORMATS[country] ?: return parseGeneric(raw)
        val s = raw.uppercase().replace(nonAlnum, "")
        if (s.length < 4) return null
        val cands = mutableListOf(s)
        BAND[country]?.let { b -> if (s.startsWith(b) && s.length - b.length >= 4) cands += s.substring(b.length) }
        var best: Pair<String, Int>? = null
        for (c in cands) {
            for (f in formats) {
                val m = match(c, compile(f)) ?: continue
                if (m.second > maxFixes(m.first.length)) continue
                if (m.first.none { it.isDigit() } || m.first.none { it.isLetter() }) continue
                if (best == null || m.second < best.second) best = m
            }
            if (best?.second == 0) break // exact fit without dropping the strip letters wins
        }
        return best?.first
    }

    /**
     * Outside Turkey: 4-10 letters/digits with at least one of each (most countries' plates).
     * ponytail: no per-country formats yet; the 2-consistent-reads vote filters single misreads.
     */
    fun parseGeneric(raw: String): String? {
        val s = raw.uppercase().replace(nonAlnum, "")
        if (s.length !in 4..10 || s.none { it.isDigit() } || s.none { it.isLetter() }) return null
        return s
    }

    private fun parseTr(raw: String): String? {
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
