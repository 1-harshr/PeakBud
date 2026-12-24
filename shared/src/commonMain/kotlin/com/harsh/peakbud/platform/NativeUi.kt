package com.harsh.peakbud.platform

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.resources.*
import org.jetbrains.compose.resources.DrawableResource

/**
 * System controls and pages the platform draws in place of Compose ones: on iOS Liquid Glass buttons and notices over the
 * mountains, sheets, lists and alerts (iosApp/iosApp/NativeControls.swift and NativePages.swift). Provided through
 * [LocalNativeUi]; Android has none and draws its own Material components. State stays in Compose: a screen says what to
 * show, the platform draws it and reports back.
 */
@Stable
interface NativeUi {
    /** A number for one thing on screen, for as long as it is shown. */
    fun newId(): Int
    /** Shows [control] over the view at [frame] (dp, from the top left of the screen), or updates it. */
    fun place(id: Int, control: NativeControl, frame: Rect, onAction: (Int) -> Unit)
    /** How tall [notice] is when it is [width] wide, in dp. */
    fun height(notice: NativeNotice, width: Float): Float
    /** Shows [page] over the app, or on top of the pages already open, or updates it. */
    fun show(id: Int, page: NativePage)
    fun show(id: Int, alert: NativeAlert, onAnswer: (Boolean) -> Unit)
    /** Takes away whatever [id] is. */
    fun remove(id: Int)
    /** Something Compose draws covers the controls; [whole]: all of the screen, the tab bar too. */
    fun cover(id: Int, whole: Boolean)
    fun look(dark: Boolean, controlsDark: Boolean, accent: Int)
}

val LocalNativeUi = staticCompositionLocalOf<NativeUi?> { null }

sealed interface NativeControl
/** A round button. [symbol] is an SF Symbol name; [label] is what a screen reader says. */
data class NativeButton(val symbol: String, val label: String) : NativeControl
/** A short message with up to two actions (0 the main one, 1 [secondAction]) and a close button (2). */
data class NativeNotice(val text: String, val detail: String? = null, val action: String? = null, val secondAction: String? = null,
                        val closeLabel: String? = null) : NativeControl {
    companion object { const val ACTION = 0; const val SECOND = 1; const val CLOSE = 2 }
}
/** A question with two answers; [destructive] when yes takes something away. */
data class NativeAlert(val title: String, val message: String?, val confirm: String, val cancel: String, val destructive: Boolean)

/**
 * Leaves room for a system button here and has the platform draw it there. Returns false where there is none, so the
 * caller draws its own: `if (!NativeGlassButton(…)) IconButton(…)`.
 */
@Composable
fun NativeGlassButton(icon: DrawableResource, label: String, modifier: Modifier = Modifier, onClick: () -> Unit): Boolean {
    val ui = LocalNativeUi.current ?: return false
    Placed(ui, NativeButton(sfSymbol(icon), label), modifier.size(NativeButtonSize)) { onClick() }
    return true
}

/** Leaves room for [notice] here, as wide as it may be, and has the platform draw it. Returns false where there is none. */
@Composable
fun NativeNoticeCard(notice: NativeNotice, modifier: Modifier = Modifier, onAction: () -> Unit, onSecond: () -> Unit = {}, onClose: () -> Unit = {}): Boolean {
    val ui = LocalNativeUi.current ?: return false
    val fontScale = LocalDensity.current.fontScale  // measured again when the text size changes
    Placed(ui, notice, modifier.layout { measurable, limits ->
        val width = limits.maxWidth
        val height = if (fontScale > 0) ui.height(notice, width.toDp().value).dp.roundToPx() else 0
        val room = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(width, height))
        layout(width, height) { room.place(0, 0) }
    }) { when (it) { NativeNotice.ACTION -> onAction(); NativeNotice.SECOND -> onSecond(); else -> onClose() } }
    return true
}

