package com.harsh.peakbud.platform

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.*

/** A system button that opens a system menu. Taps reach it at once: it only covers its own small square, so the list still scrolls. */
@OptIn(ExperimentalForeignApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
actual fun NativeMenuButton(label: String, items: List<NativeMenuItem>, modifier: Modifier): Boolean {
    val now by rememberUpdatedState(items)
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    UIKitView(factory = {
        UIButton.buttonWithType(UIButtonTypeSystem).apply {
            setImage(UIImage.systemImageNamed("ellipsis"), UIControlStateNormal)
            tintColor = UIColor.secondaryLabelColor
            showsMenuAsPrimaryAction = true
        }
    }, modifier.size(NativeButtonSize), update = { button ->
        button.overrideUserInterfaceStyle = if (dark) UIUserInterfaceStyle.UIUserInterfaceStyleDark else UIUserInterfaceStyle.UIUserInterfaceStyleLight
        button.accessibilityLabel = label
        button.menu = UIMenu.menuWithTitle("", children = items.mapIndexed { index, item ->
            UIAction.actionWithTitle(item.title, UIImage.systemImageNamed(item.symbol), null) { now.getOrNull(index)?.onClick?.invoke() }.apply {
                var look: ULong = 0u
                if (!item.enabled) look = look or UIMenuElementAttributesDisabled
                if (item.destructive) look = look or UIMenuElementAttributesDestructive
                attributes = look
            }
        })
    }, properties = UIKitInteropProperties(interactionMode = UIKitInteropInteractionMode.NonCooperative, isNativeAccessibilityEnabled = true))
    return true
}
