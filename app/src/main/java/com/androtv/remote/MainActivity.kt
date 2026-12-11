package com.androtv.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

private val Mint = Color(0xFFB5F5DC)
private val Panel = Color(0xFF242829)
private val Background = Color(0xFF141718)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(20, 23, 24)
        window.navigationBarColor = android.graphics.Color.rgb(20, 23, 24)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Mint, background = Background, surface = Panel)) {
                RemoteScreen(applicationContext)
            }
        }
    }
}

private data class TvKey(val label: String, val code: Int, val icon: ImageVector)
private val up = TvKey("Up", 19, Icons.Default.KeyboardArrowUp)
private val down = TvKey("Down", 20, Icons.Default.KeyboardArrowDown)
private val left = TvKey("Left", 21, Icons.Default.KeyboardArrowLeft)
private val right = TvKey("Right", 22, Icons.Default.KeyboardArrowRight)
private val ok = TvKey("OK", 23, Icons.Default.Check)
private val back = TvKey("Back", 4, Icons.Default.ArrowBack)
private val home = TvKey("Home", 3, Icons.Default.Home)
private val power = TvKey("Power", 26, Icons.Default.PowerSettingsNew)
private val quieter = TvKey("Volume down", 25, Icons.Default.Remove)
private val louder = TvKey("Volume up", 24, Icons.Default.Add)
private val mute = TvKey("Mute", 164, Icons.Default.VolumeOff)
private val playback = TvKey("Play or pause", 85, Icons.Default.PlayArrow)

