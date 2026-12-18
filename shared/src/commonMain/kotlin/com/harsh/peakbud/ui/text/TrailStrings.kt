package com.harsh.peakbud.ui.text

import androidx.compose.runtime.Composable
import com.harsh.peakbud.platform.formatString

/** A string from shared/strings/strings.xml; see the generated [Str]. */
class StringRes(val name: String, val value: String) {
    override fun toString() = name
}

/** A quantity string from shared/strings/strings.xml; see the generated [Plurals]. */
class PluralsRes(val name: String, val one: String, val other: String) {
    override fun toString() = name
}

/**
 * Resolves app text outside composition too (callbacks, view models, Canvas drawing), with Android's format rules:
 * arguments use java.util.Formatter syntax, and a string without arguments is returned as written.
 */
class TrailStrings {
    operator fun invoke(id: StringRes, vararg args: Any): String = if (args.isEmpty()) id.value else formatString(id.value, *args)
    /** English plural rules, the only language the app ships. */
    fun quantity(id: PluralsRes, count: Int, vararg args: Any): String = formatString(if (count == 1) id.one else id.other, *args)

    companion object {
        val Default = TrailStrings()
    }
}

@Composable
fun rememberTrailStrings(): TrailStrings = TrailStrings.Default

@Composable
fun stringResource(id: StringRes, vararg args: Any): String = TrailStrings.Default(id, *args)
