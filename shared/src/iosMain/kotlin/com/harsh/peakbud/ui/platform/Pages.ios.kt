package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import com.harsh.peakbud.platform.NativeCover
import com.harsh.peakbud.platform.SystemBarsEffect
import com.harsh.peakbud.platform.fullScreenDialogProperties
import com.harsh.peakbud.ui.theme.*

@Composable
internal actual fun FullScreenPage(onBack: () -> Unit, content: @Composable () -> Unit) {
    NativeCover(whole = true)
    Dialog(onDismissRequest = onBack, properties = fullScreenDialogProperties()) { content() }
}

@Composable
internal actual fun PagePane(onBack: () -> Unit, content: @Composable () -> Unit) = content()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal actual fun SettingsPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onBack, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background) {
        SystemBarsEffect(MaterialTheme.colorScheme.background.luminance() > .5f)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = TrailSpace.sheet).padding(bottom = TrailSpace.xl), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = TrailSpace.xs).semantics { heading() })
            content()
        }
    }
}

@Composable
internal actual fun PeakPanel(title: String, actions: List<PanelAction>, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) { content() }
    }, confirmButton = {
        Row { actions.forEach { TextButton(onClick = it.onClick) { Text(it.label) } } }
    })
}
