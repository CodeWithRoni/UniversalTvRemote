package com.androtv.remote

import android.content.Context
import android.hardware.ConsumerIrManager
import android.net.Uri
import android.util.Base64
import org.java_websocket.client.WebSocketClient
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.handshake.ServerHandshake
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.X509TrustManager
import kotlin.math.roundToInt

internal enum class TvPlatform(val title: String) {
    ANDROID("Android TV / Google TV"), SAMSUNG("Samsung Tizen"), LG("LG webOS"), IR("Infrared (IR)")
}

internal interface ExtraTv : Closeable {
    val isOpen: Boolean
    fun key(code: Int): Boolean
}

internal data class IrSignal(val frequency: Int, val pattern: IntArray)

internal fun parsePronto(raw: String): IrSignal? {
    if (raw.length > 12000) return null
    val words = raw.trim().split(Regex("\\s+")).map {
        if (it.length != 4) return null
        it.toIntOrNull(16) ?: return null
    }
    if (words.size < 6 || words[0] != 0 || words[1] == 0) return null
    val count = (words[2] + words[3]) * 2
    if (count != words.size - 4 || count > 1024) return null
    val period = words[1] * 0.241246
    val frequency = (1_000_000 / period).roundToInt()
    if (frequency !in 20_000..100_000) return null
    val bursts = IntArray(count) { (words[it + 4] * period).roundToInt() }
    if (bursts.any { it <= 0 } || bursts.sumOf { it.toLong() } >= 2_000_000) return null
    return IrSignal(frequency, bursts)
}

internal class InfraredTv(context: Context) : ExtraTv {
    private val emitter = context.getSystemService(ConsumerIrManager::class.java)
    private val prefs = context.getSharedPreferences("ir-codes", Context.MODE_PRIVATE)
    override val isOpen: Boolean get() = emitter?.hasIrEmitter() == true
    val activePreset: IrPreset?
        get() = irPresets.firstOrNull { it.id == prefs.getString("preset", null) }

    fun usePreset(preset: IrPreset?) {
        prefs.edit().putString("preset", preset?.id).apply()
    }

    fun code(key: Int): String = prefs.getString("key:$key", "").orEmpty()
    fun save(key: Int, value: String) {
        require(value.isBlank() || parsePronto(value) != null)
        prefs.edit().putString("key:$key", value).apply()
    }

    override fun key(code: Int): Boolean {
        val preset = activePreset
        val signal = if (preset == null) parsePronto(code(code)) else preset.signals[code]
        signal ?: return false
        return transmit(signal)
    }

    fun transmit(signal: IrSignal): Boolean {
        val hardware = emitter ?: return false
        if (hardware.carrierFrequencies?.none { signal.frequency in it.minFrequency..it.maxFrequency } == true) {
            throw IOException("This phone cannot transmit the saved IR frequency.")
        }
        hardware.transmit(signal.frequency, signal.pattern)
        return true
    }

    override fun close() = Unit
}

internal fun connectExtraTv(context: Context, platform: TvPlatform, address: String): ExtraTv {
    require(platform == TvPlatform.SAMSUNG || platform == TvPlatform.LG)
    val prefs = context.getSharedPreferences("extra-tv-pairing", Context.MODE_PRIVATE)
    val prefix = "${platform.name}:$address:"
    val security = TvCertificate(prefs.getString(prefix + "certificate", null))
    val currentToken = prefs.getString(prefix + "token", null)
    val uri = when (platform) {
        TvPlatform.SAMSUNG -> {
            val name = Base64.encodeToString("Universal TV Remote".toByteArray(), Base64.NO_WRAP)
            val suffix = currentToken?.let { "&token=${Uri.encode(it)}" }.orEmpty()
            URI("wss://$address:8002/api/v2/channels/samsung.remote.control?name=${Uri.encode(name)}$suffix")
        }
        else -> URI("wss://$address:3001/")
    }
    val control = TvSocket(uri, security)
    var pointer: TvSocket? = null
    try {
        control.open()
        val token = if (platform == TvPlatform.SAMSUNG) {
            val response = control.reply { it.optString("event") == "ms.channel.connect" }
            response.optJSONObject("data")?.optString("token")?.takeIf { it.isNotBlank() } ?: currentToken
        } else {
            val permissions = JSONArray(listOf(
                "CONTROL_INPUT_JOYSTICK", "CONTROL_AUDIO", "CONTROL_POWER", "CONTROL_INPUT_MEDIA_PLAYBACK"
            ))
            val manifest = JSONObject().put("manifestVersion", 1).put("appVersion", "1.0")
                .put("permissions", permissions)
                .put("appId", "com.androtv.remote")
            val payload = JSONObject().put("pairingType", "PROMPT").put("manifest", manifest)
            currentToken?.let { payload.put("client-key", it) }
            control.send(JSONObject().put("id", "pair").put("type", "register").put("payload", payload).toString())
            val registered = control.reply { it.optString("type") == "registered" }
            val key = registered.getJSONObject("payload").getString("client-key")
            control.send(request("pointer", "com.webos.service.networkinput/getPointerInputSocket"))
            val result = control.reply { it.optString("id") == "pointer" && it.optString("type") == "response" }
            val target = URI(result.getJSONObject("payload").getString("socketPath"))
            require(target.scheme == "wss" && target.host == address && target.port == 3001) {
                "This LG TV did not provide a secure remote-control socket."
            }
            pointer = TvSocket(target, security).also { it.open() }
            key
        }
        prefs.edit().putString(prefix + "certificate", security.fingerprint)
            .putString(prefix + "token", token).apply()
        control.stopCollecting()
        pointer?.stopCollecting()
        return NetworkTv(platform, control, pointer)
    } catch (error: Exception) {
        pointer?.close()
        control.close()
        throw error
    }
}

