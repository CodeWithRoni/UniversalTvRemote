package com.androtv.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

private val Mint = Color(0xFFA5E1CA)
private val Panel = Color(0xFF202A2A)
private val Background = Color(0xFF141B1B)
private val Control = Color(0xFF2A3734)
private val Muted = Color(0xFFADBDB8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(20, 27, 27)
        window.navigationBarColor = android.graphics.Color.rgb(20, 27, 27)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Mint, background = Background, surface = Panel,
                onSurface = Color(0xFFE4F0EC), onSurfaceVariant = Muted,
                secondaryContainer = Control, onSecondaryContainer = Color(0xFFE4F0EC)
            )) {
                RemoteScreen(applicationContext, ::finish)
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
private val quieter = TvKey("Volume down", 25, Icons.Default.VolumeDown)
private val louder = TvKey("Volume up", 24, Icons.Default.VolumeUp)
private val mute = TvKey("Mute", 164, Icons.Default.VolumeOff)
private val playback = TvKey("Play or pause", 85, Icons.Default.PlayArrow)

@Composable
private fun RemoteScreen(context: Context, closeRemote: () -> Unit) {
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
                    android.util.Log.w("UniversalTvRemote", "Pairing failed before PIN entry", exception)
                    error = when (exception) {
                        is AndroidTv.PairingProtocolException -> exception.message
                        is javax.net.ssl.SSLException -> "Secure connection to the TV failed (TLS)."
                        is java.net.SocketTimeoutException -> "TV pairing timed out. Keep the TV awake and retry."
                        is java.net.ConnectException, is java.net.NoRouteToHostException ->
                            "Could not reach the TV pairing service on port 6467."
                        is java.security.GeneralSecurityException ->
                            "Could not initialize the phone's remote pairing key."
                        is java.io.EOFException -> "The TV closed pairing before displaying a code."
                        else -> "Pairing could not start (${exception.javaClass.simpleName})."
                    }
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
        BoxWithConstraints(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF202C2A), Background, Background))
            )
        ) {
            val pad = minOf(maxWidth - 48.dp, (maxHeight * 0.53f).coerceAtLeast(210.dp), 360.dp)
                .coerceAtLeast(0.dp)
            Column(
                Modifier.widthIn(max = 440.dp).fillMaxWidth().align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = (maxHeight - 32.dp).coerceAtLeast(0.dp))
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalIconButton(onClick = closeRemote, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Close remote")
                        }
                        FilledTonalButton(
                            onClick = { picker = true },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = Mint, contentColor = Color(0xFF102922)
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Icon(Icons.Default.Tv, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                label.ifBlank { "Select TV" }, modifier = Modifier.weight(1f, fill = false),
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
                        }
                        RemoteButton(power, ready, press, Modifier.size(48.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                    ConnectionStatus(status, ready, busy)
                    AnimatedVisibility(
                        visible = error != null,
                        enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                        exit = fadeOut(tween(120)) + shrinkVertically(tween(180))
                    ) {
                        Text(
                            error.orEmpty(), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 10.dp).fillMaxWidth()
                        )
                    }
                }

                val ringColor by animateColorAsState(
                    if (ready) Color(0xFF688778) else Color(0xFF394844),
                    animationSpec = tween(240), label = "D-pad outline"
                )
                Box(
                    Modifier.padding(vertical = 22.dp).size(pad)
                        .background(
                            Brush.verticalGradient(listOf(Color(0xFF2A3733), Panel, Color(0xFF1A2323))),
                            CircleShape
                        )
                        .border(1.dp, ringColor, CircleShape)
                ) {
                    val directionSize = (pad * 0.23f).coerceIn(44.dp, 80.dp)
                    val inset = pad * 0.045f
                    DirectionButton(up, ready, press, Modifier.align(Alignment.TopCenter).padding(top = inset).size(directionSize))
                    DirectionButton(down, ready, press, Modifier.align(Alignment.BottomCenter).padding(bottom = inset).size(directionSize))
                    DirectionButton(left, ready, press, Modifier.align(Alignment.CenterStart).padding(start = inset).size(directionSize))
                    DirectionButton(right, ready, press, Modifier.align(Alignment.CenterEnd).padding(end = inset).size(directionSize))
                    val centerPress = remember { MutableInteractionSource() }
                    FilledTonalButton(
                        onClick = { press(ok) }, enabled = ready, shape = CircleShape,
                        interactionSource = centerPress,
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF3A5C50), contentColor = Mint,
                            disabledContainerColor = Color(0xFF34413E)
                        ),
                        modifier = Modifier.align(Alignment.Center).size(pad * 0.38f)
                            .pressFeedback(centerPress, ready).border(1.dp, ringColor, CircleShape)
                    ) { Text("OK", style = MaterialTheme.typography.titleMedium) }
                }

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RemoteButton(back, ready, press, Modifier.weight(1f).height(58.dp))
                        RemoteButton(home, ready, press, Modifier.weight(1.3f).height(58.dp), prominent = true)
                        RemoteButton(playback, ready, press, Modifier.weight(1f).height(58.dp))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RemoteButton(mute, ready, press, Modifier.weight(0.8f).height(56.dp))
                        RemoteButton(quieter, ready, press, Modifier.weight(1f).height(56.dp))
                        RemoteButton(louder, ready, press, Modifier.weight(1f).height(56.dp))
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
                                        val resolved = if (android.os.Build.VERSION.SDK_INT >= 34) {
                                            val addresses = info.hostAddresses
                                            (addresses.firstOrNull { it is java.net.Inet4Address }
                                                ?: addresses.firstOrNull())?.hostAddress
                                        } else {
                                            info.host?.hostAddress
                                        }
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
private fun ConnectionStatus(status: String, ready: Boolean, busy: Boolean) {
    val dot by animateColorAsState(
        if (ready) Mint else Muted, animationSpec = tween(200), label = "Connection indicator"
    )
    Surface(shape = CircleShape, color = Color(0xFF283431)) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(11.dp), color = Mint, strokeWidth = 1.5.dp)
            } else {
                Box(Modifier.size(7.dp).background(dot, CircleShape))
            }
            Crossfade(targetState = status, animationSpec = tween(180), label = "Connection status") { message ->
                Text(message, color = dot, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun Modifier.pressFeedback(interactions: MutableInteractionSource, enabled: Boolean): Modifier {
    val pressed by interactions.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (enabled && pressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "Remote button press"
    )
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

@Composable
private fun RemoteButton(
    key: TvKey,
    enabled: Boolean,
    press: (TvKey) -> Unit,
    modifier: Modifier,
    prominent: Boolean = false
) {
    val interactions = remember { MutableInteractionSource() }
    val fill by animateColorAsState(
        targetValue = when {
            !enabled -> Panel
            prominent -> Color(0xFF39574C)
            else -> Control
        },
        animationSpec = tween(180), label = "Remote control surface"
    )
    FilledTonalButton(
        onClick = { press(key) }, enabled = enabled, modifier = modifier.pressFeedback(interactions, enabled),
        interactionSource = interactions,
        shape = RoundedCornerShape(18.dp), contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = fill, contentColor = Color(0xFFE4F0EC),
            disabledContainerColor = fill, disabledContentColor = Color(0xFF9AA9A4)
        )
    ) {
        Icon(key.icon, key.label, Modifier.size(25.dp))
    }
}

@Composable
private fun DirectionButton(key: TvKey, enabled: Boolean, press: (TvKey) -> Unit, modifier: Modifier) {
    val interactions = remember { MutableInteractionSource() }
    val tint by animateColorAsState(
        if (enabled) Mint else Color(0xFF94A29D), animationSpec = tween(180), label = "Direction key tint"
    )
    IconButton(
        onClick = { press(key) }, enabled = enabled, modifier = modifier.pressFeedback(interactions, enabled),
        interactionSource = interactions,
        colors = IconButtonDefaults.iconButtonColors(contentColor = tint, disabledContentColor = tint)
    ) {
        Icon(key.icon, key.label, Modifier.size(34.dp))
    }
}
