package com.androtv.remote

import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.PressGestureScope
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first

private val Mint = Color(0xFFA5E1CA)
private val Panel = Color(0xFF202A2A)
private val Background = Color(0xFF141B1B)
private val Control = Color(0xFF2A3734)
private val Muted = Color(0xFFADBDB8)

class MainActivity : ComponentActivity() {
    private var sharedLink by mutableStateOf<String?>(null)

    private fun receiveLink(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
            sharedLink = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
                .findAll(text.take(8192)).firstNotNullOfOrNull { webLink(it.value) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveLink(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receiveLink(intent)
        window.statusBarColor = android.graphics.Color.rgb(20, 27, 27)
        window.navigationBarColor = android.graphics.Color.rgb(20, 27, 27)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Mint, background = Background, surface = Panel,
                onSurface = Color(0xFFE4F0EC), onSurfaceVariant = Muted,
                secondaryContainer = Control, onSecondaryContainer = Color(0xFFE4F0EC)
            )) {
                RemoteScreen(applicationContext, lifecycle, { moveTaskToBack(true) }, sharedLink) { sharedLink = null }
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
private val play = TvKey("Play", android.view.KeyEvent.KEYCODE_MEDIA_PLAY, Icons.Default.PlayArrow)
private val pause = TvKey("Pause", android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, Icons.Default.Pause)

private data class StreamingApp(
    val name: String,
    val link: String,
    val accent: Color,
    val logo: Int? = null,
    val wordmark: Boolean = false
)

private val streamingApps = listOf(
    StreamingApp("YouTube", "https://www.youtube.com", Color(0xFFFF8A8A), R.drawable.youtube),
    StreamingApp("Prime Video", "https://app.primevideo.com", Color(0xFF8BD5FF), R.drawable.prime_video, wordmark = true),
    StreamingApp("Netflix", "netflix://", Color(0xFFFF778A), R.drawable.netflix),
    StreamingApp("HBO Max", "https://play.hbomax.com", Color(0xFFC9B5FF), R.drawable.hbo_max, wordmark = true)
)

@Composable
private fun RemoteScreen(context: Context, lifecycle: androidx.lifecycle.Lifecycle, minimizeRemote: () -> Unit, sharedLink: String?, clearSharedLink: () -> Unit) {
    val prefs = remember { context.getSharedPreferences("tvs-v3", Context.MODE_PRIVATE) }
    val settings = remember { context.getSharedPreferences("remote-settings", Context.MODE_PRIVATE) }
    val remote = remember { AndroidTv(context) }
    val ir = remember { InfraredTv(context) }
    var platformPicker by remember { mutableStateOf(false) }
    var irEditor by remember { mutableStateOf(false) }
    var irPresetsOpen by remember { mutableStateOf(false) }
    var extra by remember { mutableStateOf<ExtraTv?>(null) }
    val extraKeys = remember(extra) { Channel<TvKey>(capacity = 32) }
    val haptics = LocalHapticFeedback.current
    var typing by remember { mutableStateOf(false) }
    var keyboardEnabled by remember { mutableStateOf(false) }
    var editingShortcuts by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var swipe by remember { mutableStateOf(settings.getBoolean("swipe", false)) }
    var shortcuts by remember {
        mutableStateOf(runCatching {
            settings.getString("shortcuts", null)?.let { saved ->
                val json = org.json.JSONArray(saved)
                List(json.length()) { index ->
                    val item = json.getJSONArray(index)
                    val name = item.getString(0)
                    val url = item.getString(1)
                    streamingApps.firstOrNull { it.link == url } ?: StreamingApp(name, url, Mint)
                }
            }
        }.getOrNull() ?: streamingApps)
    }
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
    var showPause by remember { mutableStateOf(false) }
    var appLinksEnabled by remember { mutableStateOf(false) }
    val commands = remember { Channel<AndroidTv.Session.() -> Unit>(capacity = 32) }

    fun connect(address: String, pin: ByteArray, tls12Only: Boolean) {
        ready = false
        busy = true
        status = "Connecting…"
        error = null
        operation = scope.launch {
            var connection: AndroidTv.Session? = null
            try {
                for (attempt in 1..3) {
                    try {
                        withContext(Dispatchers.IO) { connection = remote.connect(address, pin, tls12Only) }
                        break
                    } catch (failure: java.io.IOException) {
                        if (failure is javax.net.ssl.SSLHandshakeException || attempt == 3) throw failure
                        status = "Reconnecting…"
                        delay(attempt * 750L)
                    }
                }
                val connected = checkNotNull(connection)
                session = connected
                withContext(Dispatchers.IO) {
                    connected.listen {
                        val canLaunchApps = connected.canLaunchApps
                        val canType = connected.canType
                        scope.launch {
                            if (session === connected) {
                                appLinksEnabled = canLaunchApps
                                keyboardEnabled = canType
                                settings.edit().putString("last-tv", address)
                                    .putString("last-platform", TvPlatform.ANDROID.name)
                                    .putString("name:$address", label).apply()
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
                withContext(NonCancellable + Dispatchers.IO) { runCatching { connection?.close() } }
                if (session === connection) session = null
                ready = false
                showPause = false
                appLinksEnabled = false
                keyboardEnabled = false
                typing = false
                busy = false
                status = "Disconnected"
                while (commands.tryReceive().isSuccess) { /* Drop commands queued for the old TV. */ }
            }
        }
    }

    fun select(address: String, name: String, pairAgain: Boolean) {
        extra?.close()
        extra = null
        ready = false
        showPause = false
        val previous = operation
        operation = scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { session?.close() }
                runCatching { pairing?.close() }
            }
            previous?.cancelAndJoin()
            pairing = null
            host = address
            label = if (name == address) settings.getString("name:$address", name) ?: name else name
            picker = false
            error = null
            val existing = prefs.getString(address, null)
            if (!pairAgain && existing != null) {
                connect(
                    address, Base64.decode(existing.removePrefix("tls12:"), Base64.NO_WRAP),
                    tls12Only = existing.startsWith("tls12:")
                )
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
                        is javax.net.ssl.SSLException -> {
                            val reason = generateSequence<Throwable>(exception) { it.cause }
                                .take(6).mapNotNull { failure ->
                                    failure.message?.lineSequence()?.lastOrNull { it.isNotBlank() }
                                }.lastOrNull()?.take(220)
                            if (reason.isNullOrBlank()) "Secure connection to the TV failed (TLS)."
                            else "TV secure connection failed: $reason"
                        }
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

    fun selectExtra(platform: TvPlatform, address: String, configureIr: Boolean = true) {
        val previous = operation
        operation = scope.launch {
            ready = false
            showPause = false
            busy = true
            platformPicker = false
            picker = false
            val oldExtra = extra
            extra = null
            withContext(Dispatchers.IO) {
                runCatching { oldExtra?.close() }
                runCatching { session?.close() }
            }
            previous?.cancelAndJoin()
            busy = true
            error = null
            appLinksEnabled = false
            keyboardEnabled = false
            host = address
            label = platform.title
            status = if (platform == TvPlatform.IR) "Setting up IR…" else "Approve the remote on your TV"
            var connected: ExtraTv? = null
            try {
                if (platform == TvPlatform.IR) {
                    check(ir.isOpen) { "This phone has no built-in IR emitter." }
                    connected = ir
                } else {
                    withContext(Dispatchers.IO) { connected = connectExtraTv(context, platform, address) }
                }
                extra = connected
                ready = true
                status = if (platform == TvPlatform.IR) ir.activePreset?.let { "${it.brand} · IR ready" } ?: "IR ready" else "Connected"
                settings.edit().putString("last-tv", address)
                    .putString("last-platform", platform.name).apply()
                if (platform == TvPlatform.IR && configureIr && ir.activePreset == null) irPresetsOpen = true
            } catch (exception: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { connected?.close() }
                throw exception
            } catch (exception: Exception) {
                status = "Disconnected"
                error = exception.message ?: "TV connection failed."
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(extra) {
        val connected = extra ?: return@LaunchedEffect
        while (connected.isOpen) {
            val action = withTimeoutOrNull(1000) { extraKeys.receive() } ?: continue
            try {
                val sent = withContext(Dispatchers.IO) { connected.key(action.code) }
                error = if (sent) null else "This IR setup has no ${action.label} command. Check IR setup."
                if (sent && action == play) showPause = true
                if (sent && (action == pause || action == home)) showPause = false
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                error = exception.message ?: "Could not send the command to the TV."
            }
        }
        connected.close()
        if (extra === connected) {
            extra = null
            ready = false
            showPause = false
            status = "Disconnected"
        }
    }

    LaunchedEffect(session, ready) {
        val connected = session ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        for (command in commands) {
            try {
                withContext(Dispatchers.IO) { connected.command() }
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
            runCatching { extra?.close() }
        }
    }

    fun reconnectSavedTv() {
        val last = settings.getString("last-tv", null) ?: saved.singleOrNull() ?: return
        val platform = TvPlatform.entries.firstOrNull { it.name == settings.getString("last-platform", null) }
            ?: TvPlatform.ANDROID
        if (platform == TvPlatform.ANDROID && prefs.contains(last)) {
            select(last, settings.getString("name:$last", last) ?: last, false)
        } else if (platform != TvPlatform.ANDROID) {
            selectExtra(platform, last, configureIr = false)
        }
    }

    val reconnect by rememberUpdatedState { reconnectSavedTv() }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START &&
                !ready && !busy && pairing == null && !picker && !platformPicker
            ) {
                reconnect()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(sharedLink) {
        if (sharedLink != null && !ready && !busy && host.isBlank() && saved.isEmpty()) picker = true
    }

    val press: (TvKey) -> Unit = { action ->
        if (ready && extra != null) {
            if (extraKeys.trySend(action).isSuccess) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } else if (ready && commands.trySend { key(action.code) }.isSuccess) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (action == play) showPause = true
            if (action == pause || action == home) showPause = false
        }
    }
    Surface(Modifier.fillMaxSize(), color = Background) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF202C2A), Background, Background))
            )
        ) {
            val wide = maxWidth >= 560.dp && maxWidth > maxHeight
            val compact = maxHeight < 680.dp
            val singleShortcutRow = !wide && maxHeight < 525.dp && maxWidth >= 300.dp
            val controlHeight = if (compact) 44.dp else 50.dp
            val header: @Composable () -> Unit = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalIconButton(onClick = minimizeRemote, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Minimize remote")
                        }
                        FilledTonalButton(
                            onClick = { picker = true },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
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
                    Spacer(Modifier.height(if (compact) 4.dp else 7.dp))
                    ConnectionStatus(status, ready, busy)
                    if (!ready && !busy && pairing == null && settings.contains("last-tv")) {
                        TextButton(onClick = ::reconnectSavedTv) { Text("Reconnect") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = ready && keyboardEnabled, onClick = { typing = true }) {
                            Text("Keyboard")
                        }
                        TextButton(onClick = {
                            swipe = !swipe
                            settings.edit().putBoolean("swipe", swipe).apply()
                        }) { Text(if (swipe) "Use D-pad" else "Use swipe") }
                        if (extra === ir) TextButton(onClick = { irPresetsOpen = true }) { Text("IR setup") }
                        else if (ready && extra == null) TextButton(onClick = { renaming = true }) { Text("Rename TV") }
                    }
                    if (sharedLink != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(enabled = ready && appLinksEnabled, onClick = {
                                if (commands.trySend { launchApp(sharedLink) }.isSuccess) clearSharedLink()
                            }) { Text("Send shared link to TV") }
                            TextButton(onClick = clearSharedLink) { Text("Dismiss") }
                        }
                    }
                    AnimatedVisibility(
                        visible = error != null,
                        enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                        exit = fadeOut(tween(120)) + shrinkVertically(tween(180))
                    ) {
                        Text(
                            error.orEmpty(), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 10.dp).fillMaxWidth()
                        )
                    }
                }

            }
            val navigation: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { pad ->
                val ringColor by animateColorAsState(
                    if (ready) Color(0xFF688778) else Color(0xFF394844),
                    animationSpec = tween(240), label = "D-pad outline"
                )
                if (swipe) {
                    SwipePad(ready, press, Modifier.size(pad))
                } else DirectionPadRing(
                    enabled = ready, onDirection = press, ringColor = ringColor,
                    modifier = Modifier.size(pad)
                ) { centerPressed ->
                    val centerFill by animateColorAsState(
                        when {
                            !ready -> Color(0xFF34413E)
                            centerPressed -> Color(0xFF598476)
                            else -> Color(0xFF3A5C50)
                        },
                        animationSpec = tween(110), label = "OK press"
                    )
                    Box(
                        modifier = Modifier.align(Alignment.Center).size(pad * 0.38f)
                            .background(centerFill, CircleShape)
                            .border(1.dp, ringColor, CircleShape)
                            .semantics {
                                role = Role.Button
                                if (ready) onClick {
                                    press(ok)
                                    true
                                } else disabled()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("OK", color = if (ready) Mint else Muted, style = MaterialTheme.typography.titleMedium)
                    }
                }

            }
            val controls: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RemoteButton(back, ready, press, Modifier.weight(1f).height(controlHeight))
                        RemoteButton(home, ready, press, Modifier.weight(1.3f).height(controlHeight), prominent = true)
                        RemoteButton(
                            if (showPause) pause else play, ready, press,
                            Modifier.weight(1f).height(controlHeight), prominent = showPause, animateIcon = true
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RemoteButton(mute, ready, press, Modifier.weight(0.8f).height(controlHeight))
                        RepeatingControl(quieter, ready, press, Modifier.weight(1f).height(controlHeight))
                        RepeatingControl(louder, ready, press, Modifier.weight(1f).height(controlHeight))
                    }
                    StreamingShortcuts(shortcuts, buttonHeight = controlHeight, singleRow = singleShortcutRow, enabled = ready && appLinksEnabled, onEdit = { editingShortcuts = true }) { app ->
                        if (ready && appLinksEnabled && commands.trySend { launchApp(app.link) }.isSuccess) {
                            showPause = false
                        }
                    }
                }
            }

            val margins = Modifier.padding(
                horizontal = if (compact) 12.dp else 20.dp,
                vertical = if (compact) 6.dp else 10.dp
            )
            if (wide) {
                Row(Modifier.fillMaxSize().then(margins), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        header()
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            navigation(minOf(maxWidth, maxHeight, 360.dp))
                        }
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { controls() }
                }
            } else {
                Column(
                    Modifier.align(Alignment.Center).widthIn(max = 440.dp).fillMaxSize().then(margins),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    header()
                    BoxWithConstraints(
                        Modifier.weight(1f).fillMaxWidth().padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        navigation(minOf(maxWidth, maxHeight, 360.dp))
                    }
                    controls()
                }
            }
        }
    }