@Composable
private fun Placed(ui: NativeUi, control: NativeControl, modifier: Modifier, onAction: (Int) -> Unit) {
    val id = remember(ui) { ui.newId() }
    val act by rememberUpdatedState(onAction)
    val density = LocalDensity.current.density
    var frame by remember { mutableStateOf<Rect?>(null) }
    Spacer(modifier.onGloballyPositioned { spot -> frame = spot.boundsInRoot().let { Rect(it.left / density, it.top / density, it.right / density, it.bottom / density) } })
    val shown = frame?.takeIf { it.width > 0 && it.height > 0 }
    SideEffect { shown?.let { ui.place(id, control, it) { index -> act(index) } } }
    DisposableEffect(ui) { onDispose { ui.remove(id) } }
}

/** While shown, the platform's own controls are out of sight; [whole] when all of the screen is covered. */
@Composable
fun NativeCover(whole: Boolean = false) {
    val ui = LocalNativeUi.current ?: return
    val id = remember(ui) { ui.newId() }
    DisposableEffect(ui, whole) { ui.cover(id, whole); onDispose { ui.remove(id) } }
}

/** Asks with a system alert. Returns false where there is none. */
@Composable
fun NativeConfirm(title: String, message: String?, confirm: String, cancel: String, destructive: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit): Boolean {
    val ui = LocalNativeUi.current ?: return false
    val id = remember(ui) { ui.newId() }
    val yes by rememberUpdatedState(onConfirm); val no by rememberUpdatedState(onDismiss)
    SideEffect { ui.show(id, NativeAlert(title, message, confirm, cancel, destructive)) { if (it) yes() else no() } }
    DisposableEffect(ui) { onDispose { ui.remove(id) } }
    return true
}

/** Shows a system page for as long as it is composed; [onClose] when the person closes it. Returns false where there is none. */
@Composable
fun NativePageSheet(title: String, onClose: () -> Unit, brief: Boolean = false, search: NativeSearch? = null, done: Boolean = false, content: NativePageBuilder.() -> Unit): Boolean {
    val ui = LocalNativeUi.current ?: return false
    val id = remember(ui) { ui.newId() }
    val page = nativePage(title, onClose, brief, search, done, content)
    SideEffect { ui.show(id, page) }
    DisposableEffect(ui) { onDispose { ui.remove(id) } }
    return true
}

/** Tells the platform's controls whether the app is dark (which may differ from the phone) and its accent colour; [overCamera]: they float over the camera. */
@Composable
fun NativeLook(overCamera: Boolean = false) {
    val ui = LocalNativeUi.current ?: return
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < .5f
    SideEffect { ui.look(dark, dark || overCamera, scheme.primary.toArgb()) }
}

/** The SF Symbol that means the same as one of the app's own icons. */
internal fun sfSymbol(icon: DrawableResource): String = when (icon) {
    Res.drawable.ic_settings -> "gearshape"
    Res.drawable.ic_search -> "magnifyingglass"
    Res.drawable.ic_share -> "square.and.arrow.up"
    Res.drawable.ic_fullscreen -> "arrow.up.left.and.arrow.down.right"
    Res.drawable.ic_fullscreen_exit -> "arrow.down.right.and.arrow.up.left"
    Res.drawable.ic_explore -> "location.north.circle"
    Res.drawable.ic_my_location -> "location"
    Res.drawable.ic_landscape -> "mountain.2"
    Res.drawable.ic_circle_view -> "circle.dashed"
    Res.drawable.ic_photo_camera -> "camera"
    Res.drawable.ic_info -> "info.circle"
    Res.drawable.ic_delete -> "trash"
    else -> error("no symbol for $icon")
}

/** The space between buttons side by side: discs of glass must not touch. Bare icons ([bare], Material's) need none. */
@Composable
fun buttonGap(bare: Dp = 0.dp): Dp = if (LocalNativeUi.current != null) 8.dp else bare

/** The way back at the top of a full-screen page: the platform's own arrow. */
@Composable
fun backIcon(): DrawableResource = if (LocalNativeUi.current != null) Res.drawable.ic_chevron_left else Res.drawable.ic_arrow_back

/** The platform's own share symbol. */
@Composable
fun shareIcon(): DrawableResource = if (LocalNativeUi.current != null) Res.drawable.ic_share_ios else Res.drawable.ic_share

/** The size of a floating button, the usual touch target. */
val NativeButtonSize: Dp = 48.dp
