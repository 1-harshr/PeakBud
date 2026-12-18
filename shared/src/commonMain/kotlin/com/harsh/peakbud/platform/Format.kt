package com.harsh.peakbud.platform

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** Formats like String.format in the user's locale. Android uses the JDK; iOS uses [formatPattern] with the locale's separators. */
expect fun formatString(pattern: String, vararg args: Any?): String

/** Formats like String.format(Locale.US, ...): a decimal point regardless of the phone's language. */
expect fun formatUs(pattern: String, vararg args: Any?): String

private val SPECIFIER = Regex("%(?:(\\d+)\\$)?([-0+ ,]*)(\\d+)?(?:\\.(\\d+))?([sdfxX%n])")

/**
 * Pure-Kotlin subset of java.util.Formatter: %s %d %f %x %% %n with argument indexes, width, precision and the
 * '-', '0', '+', ',' and ' ' flags. That covers every pattern in strings.xml and the app's code.
 * Numbers use [decimal] and [grouping] as separators: '.' and ',' unless a locale's are given.
 */
fun formatPattern(pattern: String, vararg args: Any?, decimal: Char = '.', grouping: Char = ','): String {
    var next = 0
    return SPECIFIER.replace(pattern) { match ->
        val (index, flags, width, precision, conversion) = match.destructured
        if (conversion == "%") return@replace "%"
        if (conversion == "n") return@replace "\n"
        val argument = if (index.isNotEmpty()) args.getOrNull(index.toInt() - 1) else args.getOrNull(next++)
        val body = when (conversion) {
            "s" -> argument.toString().let { if (precision.isNotEmpty()) it.take(precision.toInt()) else it }
            "d" -> integer((argument as Number).toLong(), flags, grouping)
            "x", "X" -> (argument as Number).toLong().toULong().let { value ->
                val raw = when (argument) { is Byte -> (argument.toInt() and 0xff).toString(16); is Int -> argument.toUInt().toString(16); else -> value.toString(16) }
                if (conversion == "X") raw.uppercase() else raw
            }
            "f" -> fixed((argument as Number).toDouble(), if (precision.isEmpty()) 6 else precision.toInt(), flags, decimal, grouping)
            else -> match.value
        }
        val size = width.toIntOrNull() ?: 0
        when {
            body.length >= size -> body
            '-' in flags -> body.padEnd(size)
            '0' in flags && conversion != "s" -> {
                val sign = if (body.startsWith('-') || body.startsWith('+')) body.take(1) else ""
                sign + body.drop(sign.length).padStart(size - sign.length, '0')
            }
            else -> body.padStart(size)
        }
    }
}

private fun grouped(digits: String, separator: Char): String = digits.reversed().chunked(3).joinToString(separator.toString()).reversed()

private fun integer(value: Long, flags: String, grouping: Char): String {
    val digits = abs(value).toString().let { if (',' in flags) grouped(it, grouping) else it }
    return sign(value < 0, flags) + digits
}

private fun sign(negative: Boolean, flags: String) = when { negative -> "-"; '+' in flags -> "+"; ' ' in flags -> " "; else -> "" }

/** Half-up rounding, as java.util.Formatter does for %f. */
private fun fixed(value: Double, precision: Int, flags: String, decimal: Char, grouping: Char): String {
    if (value.isNaN()) return "NaN"
    if (value.isInfinite()) return if (value > 0) "Infinity" else "-Infinity"
    val negative = value < 0 || (value == 0.0 && 1.0 / value < 0)
    val scale = 10.0.pow(precision)
    val scaled = abs(value) * scale
    // Correct the binary representation error (e.g. 2.675 stored as 2.67499999...) before rounding half up.
    val rounded = (scaled + 1e-9 * maxOf(1.0, scaled)).let { if (it - kotlin.math.floor(it) >= .5) kotlin.math.floor(it) + 1 else kotlin.math.floor(it) }
    val whole = (rounded / scale).toLong()
    val fraction = (rounded - whole * scale).roundToLong()
    val integerPart = whole.toString().let { if (',' in flags) grouped(it, grouping) else it }
    val text = if (precision == 0) integerPart else integerPart + decimal + fraction.toString().padStart(precision, '0')
    // Like java.util.Formatter, a negative value keeps its sign even when it rounds to zero ("-0.0").
    return sign(negative, flags) + text
}