    if (renaming) {
        var name by remember(host) { mutableStateOf(label) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename TV") },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("TV name") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && host.isNotBlank(), onClick = {
                    label = name.trim()
                    settings.edit().putString("name:$host", label).apply()
                    renaming = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } }
        )
    }
    if (typing) RemoteKeyboard(onClose = { typing = false }) { text ->
        if (ready && keyboardEnabled && commands.trySend { type(text) }.isSuccess) typing = false
    }
    if (editingShortcuts) ShortcutEditor(shortcuts.map { it.name to it.link }, { editingShortcuts = false }) { items ->
        shortcuts = items.map { (name, url) ->
            streamingApps.firstOrNull { it.link == url } ?: StreamingApp(name, url, Mint)
        }
        val json = org.json.JSONArray()
        items.forEach { (name, url) -> json.put(org.json.JSONArray(listOf(name, url))) }
        settings.edit().putString("shortcuts", json.toString()).apply()
        editingShortcuts = false
    }
    if (platformPicker) ExtraTvPicker(ir.isOpen, { platformPicker = false }) { platform, address -> selectExtra(platform, address) }
    if (irPresetsOpen) IrPresetPicker(
        ir, onClose = { irPresetsOpen = false },
        onManual = { irPresetsOpen = false; irEditor = true },
        onApply = { preset ->
            ir.usePreset(preset)
            status = "${preset.brand} · IR ready"
            error = null
            irPresetsOpen = false
        }
    )
    if (irEditor) IrCodeEditor(
        ir, listOf(power, up, down, left, right, ok, back, home, play, pause, mute, quieter, louder)
            .map { it.code to it.label }, onClose = { irEditor = false },
        onUseManual = {
            ir.usePreset(null)
            status = "Manual IR ready"
            error = null
        }
    )
    if (picker) DevicePicker(
        context, saved.associateWith { settings.getString("name:$it", it) ?: it }, activeHost = host.takeIf { ready }, activeLabel = label,
        onClose = { picker = false },
        onOther = { picker = false; platformPicker = true },
        onSelect = ::select
    )

    pairing?.let { pending ->
        fun dismiss() {
            if (busy) return
            pairing = null
            status = "Disconnected"
            scope.launch(Dispatchers.IO) { runCatching { pending.close() } }
        }
        val validCode = code.matches(Regex("[0-9A-F]{6}"))
        fun submitCode() {
            if (busy || !validCode) return
            busy = true
            error = null
            operation = scope.launch {
                try {
                    val pin = withContext(Dispatchers.IO) {
                        val confirmed = pending.confirm(code)
                        // The TV can close its pairing socket after acknowledging the PIN.
                        runCatching { pending.close() }
                        confirmed
                    }
                    pairing = null
                    val encodedPin = Base64.encodeToString(pin, Base64.NO_WRAP)
                    val savedPin = if (pending.tls12Only) "tls12:$encodedPin" else encodedPin
                    prefs.edit().putString(host, savedPin).apply()
                    saved = prefs.all.keys.sorted()
                    connect(host, pin, pending.tls12Only)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: IllegalArgumentException) {
                    busy = false
                    error = exception.message
                } catch (exception: Exception) {
                    android.util.Log.w("UniversalTvRemote", "TV PIN confirmation failed", exception)
                    withContext(Dispatchers.IO) { runCatching { pending.close() } }
                    pairing = null
                    busy = false
                    status = "Disconnected"
                    error = when (exception) {
                        is AndroidTv.PairingProtocolException -> exception.message
                        is java.net.SocketTimeoutException -> "The TV did not answer the PIN. Select the TV for a new code."
                        is java.io.EOFException -> "The TV closed pairing before confirming the PIN. Select the TV for a new code."
                        is javax.net.ssl.SSLException -> "The secure session ended during PIN confirmation. Select the TV for a new code."
                        else -> "PIN confirmation failed (${exception.javaClass.simpleName})."
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text("Pair your TV") },
            text = {
                val focus = remember { FocusRequester() }
                val keyboard = LocalSoftwareKeyboardController.current
                val window = LocalWindowInfo.current
                LaunchedEffect(pending, window) {
                    snapshotFlow { window.isWindowFocused }.first { it }
                    withFrameNanos { }
                    focus.requestFocus()
                    keyboard?.show()
                }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Enter the six characters shown on your TV.")
                    OutlinedTextField(
                        value = code,
                        onValueChange = { value ->
                            code = value.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(6)
                        },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = {
                            if (validCode && !busy) {
                                keyboard?.hide()
                                submitCode()
                            }
                        }),
                        label = { Text("TV code") }
                    )
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && validCode, onClick = ::submitCode) { Text("Pair") }
            },
            dismissButton = { TextButton(onClick = ::dismiss, enabled = !busy) { Text("Cancel") } }
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun DevicePicker(
    context: Context,
    saved: Map<String, String>,
    activeHost: String?,
    activeLabel: String,
    onClose: () -> Unit,
    onOther: () -> Unit,
    onSelect: (String, String, Boolean) -> Unit
) {
    val nsd = remember { context.getSystemService(NsdManager::class.java) }
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<Map<String, NsdServiceInfo>>(emptyMap()) }
    var address by remember { mutableStateOf("") }
    var resolving by remember { mutableStateOf(false) }
    var resolvingName by remember { mutableStateOf<String?>(null) }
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
            Column(
                Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    if (found.isEmpty() || !scanStatus.startsWith("Looking")) scanStatus else "Nearby TVs",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                found.toSortedMap().forEach { (name, service) ->
                    TvDeviceCard(
                        name = name,
                        detail = "Android TV / Google TV",
                        connected = activeHost != null && name == activeLabel,
                        loading = resolving && resolvingName == name,
                        enabled = !resolving,
                        onClick = {
                        resolvingName = name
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
                                        if (resolved == activeHost && resolved != null) onClose()
                                        else if (resolved != null) onSelect(resolved, name, false)
                                        else scanStatus = "TV address unavailable. Enter it manually."
                                    }
                                }
                            })
                        } catch (exception: Exception) {
                            resolving = false
                            scanStatus = "Could not resolve the TV. Enter its IP address."
                        }
                    })
                }
                if (saved.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("My TVs", style = MaterialTheme.typography.titleSmall)
                    saved.forEach { (ip, savedName) ->
                        TvDeviceCard(
                            name = if (activeHost == ip) activeLabel else savedName,
                            detail = "Paired device",
                            connected = activeHost == ip,
                            loading = false,
                            enabled = !resolving,
                            onClick = { if (activeHost == ip) onClose() else onSelect(ip, savedName, false) }
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = Color(0xFF465651))
                OutlinedButton(onClick = onOther, modifier = Modifier.fillMaxWidth()) {
                    Text("Samsung · LG · Infrared")
                }
                OutlinedTextField(
                    address, { address = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp), label = { Text("TV IPv4 address") }
                )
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
private fun TvDeviceCard(
    name: String,
    detail: String,
    connected: Boolean,
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (connected) Color(0xFF354B43) else Color(0xFF2B3633)
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(38.dp).background(Color(0xFF3E554C), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.Tv, contentDescription = null, tint = Mint, modifier = Modifier.size(21.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (loading) "Connecting…" else if (connected) "Connected" else detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (connected) Mint else colors.onSurfaceVariant
                )
            }
            when {
                loading -> CircularProgressIndicator(Modifier.size(18.dp), color = Mint, strokeWidth = 2.dp)
                connected -> Icon(Icons.Default.Check, contentDescription = null, tint = Mint)
                else -> Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
            }
        }
    }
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
private fun StreamingShortcuts(
    apps: List<StreamingApp>, buttonHeight: androidx.compose.ui.unit.Dp, singleRow: Boolean,
    enabled: Boolean, onEdit: () -> Unit, onLaunch: (StreamingApp) -> Unit
) {
    var page by remember { mutableIntStateOf(0) }
    val lastPage = ((apps.size - 1).coerceAtLeast(0)) / 4
    val currentPage = page.coerceAtMost(lastPage)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Streaming apps", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = Muted)
            if (lastPage > 0) {
                TextButton(enabled = currentPage > 0, onClick = { page = currentPage - 1 }) { Text("‹") }
                TextButton(enabled = currentPage < lastPage, onClick = { page = currentPage + 1 }) { Text("›") }
            }
            TextButton(onClick = onEdit) { Text("Edit") }
        }
        apps.drop(currentPage * 4).take(4).chunked(if (singleRow) 4 else 2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { app ->
                    val interactions = remember { MutableInteractionSource() }
                    FilledTonalButton(
                        onClick = { onLaunch(app) }, enabled = enabled, interactionSource = interactions,
                        modifier = Modifier.weight(1f).height(buttonHeight).pressFeedback(interactions, enabled),
                        shape = RoundedCornerShape(15.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = app.accent.copy(alpha = 0.15f), contentColor = app.accent,
                            disabledContainerColor = Panel, disabledContentColor = Muted
                        ),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        if (app.logo != null) Image(
                            painterResource(app.logo),
                            contentDescription = app.name.takeIf { app.wordmark || singleRow },
                            modifier = if (app.wordmark) Modifier.width(86.dp).height(30.dp)
                                else Modifier.size(24.dp),
                            alpha = if (enabled) 1f else 0.6f
                        )
                        if (app.logo == null || !app.wordmark && !singleRow) {
                            Spacer(Modifier.width(7.dp))
                            Text(app.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteButton(
    key: TvKey,
    enabled: Boolean,
    press: (TvKey) -> Unit,
    modifier: Modifier,
    prominent: Boolean = false,
    animateIcon: Boolean = false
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
        onClick = { press(key) },
        enabled = enabled,
        modifier = modifier.pressFeedback(interactions, enabled),
        interactionSource = interactions,
        shape = RoundedCornerShape(18.dp), contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = fill, contentColor = Color(0xFFE4F0EC),
            disabledContainerColor = fill, disabledContentColor = Color(0xFF9AA9A4)
        )
    ) {
        if (animateIcon) {
            Crossfade(targetState = key, animationSpec = tween(170), label = "Play or pause") { action ->
                Icon(action.icon, action.label, Modifier.size(25.dp))
            }
        } else {
            Icon(key.icon, key.label, Modifier.size(25.dp))
        }
    }
}

private fun ringDirection(point: Offset, center: Offset, radius: Float): TvKey? {
    val delta = point - center
    val distance = delta.getDistance()
    if (distance > radius) return null
    if (distance < radius * 0.38f) return ok
    return if (kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y)) {
        if (delta.x > 0) right else left
    } else {
        if (delta.y > 0) down else up
    }
}

@Composable
private fun DirectionPadRing(
    enabled: Boolean,
    onDirection: (TvKey) -> Unit,
    ringColor: Color,
    modifier: Modifier = Modifier,
    centerContent: @Composable BoxScope.(Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf<TvKey?>(null) }
    val send by rememberUpdatedState(onDirection)
    val highlight by animateColorAsState(
        if (pressed != null && pressed != ok && enabled) Mint.copy(alpha = 0.22f) else Color.Transparent,
        animationSpec = tween(100), label = "Direction sector"
    )
    var lastSector by remember { mutableStateOf(up) }
    Box(
        modifier
            .background(
                Brush.verticalGradient(listOf(Color(0xFF2A3733), Panel, Color(0xFF1A2323))),
                CircleShape
            )
            .border(1.dp, ringColor, CircleShape)
    ) {
        Canvas(
            Modifier.matchParentSize().pointerInput(enabled) {
                if (enabled) {
                    detectTapGestures(onPress = { point ->
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val radius = minOf(size.width, size.height) / 2f
                        val direction = ringDirection(point, center, radius)
                        if (direction != null) {
                            if (direction != ok) lastSector = direction
                            pressed = direction
                            try {
                                if (direction == ok) {
                                    if (tryAwaitRelease()) send(direction)
                                } else {
                                    repeatWhilePressed { send(direction) }
                                }
                            } finally {
                                pressed = null
                            }
                        }
                    })
                }
            }
        ) {
            val radius = size.minDimension / 2f
            val inner = radius * 0.38f
            val middle = (radius + inner) / 2f
            val start = when (lastSector) {
                right -> -45f
                down -> 45f
                left -> 135f
                else -> 225f
            }
            drawArc(
                color = highlight, startAngle = start, sweepAngle = 90f, useCenter = false,
                topLeft = center - Offset(middle, middle),
                size = Size(middle * 2f, middle * 2f),
                style = Stroke(width = radius - inner)
            )
            val diagonal = 0.70710678f
            for (x in listOf(-diagonal, diagonal)) {
                for (y in listOf(-diagonal, diagonal)) {
                    val unit = Offset(x, y)
                    drawLine(ringColor.copy(alpha = 0.42f), center + unit * inner, center + unit * radius, 1.dp.toPx())
                }
            }
        }
        val tint = if (enabled) Mint else Muted
        BoxWithConstraints(Modifier.matchParentSize()) {
            val inset = (maxWidth * 0.065f).coerceIn(2.dp, 24.dp)
            val icon = (maxWidth * 0.12f).coerceAtMost(34.dp)
            DirectionLabel(up, tint, enabled, onDirection, Modifier.align(Alignment.TopCenter).padding(top = inset).size(icon))
            DirectionLabel(down, tint, enabled, onDirection, Modifier.align(Alignment.BottomCenter).padding(bottom = inset).size(icon))
            DirectionLabel(left, tint, enabled, onDirection, Modifier.align(Alignment.CenterStart).padding(start = inset).size(icon))
            DirectionLabel(right, tint, enabled, onDirection, Modifier.align(Alignment.CenterEnd).padding(end = inset).size(icon))
        }
        centerContent(pressed == ok)
    }
}

@Composable
private fun DirectionLabel(
    key: TvKey,
    tint: Color,
    enabled: Boolean,
    onDirection: (TvKey) -> Unit,
    modifier: Modifier
) {
    Icon(
        key.icon, contentDescription = null, tint = tint,
        modifier = modifier.semantics {
            contentDescription = key.label
            role = Role.Button
            if (enabled) onClick {
                onDirection(key)
                true
            } else disabled()
        }
    )
}

private suspend fun PressGestureScope.repeatWhilePressed(action: () -> Unit) = coroutineScope {
    var repeated = false
    val repeat = launch {
        delay(380)
        while (isActive) {
            repeated = true
            action()
            delay(105)
        }
    }
    var released = false
    try {
        released = tryAwaitRelease()
    } finally {
        repeat.cancel()
    }
    if (released && !repeated) action()
}

@Composable
private fun RepeatingControl(
    action: TvKey, enabled: Boolean, onAction: (TvKey) -> Unit, modifier: Modifier
) {
    val send by rememberUpdatedState(onAction)
    var pressed by remember { mutableStateOf(false) }
    val color by animateColorAsState(
        if (pressed && enabled) Color(0xFF3E5A50) else if (enabled) Control else Panel,
        label = "Volume control"
    )
    Surface(
        modifier.pointerInput(enabled, action) {
            if (enabled) detectTapGestures(onPress = {
                pressed = true
                try { repeatWhilePressed { send(action) } } finally { pressed = false }
            })
        }.semantics {
            role = Role.Button
            contentDescription = action.label
            if (enabled) onClick { onAction(action); true } else disabled()
        },
        shape = RoundedCornerShape(18.dp), color = color
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(action.icon, null, tint = if (enabled) Mint else Muted)
        }
    }
}

@Composable
private fun SwipePad(enabled: Boolean, onAction: (TvKey) -> Unit, modifier: Modifier) {
    val send by rememberUpdatedState(onAction)
    Surface(
        modifier = modifier
            .pointerInput(enabled) { if (enabled) detectTapGestures(onTap = { send(ok) }) }
            .pointerInput(enabled) {
                if (enabled) {
                    var movement = Offset.Zero
                    detectDragGestures(
                        onDragStart = { movement = Offset.Zero },
                        onDragEnd = {
                            if (movement.getDistance() >= 12.dp.toPx()) {
                                val x = movement.x
                                val y = movement.y
                                send(if (kotlin.math.abs(x) > kotlin.math.abs(y)) {
                                    if (x > 0) right else left
                                } else if (y > 0) down else up)
                            }
                        }
                    ) { change, amount ->
                        change.consume()
                        movement += amount
                    }
                }
            }.semantics {
                contentDescription = "Swipe pad"
                role = Role.Button
                if (enabled) onClick { onAction(ok); true } else disabled()
            },
        shape = RoundedCornerShape(30.dp), color = Panel
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Swipe, null, tint = if (enabled) Mint else Muted)
                Text("Swipe to move · Tap for OK")
            }
        }
    }
}
