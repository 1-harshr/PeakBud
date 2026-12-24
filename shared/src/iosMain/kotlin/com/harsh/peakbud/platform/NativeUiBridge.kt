package com.harsh.peakbud.platform

import androidx.compose.ui.geometry.Rect

/** Draws the system controls and pages: implemented in Swift by NativeUiHostView (iosApp/iosApp). Main thread only. */
interface NativeUiHost {
    fun button(id: Int, button: NativeButton, x: Double, y: Double, width: Double, height: Double)
    fun notice(id: Int, notice: NativeNotice, x: Double, y: Double, width: Double, height: Double)
    fun remove(id: Int)
    fun noticeHeight(notice: NativeNotice, width: Double): Double
    /** [hidden] takes the controls out of sight; [covered] keeps a screen reader off everything under a full-screen page. */
    fun cover(hidden: Boolean, covered: Boolean)
    /** The pages to show, the first at the back, and the question over them, if any. */
    fun present(pages: List<NativeShownPage>, alert: NativeShownAlert?)
    /** [dark] for the pages, [controlsDark] for the controls over the view; [accent] is ARGB. */
    fun look(dark: Boolean, controlsDark: Boolean, accent: Int)
}

data class NativeShownPage(val id: Int, val page: NativePage)
data class NativeShownAlert(val id: Int, val alert: NativeAlert)

/** The Kotlin side of [NativeUi] on iOS. Swift reads what to draw through [host] and reports what the person does by id. */
class NativeUiBridge : NativeUi {
    var host: NativeUiHost? = null

    /** Hides the controls whatever the screens ask, while the launch splash covers the app. */
    internal var suppressed = false
        set(value) { if (field != value) { field = value; pushCover() } }

    private class Placed(val control: NativeControl, val frame: Rect, var onAction: (Int) -> Unit)
    private var last = 0
    private val placed = mutableMapOf<Int, Placed>()
    private val covers = mutableMapOf<Int, Boolean>()
    private val pages = LinkedHashMap<Int, NativePage>()
    private var alert: NativeShownAlert? = null
    private var onAnswer: (Boolean) -> Unit = {}
    private var shownLook: Triple<Boolean, Boolean, Int>? = null

    override fun newId() = ++last

    override fun place(id: Int, control: NativeControl, frame: Rect, onAction: (Int) -> Unit) {
        val before = placed[id]
        if (before != null && before.control == control && before.frame == frame) { before.onAction = onAction; return }
        placed[id] = Placed(control, frame, onAction)
        val (x, y) = frame.left.toDouble() to frame.top.toDouble()
        when (control) {
            is NativeButton -> host?.button(id, control, x, y, frame.width.toDouble(), frame.height.toDouble())
            is NativeNotice -> host?.notice(id, control, x, y, frame.width.toDouble(), frame.height.toDouble())
        }
    }

    override fun height(notice: NativeNotice, width: Float) = (host?.noticeHeight(notice, width.toDouble()) ?: 0.0).toFloat()

    override fun show(id: Int, page: NativePage) {
        val before = pages.put(id, page)
        if (before != page) pushPages()
    }

    override fun show(id: Int, alert: NativeAlert, onAnswer: (Boolean) -> Unit) {
        this.onAnswer = onAnswer
        val shown = NativeShownAlert(id, alert)
        if (this.alert != shown) { this.alert = shown; pushPages() }
    }

    override fun remove(id: Int) {
        if (placed.remove(id) != null) host?.remove(id)
        if (covers.remove(id) != null) pushCover()
        val page = pages.remove(id) != null
        val asked = alert?.id == id
        if (asked) { alert = null; onAnswer = {} }
        if (page || asked) pushPages()
    }

    override fun cover(id: Int, whole: Boolean) { covers[id] = whole; pushCover() }

    override fun look(dark: Boolean, controlsDark: Boolean, accent: Int) {
        val look = Triple(dark, controlsDark, accent)
        if (shownLook == look) return
        shownLook = look
        host?.look(dark, controlsDark, accent)
    }

    private fun pushCover() { host?.cover(suppressed || covers.isNotEmpty(), suppressed || covers.values.any { it }) }
    private fun pushPages() { host?.present(pages.map { (id, page) -> NativeShownPage(id, page) }, alert) }

    // Called by Swift.

    fun controlTapped(id: Int, action: Int) { placed[id]?.onAction?.invoke(action) }
    fun answered(id: Int, yes: Boolean) { if (alert?.id == id) onAnswer(yes) }
    fun pageClosed(id: Int) { pages[id]?.onClose?.invoke() }
    fun searched(id: Int, query: String) { pages[id]?.search?.onQuery?.invoke(query) }
    fun rowTapped(id: Int, row: String) { row(id, row)?.onTap?.invoke() }
    fun rowSwitched(id: Int, row: String, on: Boolean) { row(id, row)?.onSwitch?.invoke(on) }
    fun rowChose(id: Int, row: String, index: Int) { row(id, row)?.onChoose?.invoke(index) }
    fun rowTyped(id: Int, row: String, text: String) { row(id, row)?.onText?.invoke(text) }
    fun rowButton(id: Int, row: String) { row(id, row)?.onButton?.invoke() }
    fun rowDelete(id: Int, row: String) { row(id, row)?.onDelete?.invoke() }

    private fun row(id: Int, row: String) = pages[id]?.actions?.get(row)
}
