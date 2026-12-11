package com.androtv.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import java.net.URI

internal fun webLink(value: String): String? {
    val candidate = value.trim()
    val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
    return candidate.takeIf {
        candidate.length <= 2048 && uri.scheme?.lowercase() in setOf("http", "https") &&
            uri.host != null && uri.rawUserInfo == null
    }
}

@Composable
internal fun RemoteKeyboard(onClose: () -> Unit, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    fun submit() { if (text.isNotBlank()) onSend(text) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("TV keyboard") },
        text = {
            val focus = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            val window = LocalWindowInfo.current
            LaunchedEffect(window) {
                snapshotFlow { window.isWindowFocused }.first { it }
                withFrameNanos { }
                focus.requestFocus()
                keyboard?.show()
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Select a text field on your TV first.")
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(500) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true, label = { Text("Text to send") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() })
                )
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = ::submit) { Text("Send text") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}

@Composable
internal fun ShortcutEditor(
    items: List<Pair<String, String>>,
    onClose: () -> Unit,
    onSave: (List<Pair<String, String>>) -> Unit
) {
    var draft by remember { mutableStateOf(items) }
    var name by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    val valid = webLink(link)?.takeIf { url -> draft.none { it.second == url } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Edit shortcuts") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                draft.forEachIndexed { index, item ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(item.first, Modifier.weight(1f))
                        TextButton(enabled = index > 0, onClick = {
                            draft = draft.toMutableList().apply { add(index - 1, removeAt(index)) }
                        }) { Text("Up") }
                        TextButton(onClick = { draft = draft.filterIndexed { i, _ -> i != index } }) { Text("Remove") }
                    }
                }
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Shortcut name") }, singleLine = true)
                OutlinedTextField(link, { link = it.take(2048) }, label = { Text("https:// app link") }, singleLine = true)
                TextButton(enabled = name.isNotBlank() && valid != null && draft.size < 16, onClick = {
                    valid?.let { draft = draft + (name.trim() to it) }
                    name = ""
                    link = ""
                }) { Text("Add shortcut") }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(draft) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}

@Composable
internal fun ExtraTvPicker(
    hasIr: Boolean,
    onClose: () -> Unit,
    onSelect: (TvPlatform, String) -> Unit
) {
    var platform by remember { mutableStateOf(TvPlatform.SAMSUNG) }
    var address by remember { mutableStateOf("") }
    val valid = address.trim().split('.').let { parts ->
        parts.size == 4 && parts.all { it.matches(Regex("[0-9]{1,3}")) && it.toInt() <= 255 }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Choose TV platform") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(TvPlatform.SAMSUNG, TvPlatform.LG, TvPlatform.IR).forEach { option ->
                    FilterChip(
                        selected = platform == option, onClick = { platform = option },
                        label = { Text(option.title) }
                    )
                }
                if (platform != TvPlatform.IR) {
                    OutlinedTextField(
                        address, { address = it.take(15) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("TV IPv4 address") }, singleLine = true
                    )
                    Text("Use the same Wi-Fi and approve the remote on your TV.")
                } else if (!hasIr) {
                    Text("This phone has no built-in IR emitter.", color = MaterialTheme.colorScheme.error)
                } else {
                    Text("Pick a brand preset, test it, and set up your buttons together.")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = if (platform == TvPlatform.IR) hasIr else valid,
                onClick = { onSelect(platform, address.trim()) }
            ) { Text(if (platform == TvPlatform.IR) "Use IR" else "Connect") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}

@Composable
internal fun IrCodeEditor(
    remote: InfraredTv,
    buttons: List<Pair<Int, String>>,
    onClose: () -> Unit,
    onUseManual: () -> Unit
) {
    var selected by remember { mutableStateOf(buttons.first()) }
    var code by remember { mutableStateOf(remote.code(selected.first)) }
    val valid = code.isBlank() || parsePronto(code) != null
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("IR button setup") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                buttons.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { button ->
                            FilterChip(
                                selected = selected == button,
                                onClick = {
                                    remote.save(selected.first, code.takeIf { valid } ?: remote.code(selected.first))
                                    selected = button
                                    code = remote.code(button.first)
                                },
                                label = { Text(button.second) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    code, { code = it.take(12000) },
                    label = { Text("Pronto Hex for ${selected.second}") },
                    isError = !valid, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                remote.save(selected.first, code)
                onUseManual()
                onClose()
            }) { Text("Use manual codes") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Done") } }
    )
}

@Composable
internal fun IrPresetPicker(
    remote: InfraredTv,
    onClose: () -> Unit,
    onManual: () -> Unit,
    onApply: (IrPreset) -> Unit
) {
    var selected by remember { mutableStateOf(remote.activePreset ?: irPresets.first()) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var tested by remember(selected) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun test(key: Int) {
        val signal = selected.signals[key] ?: return
        testing = true
        feedback = null
        scope.launch {
            try {
                val sent = withContext(Dispatchers.IO) { remote.transmit(signal) }
                if (sent) {
                    tested = true
                    feedback = "Did your TV respond? Use this preset if it did."
                } else feedback = "This phone could not send the IR signal."
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = e.message ?: "Could not send an IR signal."
            } finally {
                testing = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!testing) onClose() },
        title = { Text("Set up IR remote") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Choose your TV brand and point your phone at the TV.")
                irPresets.forEach { preset ->
                    FilterChip(
                        modifier = Modifier.fillMaxWidth(),
                        selected = preset == selected,
                        enabled = !testing,
                        onClick = { selected = preset; feedback = null },
                        label = { Text("${preset.brand} · ${preset.model}") }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !testing, onClick = { test(26) }) { Text("Test power") }
                    OutlinedButton(enabled = !testing, onClick = { test(24) }) { Text("Test volume") }
                }
                feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text("${selected.signals.size} buttons in this preset", style = MaterialTheme.typography.labelMedium)
                TextButton(enabled = !testing, onClick = onManual) { Text("Advanced: manual codes") }
            }
        },
        confirmButton = {
            TextButton(enabled = tested && !testing, onClick = { onApply(selected) }) { Text("Use this preset") }
        },
        dismissButton = { TextButton(enabled = !testing, onClick = onClose) { Text("Cancel") } }
    )
}
