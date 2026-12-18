package com.harsh.peakbud.platform

/**
 * The java.util.Properties text format, so download resume files written by earlier Android versions keep working.
 * Supports '=' / ':' / whitespace separators, '#' and '!' comments, line continuations and the standard escapes.
 */
object PropertiesFormat {
    fun parse(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val lines = text.split('\n').map { it.removeSuffix("\r") }
        var i = 0
        while (i < lines.size) {
            var line = lines[i++].trimStart()
            if (line.isEmpty() || line.startsWith('#') || line.startsWith('!')) continue
            // Join continuation lines (an odd number of trailing backslashes).
            while (line.takeLastWhile { it == '\\' }.length % 2 == 1 && i < lines.size) line = line.dropLast(1) + lines[i++].trimStart()
            var keyEnd = 0
            while (keyEnd < line.length) {
                val c = line[keyEnd]
                if (c == '\\') { keyEnd += 2; continue }
                if (c == '=' || c == ':' || c == ' ' || c == '\t') break
                keyEnd++
            }
            val key = unescape(line.substring(0, minOf(keyEnd, line.length)))
            var valueStart = keyEnd
            while (valueStart < line.length && (line[valueStart] == ' ' || line[valueStart] == '\t')) valueStart++
            if (valueStart < line.length && (line[valueStart] == '=' || line[valueStart] == ':')) valueStart++
            while (valueStart < line.length && (line[valueStart] == ' ' || line[valueStart] == '\t')) valueStart++
            result[key] = unescape(if (valueStart < line.length) line.substring(valueStart) else "")
        }
        return result
    }

    fun write(values: Map<String, String>, comment: String? = null): String = buildString {
        comment?.let { append('#').append(it).append('\n') }
        values.forEach { (key, value) -> append(escape(key, isKey = true)).append('=').append(escape(value, isKey = false)).append('\n') }
    }

    private fun unescape(text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '\\' || i + 1 >= text.length) { append(c); i++; continue }
            when (val next = text[i + 1]) {
                't' -> append('\t'); 'n' -> append('\n'); 'r' -> append('\r'); 'f' -> append('\u000c')
                'u' -> { append(text.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                else -> append(next)
            }
            i += 2
        }
    }

    private fun escape(text: String, isKey: Boolean): String = buildString {
        text.forEachIndexed { index, c ->
            when {
                c == ' ' && (isKey || index == 0) -> append("\\ ")
                c == '\\' || c == '=' || c == ':' || c == '#' || c == '!' -> append('\\').append(c)
                c == '\t' -> append("\\t"); c == '\n' -> append("\\n"); c == '\r' -> append("\\r")
                c.code < 0x20 || c.code > 0x7e -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> append(c)
            }
        }
    }
}
