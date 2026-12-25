package com.harsh.peakbud.platform

/**
 * A page of grouped rows for the platform to draw with its own list, switches, menus and sliders ([NativeUi.show]). What
 * the rows say and do is described here once, so the screens keep one source of truth. Two pages are equal when they
 * look the same; their actions are not compared, and the latest ones are always used.
 */
data class NativePage(val title: String, val sections: List<NativeSection>, /** A few rows: a half-height sheet. */ val brief: Boolean, val search: NativeSearch?,
                      /** Changes on it are made at once, so it closes with Done; otherwise with Close. */ val done: Boolean = false) {
    internal var actions: Map<String, NativeRowActions> = emptyMap()
    internal var onClose: () -> Unit = {}
}

data class NativeSection(val title: String?, val footer: String?, val rows: List<NativeRow>)

/** The system search field of a page. [query] is what is searched for; [focus] opens the keyboard at once. */
data class NativeSearch(val prompt: String, val query: String, val focus: Boolean = false) { internal var onQuery: (String) -> Unit = {} }

enum class NativeRowKind {
    /** Something to read: [NativeRow.title], with [NativeRow.value] at the end. */ TEXT,
    /** Running text. */ BODY,
    /** Does something when tapped. */ ACTION,
    /** Opens another page. */ LINK,
    /** A thing in a list, with a [NativeRow.detail]; tapping it uses it. [NativeRow.on] marks the one in use. */ ITEM,
    SWITCH,
    /** One of [NativeRow.options], from a menu. */ CHOICE,
    /** One of [NativeRow.options], on a slider. */ SLIDER,
    /** A line to type in: [NativeRow.title] is its prompt, [NativeRow.value] what it holds. */ FIELD,
    /** Something under way, [NativeRow.progress] of it done, or null when that isn't known. */ PROGRESS,
}

data class NativeRow(
    val id: String, val kind: NativeRowKind, val title: String, val detail: String? = null, val value: String? = null, val symbol: String? = null,
    val options: List<String> = emptyList(), /** Index into [options]. */ val selected: Int = 0, val on: Boolean = false, val progress: Float? = null, val busy: Boolean = false,
    val enabled: Boolean = true, /** Typed with digits. */ val numeric: Boolean = false, val destructive: Boolean = false, val strong: Boolean = false,
    /** A small button at the end of the row. */ val button: String? = null, /** What a screen reader calls it, where its words alone don't say what it is for. */ val buttonLabel: String? = null,
    /** Adds a delete button, which a screen reader calls this. */ val delete: String? = null,
)

/** What a row does; only the ones its kind has are ever called. */
class NativeRowActions(val onTap: () -> Unit = {}, val onSwitch: (Boolean) -> Unit = {}, val onChoose: (Int) -> Unit = {}, val onText: (String) -> Unit = {},
                       val onButton: () -> Unit = {}, val onDelete: () -> Unit = {})

@DslMarker annotation class NativePageDsl

@NativePageDsl
class NativePageBuilder internal constructor() {
    internal val sections = mutableListOf<NativeSection>()
    internal val actions = mutableMapOf<String, NativeRowActions>()

    /** A group of rows; left out when it has none and no [footer]. */
    fun section(title: String? = null, footer: String? = null, rows: NativeRows.() -> Unit = {}) {
        val list = NativeRows(actions).apply(rows).rows
        if (list.isNotEmpty() || footer != null) sections += NativeSection(title, footer, list)
    }
}

@NativePageDsl
class NativeRows internal constructor(private val actions: MutableMap<String, NativeRowActions>) {
    internal val rows = mutableListOf<NativeRow>()

    fun row(row: NativeRow, does: NativeRowActions = NativeRowActions()) {
        require(actions.put(row.id, does) == null) { "two rows called ${row.id}" }
        rows += row
    }

    fun text(id: String, title: String, value: String? = null, detail: String? = null, strong: Boolean = false) =
        row(NativeRow(id, NativeRowKind.TEXT, title, detail, value, strong = strong))
    fun body(id: String, text: String) = row(NativeRow(id, NativeRowKind.BODY, text))
    fun action(id: String, title: String, enabled: Boolean = true, destructive: Boolean = false, strong: Boolean = false, symbol: String? = null, onTap: () -> Unit) =
        row(NativeRow(id, NativeRowKind.ACTION, title, symbol = symbol, enabled = enabled, destructive = destructive, strong = strong), NativeRowActions(onTap = onTap))
    fun link(id: String, title: String, detail: String? = null, onTap: () -> Unit) = row(NativeRow(id, NativeRowKind.LINK, title, detail), NativeRowActions(onTap = onTap))
    fun switch(id: String, title: String, on: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) =
        row(NativeRow(id, NativeRowKind.SWITCH, title, detail, on = on), NativeRowActions(onSwitch = onChange))
    fun <T> choice(id: String, title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) =
        row(NativeRow(id, NativeRowKind.CHOICE, title, options = options.map { it.second }, selected = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)),
            NativeRowActions(onChoose = { index -> options.getOrNull(index)?.let { onSelect(it.first) } }))
    fun <T> slider(id: String, title: String, steps: List<Pair<T, String>>, selected: Int, onSelect: (T) -> Unit) =
        row(NativeRow(id, NativeRowKind.SLIDER, title, options = steps.map { it.second }, selected = selected.coerceIn(steps.indices)),
            NativeRowActions(onChoose = { index -> steps.getOrNull(index)?.let { onSelect(it.first) } }))
    /** Only [onButton] does anything when [onTap] is null. */
    fun item(id: String, title: String, detail: String?, on: Boolean = false, button: String? = null, buttonLabel: String? = null, enabled: Boolean = true, busy: Boolean = false, delete: String? = null,
             onTap: (() -> Unit)? = null, onButton: () -> Unit = {}, onDelete: () -> Unit = {}) =
        row(NativeRow(id, if (onTap != null) NativeRowKind.ITEM else NativeRowKind.TEXT, title, detail, on = on, button = button, buttonLabel = buttonLabel, enabled = enabled, busy = busy, delete = delete),
            NativeRowActions(onTap = onTap ?: {}, onButton = onButton, onDelete = onDelete))
    fun field(id: String, prompt: String, text: String, detail: String? = null, numeric: Boolean = false, onText: (String) -> Unit) =
        row(NativeRow(id, NativeRowKind.FIELD, prompt, detail, text, numeric = numeric), NativeRowActions(onText = onText))
    fun progress(id: String, title: String, done: Float?, button: String? = null, buttonEnabled: Boolean = true, onButton: () -> Unit = {}) =
        row(NativeRow(id, NativeRowKind.PROGRESS, title, progress = done, button = button, enabled = buttonEnabled), NativeRowActions(onButton = onButton))
}

fun nativePage(title: String, onClose: () -> Unit, brief: Boolean = false, search: NativeSearch? = null, done: Boolean = false, content: NativePageBuilder.() -> Unit): NativePage {
    val built = NativePageBuilder().apply(content)
    return NativePage(title, built.sections.toList(), brief, search, done).also { it.actions = built.actions; it.onClose = onClose }
}