private fun request(id: String, path: String) = JSONObject().put("id", id)
    .put("type", "request").put("uri", "ssap://$path").toString()

private class NetworkTv(
    private val platform: TvPlatform,
    private val control: TvSocket,
    private val pointer: TvSocket?
) : ExtraTv {
    private var requestId = 0L
    override val isOpen: Boolean get() = control.isOpen && pointer?.isOpen != false

    override fun key(code: Int): Boolean {
        if (!isOpen) throw IOException("The TV disconnected.")
        if (platform == TvPlatform.SAMSUNG) {
            val name = samsungKeys[code] ?: return false
            val params = JSONObject().put("Cmd", "Click").put("DataOfCmd", "KEY_$name")
                .put("Option", "false").put("TypeOfRemote", "SendRemoteKey")
            control.send(JSONObject().put("method", "ms.remote.control").put("params", params).toString())
        } else if (code == 26) {
            control.send(request("power-${++requestId}", "system/turnOff"))
        } else {
            val name = lgKeys[code] ?: return false
            checkNotNull(pointer).send("type:button\nname:$name\n\n")
        }
        return true
    }

    override fun close() {
        pointer?.close()
        control.close()
    }
}

private val samsungKeys = mapOf(
    3 to "HOME", 4 to "RETURN", 19 to "UP", 20 to "DOWN", 21 to "LEFT", 22 to "RIGHT",
    23 to "ENTER", 24 to "VOLUP", 25 to "VOLDOWN", 26 to "POWER",
    126 to "PLAY", 127 to "PAUSE", 164 to "MUTE"
)
private val lgKeys = samsungKeys + mapOf(4 to "BACK", 24 to "VOLUMEUP", 25 to "VOLUMEDOWN")

private class TvCertificate(initial: String?) : X509TrustManager {
    @Volatile var fingerprint: String? = initial
        private set
    override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    override fun checkClientTrusted(chain: Array<out X509Certificate>, auth: String) =
        throw CertificateException("Unexpected client certificate")

    @Synchronized override fun checkServerTrusted(chain: Array<out X509Certificate>, auth: String) {
        val peer = chain.firstOrNull() ?: throw CertificateException("TV certificate missing")
        val hash = MessageDigest.getInstance("SHA-256").digest(peer.publicKey.encoded)
        val received = Base64.encodeToString(hash, Base64.NO_WRAP)
        val remembered = fingerprint
        if (remembered != null && !MessageDigest.isEqual(remembered.toByteArray(), received.toByteArray())) {
            throw CertificateException("The TV certificate changed. Check the TV IP address.")
        }
        fingerprint = received
    }
}

private class TvSocket(uri: URI, certificate: TvCertificate) :
    WebSocketClient(uri, Draft_6455(), emptyMap(), 5000) {
    private val replies = LinkedBlockingQueue<String>(64)
    @Volatile private var collecting = true
    @Volatile private var failure: Exception? = null

    init {
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(certificate), null) }
        setSocketFactory(context.socketFactory)
    }

    override fun onSetSSLParameters(parameters: SSLParameters) {
        // These TVs present self-issued certificates without an IP address SAN.
        parameters.endpointIdentificationAlgorithm = null
    }

    override fun onOpen(handshake: ServerHandshake) = Unit
    override fun onMessage(message: String) { if (collecting && message.length < 65536) replies.offer(message) }
    override fun onClose(code: Int, reason: String, remote: Boolean) { replies.offer("") }
    override fun onError(error: Exception) { failure = error; replies.offer("") }

    fun open() {
        if (!connectBlocking(7, TimeUnit.SECONDS)) {
            throw IOException("Could not connect to the TV's secure WebSocket.", failure)
        }
    }

    fun stopCollecting() {
        collecting = false
        replies.clear()
    }

    fun reply(matches: (JSONObject) -> Boolean): JSONObject {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(35)
        while (true) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw IOException("The TV did not approve the remote in time.")
            val text = replies.poll(remaining, TimeUnit.NANOSECONDS)
                ?: throw IOException("The TV did not approve the remote in time.")
            if (text.isEmpty()) throw IOException("The TV closed the connection.", failure)
            val item = JSONObject(text)
            if (item.optString("type") == "error" ||
                item.optString("event") in setOf("ms.channel.unauthorized", "ms.channel.timeOut")
            ) throw IOException("The TV declined the remote. Approve it on the TV and retry.")
            if (matches(item)) return item
        }
    }
}
