package com.harsh.peakbud.ui.simple

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.harsh.peakbud.data.settings.Hint
import com.harsh.peakbud.platform.AppGraph
import com.harsh.peakbud.platform.NativeConfirm
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext

/**
 * Offers Classic once, after a good while in Basic (CLASSIC_OFFER_MINUTES). Counts while the app is in front of the
 * person and [counting]; asks when next [free], so never over the camera or something they opened.
 */
@Composable
internal fun ClassicOffer(counting: Boolean, free: Boolean, onTry: () -> Unit) {
    val settings = AppGraph.settings
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val due by remember(settings) { settings.classicOfferDue.catch { emit(false) } }.collectAsState(initial = false)
    var asking by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settings, lifecycle, counting) {
        if (counting) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(60_000)
                runCatching { settings.addBasicMinute() }.onFailure { if (it is CancellationException) throw it; Telemetry.error("basic minutes write", it) }
            }
        }
    }
    LaunchedEffect(due, free) {
        if (!due || !free) return@LaunchedEffect
        asking = true
        // Noted as it shows, not when answered, so it never comes twice. The note itself ends [due] and with it this effect.
        withContext(NonCancellable) { runCatching { settings.markHintSeen(Hint.TRY_CLASSIC) }.onFailure { Telemetry.error("classic offer write", it) } }
    }
    if (!asking) return
    val strings = rememberTrailStrings()
    fun answer(yes: Boolean) { asking = false; Telemetry.event("classic_offer", "accepted" to yes); if (yes) onTry() }
    if (!NativeConfirm(strings(Str.try_classic_title), strings(Str.try_classic_body), strings(Str.try_classic_action), strings(Str.not_now), destructive = false,
            onConfirm = { answer(true) }, onDismiss = { answer(false) })) AlertDialog(onDismissRequest = { answer(false) }, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(strings(Str.try_classic_title)) }, text = { Text(strings(Str.try_classic_body)) },
        confirmButton = { TextButton(onClick = { answer(true) }) { Text(strings(Str.try_classic_action)) } },
        dismissButton = { TextButton(onClick = { answer(false) }) { Text(strings(Str.not_now)) } })
}