@Composable
private fun RemoteScreen(context: Context) {
    val prefs = remember { context.getSharedPreferences("tvs", Context.MODE_PRIVATE) }
    val remote = remember { AndroidTv() }
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(prefs.all.keys.sorted()) }
    var host by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("No TV connected") }
    var error by remember { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var pairing by remember { mutableStateOf<AndroidTv.Pairing?>(null) }
    var session by remember { mutableStateOf<AndroidTv.Session?>(null) }
    var busy by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf<Job?>(null) }
    val keys = remember { Channel<Int>(capacity = 32) }

    fun connect(address: String, pin: ByteArray) {
        ready = false
        busy = true
        status = "Connecting…"
        error = null
        operation = scope.launch {
            var connection: AndroidTv.Session? = null
            try {
                withContext(Dispatchers.IO) { connection = remote.connect(address, pin) }
                val connected = checkNotNull(connection)
                session = connected
                withContext(Dispatchers.IO) {
                    connected.listen {
                        scope.launch {
                            if (session === connected) {
                                ready = true
                                busy = false
                                status = "Connected"
                            }
                        }
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                error = if (exception is javax.net.ssl.SSLHandshakeException) {
                    "The TV could not be authenticated. Pair it again from Add TV."
                } else {
                    "Connection ended. Check that your TV is on and on the same network."
                }
            } finally {
                runCatching { connection?.close() }
                if (session === connection) session = null
                ready = false
                busy = false
                status = "Disconnected"
                while (keys.tryReceive().isSuccess) { /* Drop keys queued for the old TV. */ }
            }
        }
    }

    fun select(address: String, name: String, pairAgain: Boolean) {
        val previous = operation
        operation = scope.launch {
            session?.close()
            previous?.cancelAndJoin()
            if (pairing != null) pairing?.close()
            pairing = null
            host = address
            label = name
            picker = false
            error = null
            val existing = prefs.getString(address, null)
            if (!pairAgain && existing != null) {
                connect(address, Base64.decode(existing, Base64.NO_WRAP))
            } else {
                busy = true
                status = "Waiting for TV…"
                var pending: AndroidTv.Pairing? = null
                try {
                    withContext(Dispatchers.IO) { pending = remote.beginPairing(address) }
                    code = ""
                    pairing = pending
                    pending = null
                    status = "Enter the code on your TV"
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    status = "Disconnected"
                    error = "Pairing could not start. Check the TV address and Remote Service."
                } finally {
                    runCatching { pending?.close() }
                    busy = false
                }
            }
        }
    }

    LaunchedEffect(session, ready) {
        val connected = session ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        for (key in keys) {
            try {
                withContext(Dispatchers.IO) { connected.key(key) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                connected.close()
                break
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { session?.close() }
            runCatching { pairing?.close() }
        }
    }

    val press: (TvKey) -> Unit = { key -> if (ready) keys.trySend(key.code) }
    Surface(Modifier.fillMaxSize(), color = Background) {
        BoxWithConstraints {
            val pad = (maxWidth.coerceAtMost(360.dp) - 48.dp).coerceAtLeast(0.dp)
            Column(
                Modifier.widthIn(max = 440.dp).fillMaxWidth().align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Tv, null, tint = Mint)
                    Spacer(Modifier.width(12.dp))
                    Text("TV Remote", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { picker = true }, enabled = !busy) { Text("Add TV") }
                }
                Spacer(Modifier.height(14.dp))
                Surface(shape = RoundedCornerShape(24.dp), color = Panel, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label.ifBlank { "Select a TV" }, style = MaterialTheme.typography.titleMedium)
                            Text(status, color = if (ready) Mint else Color(0xFFBDC8C6))
                        }
                        RemoteButton(power, ready, press)
                    }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 14.dp))
                }
                Spacer(Modifier.height(30.dp))
                Box(Modifier.size(pad).background(Panel, CircleShape)) {
                    RemoteButton(up, ready, press, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
                    RemoteButton(down, ready, press, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
                    RemoteButton(left, ready, press, Modifier.align(Alignment.CenterStart).padding(start = 8.dp))
                    RemoteButton(right, ready, press, Modifier.align(Alignment.CenterEnd).padding(end = 8.dp))
                    FilledIconButton(
                        onClick = { press(ok) }, enabled = ready,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Mint, contentColor = Background),
                        modifier = Modifier.align(Alignment.Center).size((pad / 3).coerceAtMost(96.dp))
                    ) { Text("OK", style = MaterialTheme.typography.titleMedium) }
                }
                Spacer(Modifier.height(24.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    LabeledControl(back, ready, press)
                    LabeledControl(home, ready, press)
                    LabeledControl(playback, ready, press, "Play / Pause")
                }
                Spacer(Modifier.height(24.dp))
                Surface(shape = RoundedCornerShape(24.dp), color = Panel, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(10.dp), horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RemoteButton(quieter, ready, press)
                        Text("Volume")
                        RemoteButton(louder, ready, press)
                        VerticalDivider(Modifier.height(28.dp))
                        RemoteButton(mute, ready, press)
                    }
                }
            }
        }
    }

    if (picker) DevicePicker(context, saved, onClose = { picker = false }, onSelect = ::select)

    pairing?.let { pending ->
        fun dismiss() {
            if (busy) return
            pending.close()
            pairing = null
            status = "Disconnected"
        }
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text("Pair your TV") },
            text = {
                Column {
                    Text("Enter the six characters shown on your TV.")
                    OutlinedTextField(
                        value = code, onValueChange = { code = it.take(6) }, singleLine = true,
                        enabled = !busy, label = { Text("TV code") }
                    )
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && code.matches(Regex("[0-9a-fA-F]{6}")), onClick = {
                    busy = true
                    error = null
                    operation = scope.launch {
                        try {
                            val pin = withContext(Dispatchers.IO) { pending.confirm(code) }
                            pending.close()
                            pairing = null
                            prefs.edit().putString(host, Base64.encodeToString(pin, Base64.NO_WRAP)).apply()
                            saved = prefs.all.keys.sorted()
                            connect(host, pin)
                        } catch (exception: CancellationException) {
                            throw exception
                        } catch (exception: IllegalArgumentException) {
                            busy = false
                            error = exception.message
                        } catch (exception: Exception) {
                            pending.close()
                            pairing = null
                            busy = false
                            status = "Disconnected"
                            error = "Pairing expired or was declined. Open Add TV and try again."
                        }
                    }
                }) { Text("Pair") }
            },
            dismissButton = { TextButton(onClick = ::dismiss, enabled = !busy) { Text("Cancel") } }
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun DevicePicker(context: Context, saved: List<String>, onClose: () -> Unit, onSelect: (String, String, Boolean) -> Unit) {
    val nsd = remember { context.getSystemService(NsdManager::class.java) }
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<Map<String, NsdServiceInfo>>(emptyMap()) }
    var address by remember { mutableStateOf("") }
    var resolving by remember { mutableStateOf(false) }
    var scanStatus by remember { mutableStateOf("Looking for Android TV and Google TV…") }
    DisposableEffect(nsd) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                scope.launch { scanStatus = "Discovery unavailable. Enter the TV IP address." }
            }
            override fun onStopDiscoveryFailed(type: String, errorCode: Int) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                scope.launch { found = found + (service.serviceName to service) }
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                scope.launch { found = found - service.serviceName }
            }
        }
        try {
            nsd.discoverServices("_androidtvremote2._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (exception: Exception) {
            scanStatus = "Discovery unavailable. Enter the TV IP address."
        }
        onDispose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    val manual = address.trim()
    val validAddress = manual.split('.').let { parts ->
        parts.size == 4 && parts.all { it.all { char -> char in '0'..'9' } && (it.toIntOrNull() ?: -1) in 0..255 }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add TV") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Text(scanStatus)
                found.toSortedMap().forEach { (name, service) ->
                    TextButton(enabled = !resolving, onClick = {
                        resolving = true
                        try {
                            nsd.resolveService(service, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                                    scope.launch {
                                        resolving = false
                                        scanStatus = "Could not reach the TV. Try its IP address."
                                    }
                                }

                                override fun onServiceResolved(info: NsdServiceInfo) {
                                    scope.launch {
                                        resolving = false
                                        val resolved = info.host?.hostAddress
                                        if (resolved != null) onSelect(resolved, name, false)
                                        else scanStatus = "TV address unavailable. Enter it manually."
                                    }
                                }
                            })
                        } catch (exception: Exception) {
                            resolving = false
                            scanStatus = "Could not resolve the TV. Enter its IP address."
                        }
                    }) { Text(name) }
                }
                if (saved.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("My TVs", style = MaterialTheme.typography.titleSmall)
                    saved.forEach { ip ->
                        TextButton(enabled = !resolving, onClick = { onSelect(ip, ip, false) }) { Text(ip) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(address, { address = it }, singleLine = true, label = { Text("TV IPv4 address") })
                if (validAddress && manual in saved) {
                    TextButton(enabled = !resolving, onClick = { onSelect(manual, manual, true) }) { Text("Pair again") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = validAddress && !resolving, onClick = { onSelect(manual, manual, false) }) { Text("Connect") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}

@Composable
private fun RemoteButton(key: TvKey, enabled: Boolean, press: (TvKey) -> Unit, modifier: Modifier = Modifier) {
    FilledTonalIconButton(onClick = { press(key) }, enabled = enabled, modifier = modifier.size(48.dp)) {
        Icon(key.icon, key.label)
    }
}

@Composable
private fun LabeledControl(key: TvKey, enabled: Boolean, press: (TvKey) -> Unit, label: String = key.label) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        RemoteButton(key, enabled, press)
        Spacer(Modifier.height(5.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
