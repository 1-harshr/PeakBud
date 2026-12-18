package com.harsh.peakbud.platform

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** iOS formats with [formatPattern]; it must agree with java.util.Formatter, which Android uses. */
class FormatPatternTest {
    private val patterns = listOf(
        "%.1f km" to arrayOf<Any?>(1.5), "%d m" to arrayOf<Any?>(1000), "%+d°" to arrayOf<Any?>(12), "%,d ft" to arrayOf<Any?>(29032),
        "%,.2f" to arrayOf<Any?>(-12345.675), "%2\$s · %1\$s" to arrayOf<Any?>("a", "b"), "%05.1f" to arrayOf<Any?>(3.14159), "%.0f%%" to arrayOf<Any?>(99.5),
        "%-6s|" to arrayOf<Any?>("ab"), "%.3f" to arrayOf<Any?>(-0.0004),
    )

    @Test fun matchesJavaWithUsSeparators() {
        for ((pattern, args) in patterns) assertEquals(pattern, String.format(Locale.US, pattern, *args), formatPattern(pattern, *args))
    }

    @Test fun usesTheGivenLocaleSeparators() {
        for (locale in listOf(Locale.GERMANY, Locale.FRANCE, Locale.forLanguageTag("hi-IN"))) {
            val symbols = java.text.DecimalFormatSymbols.getInstance(locale)
            for ((pattern, args) in patterns.filter { "%,d" !in it.first || locale.language != "hi" }) {
                val expected = String.format(locale, pattern, *args)
                assertEquals("$locale $pattern", expected, formatPattern(pattern, *args, decimal = symbols.decimalSeparator, grouping = symbols.groupingSeparator))
            }
        }
    }
}
