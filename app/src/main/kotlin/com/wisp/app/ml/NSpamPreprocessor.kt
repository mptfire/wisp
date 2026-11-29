package com.wisp.app.ml

import java.text.Normalizer

data class Prepared(
    val text: String,
    val rawText: String,
    val zeroWidthN: Int
)

object NSpamPreprocessor {
    val INVISIBLE_CHARS = setOf(
        '\u00AD', '\u034F', '\u061C',
        '\u180E', '\u200B', '\u200C', '\u200D', '\u200E', '\u200F',
        '\u202A', '\u202B', '\u202C', '\u202D', '\u202E',
        '\u2060', '\u2061', '\u2062', '\u2063', '\u2064',
        '\u2066', '\u2067', '\u2068', '\u2069', '\uFEFF'
    )

    private val CONFUSABLES = mapOf(
        // Cyrillic lowercase homoglyphs
        '\u0430' to 'a', '\u0435' to 'e', '\u043E' to 'o', '\u0440' to 'p',
        '\u0441' to 'c', '\u0443' to 'y', '\u0445' to 'x', '\u0456' to 'i',
        '\u0455' to 's', '\u0458' to 'j',
        // Cyrillic uppercase homoglyphs
        '\u0410' to 'a', '\u0412' to 'b', '\u0415' to 'e', '\u041A' to 'k',
        '\u041C' to 'm', '\u041D' to 'h', '\u041E' to 'o', '\u0420' to 'p',
        '\u0421' to 'c', '\u0422' to 't', '\u0425' to 'x', '\u0406' to 'i',
        '\u0405' to 's', '\u0408' to 'j',
        // Greek lowercase & uppercase homoglyphs
        '\u03B1' to 'a', '\u03BF' to 'o', '\u03C1' to 'p', '\u03F2' to 'c',
        '\u03B9' to 'i', '\u03BA' to 'k', '\u03BD' to 'v', '\u0391' to 'a',
        '\u0392' to 'b', '\u0395' to 'e', '\u0396' to 'z', '\u0397' to 'h',
        '\u0399' to 'i', '\u039A' to 'k', '\u039C' to 'm', '\u039D' to 'n',
        '\u039F' to 'o', '\u03A1' to 'p', '\u03A4' to 't', '\u03A5' to 'y',
        '\u03A7' to 'x'
    )

    private val URL_PATTERN = Regex("""https?://([^\s/]+)(/\S*)?""", RegexOption.IGNORE_CASE)
    private val WHITESPACE_COLLAPSE = Regex("""\s+""")

    fun countInvisibleChars(text: String): Int =
        text.count { it in INVISIBLE_CHARS }

    fun preprocess(text: String): Prepared {
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val zw = countInvisibleChars(nfkc)

        var stripped = buildString(nfkc.length) {
            for (ch in nfkc) {
                if (ch !in INVISIBLE_CHARS) {
                    append(CONFUSABLES[ch] ?: ch)
                }
            }
        }
        stripped = URL_PATTERN.replace(stripped) { m -> "http://${m.groupValues[1].lowercase()}" }
        stripped = stripped.lowercase()
        stripped = WHITESPACE_COLLAPSE.replace(stripped, " ").trim()

        return Prepared(text = stripped, rawText = nfkc, zeroWidthN = zw)
    }
}
