package com.harsh.peakbud.data.regions

/**
 * The credits shown in the app. An area's attribution.txt keeps the full record (sources, licences, file URLs and
 * hashes), part of it copied from upstream markdown; this keeps the people and licences to credit and drops the
 * bookkeeping, so the dialog reads as credits. The full record stays one tap away.
 */
object CreditsText {
    private val hash = Regex("""\b[0-9a-fA-F]{64}\b""")
    private val link = Regex("""\[([^\]]+)]\(([^)]+)\)""")
    private val emphasis = Regex("""(\*{1,3}|_{2,3})(\S(?:.*?\S)?)\1""")
    private val bareUrl = Regex("""^\s*(<)?https?://\S+(>)?\s*$""")
    private val bookkeeping = listOf("catalog version", "catalogue-pinned", "not labelled", "Verified tile downloads",
        "pinned by SHA-256", "completed: false", "completed: true", "Format:", "Tile source URLs", "Country dumps retrieved")

    fun readable(raw: String): String {
        val out = mutableListOf<String>()
        var inCode = false
        for (original in raw.lines()) {
            val trimmed = original.trim()
            if (trimmed.startsWith("```")) { inCode = !inCode; continue }
            if (inCode || hash.containsMatchIn(trimmed)) continue
            if (bookkeeping.any { trimmed.contains(it, ignoreCase = true) }) continue
            // A line that is only a link to a data file or a markdown page is a reference, not a credit.
            if (bareUrl.matches(trimmed) && (trimmed.contains(".hgt") || trimmed.contains(".zip") || trimmed.endsWith(".md"))) continue
            var line = trimmed.trimStart('#', ' ', '>')
            line = link.replace(line) { m -> if (m.groupValues[2].endsWith(".md")) m.groupValues[1] else "${m.groupValues[1]} (${m.groupValues[2]})" }
            line = emphasis.replace(line) { it.groupValues[2] }
            line = line.removePrefix("- ").removePrefix("* ")
            if (line.isBlank()) { if (out.lastOrNull()?.isNotEmpty() == true) out += ""; continue }
            out += line
        }
        return out.joinToString("\n").trim()
    }
}
