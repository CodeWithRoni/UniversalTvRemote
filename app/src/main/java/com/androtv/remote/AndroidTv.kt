package com.androtv.remote

import android.content.Context
import java.io.Closeable
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

internal class AndroidTv(context: Context) {
    private val alias = "remote-client"
    private val identity by lazy { TlsIdentity.load(context) }

    private fun socket(host: String, port: Int, pin: ByteArray?): SSLSocket {
        return try {
            openSocket(host, port, pin, tls12Only = false)
        } catch (firstFailure: SSLHandshakeException) {
            try {
                openSocket(host, port, pin, tls12Only = true)
            } catch (fallbackFailure: java.io.IOException) {
                firstFailure.addSuppressed(fallbackFailure)
                throw firstFailure
            }
        }
    }

    private fun openSocket(host: String, port: Int, pin: ByteArray?, tls12Only: Boolean): SSLSocket {
        val credentials = identity
        val manager = object : X509ExtendedKeyManager() {
            override fun getClientAliases(type: String?, issuers: Array<out java.security.Principal>?) = arrayOf(alias)
            override fun getServerAliases(type: String?, issuers: Array<out java.security.Principal>?) = null
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) = alias
            override fun chooseServerAlias(type: String?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) = null
            override fun getPrivateKey(name: String?) = credentials.privateKey
            override fun getCertificateChain(name: String?) = arrayOf(credentials.certificate as X509Certificate)
        }
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<out X509Certificate>, auth: String) {
                throw CertificateException("Unexpected client connection")
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>, auth: String) {
                val cert = chain.firstOrNull() ?: throw CertificateException("TV certificate missing")
                // The first connection authenticates the RSA key using the on-screen pairing code.
                if (pin != null && !MessageDigest.isEqual(pin, fingerprint(cert))) {
                    throw CertificateException("TV identity changed. Pair the TV again.")
                }
            }
        }
        val context = SSLContext.getInstance("TLS").apply {
            init(arrayOf(manager), arrayOf(trust), null)
        }
        return (context.socketFactory.createSocket() as SSLSocket).also {
            try {
                it.connect(InetSocketAddress(host, port), 4000)
                it.soTimeout = 10000
                if (tls12Only) it.enabledProtocols = arrayOf("TLSv1.2")
                it.startHandshake()
            } catch (exception: Exception) {
                runCatching { it.close() }
                throw exception
            }
        }
    }

    fun beginPairing(host: String): Pairing {
        return try {
            startPairing(host, tls12Only = false)
        } catch (firstFailure: SSLException) {
            // TLS 1.3 peers can report certificate rejection during the first application read.
            try {
                startPairing(host, tls12Only = true)
            } catch (fallbackFailure: java.io.IOException) {
                fallbackFailure.addSuppressed(firstFailure)
                throw fallbackFailure
            }
        }
    }

    private fun startPairing(host: String, tls12Only: Boolean): Pairing {
        val channel = openSocket(host, 6467, null, tls12Only)
        try {
            val encoding = Wire.number(1, 3) + Wire.number(2, 6)
            exchange(channel, 10, Wire.string(1, "atvremote") + Wire.string(2, "Universal TV Remote"), 11)
            exchange(channel, 20, Wire.data(1, encoding) + Wire.number(3, 1), 20)
            exchange(channel, 30, Wire.data(1, encoding) + Wire.number(2, 1), 31)
            val peer = channel.session.peerCertificates.first() as X509Certificate
            return Pairing(channel, peer, tls12Only)
        } catch (exception: Exception) {
            runCatching { channel.close() }
            throw exception
        }
    }

    inner class Pairing(
        private val channel: SSLSocket,
        private val tv: X509Certificate,
        val tls12Only: Boolean
    ) : Closeable {
        fun confirm(code: String): ByteArray {
            require(code.matches(Regex("[0-9a-fA-F]{6}"))) { "Enter the six characters shown on the TV." }
            val clientKey = identity.certificate.publicKey as RSAPublicKey
            val tvKey = tv.publicKey as RSAPublicKey
            val digest = MessageDigest.getInstance("SHA-256")
            for (key in listOf(clientKey, tvKey)) {
                digest.update(key.modulus.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
                digest.update(key.publicExponent.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
            }
            digest.update(code.drop(2).chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            val secret = digest.digest()
            require(secret.first() == code.take(2).toInt(16).toByte()) { "That code does not match. Check the TV and try again." }
            exchange(channel, 40, Wire.data(1, secret), 41)
            return fingerprint(tv)
        }

        override fun close() = channel.close()
    }

    fun connect(host: String, pin: ByteArray, tls12Only: Boolean) =
        Session(if (tls12Only) openSocket(host, 6466, pin, true) else socket(host, 6466, pin))

    class Session(private val channel: SSLSocket) : Closeable {
        private val appLinkFeature = 1 shl 9
        private val imeFeature = 1 shl 2
        private var features = 1 or 2 or 32 or 64 or appLinkFeature or imeFeature
        val canType: Boolean get() = features and imeFeature != 0
        @Volatile private var imeCounters = Pair(0, 0)
        val canLaunchApps: Boolean get() = features and appLinkFeature != 0
        private val output by lazy { channel.outputStream }
        private val input by lazy { channel.inputStream }

        fun listen(onReady: () -> Unit) {
            val deadline = android.os.SystemClock.elapsedRealtime() + 10000
            var ready = false
            while (!channel.isClosed) {
                if (!ready && android.os.SystemClock.elapsedRealtime() > deadline) error("TV did not start the remote session")
                val fields = Wire.fields(Wire.read(input))
                when {
                    1 in fields -> {
                        features = features and ((nested(fields, 1)[1] as? Int) ?: 0)
                        check(features and 2 != 0) { "This TV does not accept remote keys" }
                        val device = Wire.number(3, 1) + Wire.string(4, "1") +
                            Wire.string(5, "com.androtv.remote") + Wire.string(6, "0.1.0")
                        send(1, Wire.number(1, features) + Wire.data(2, device))
                    }
                    2 in fields -> send(2, Wire.number(1, features))
                    8 in fields -> send(9, Wire.number(1, (nested(fields, 8)[1] as? Int) ?: 0))
                    20 in fields -> {
                        val input = nested(fields, 20)
                        val app = (input[1] as? ByteArray)?.let(Wire::fields)
                        val field = (input[2] as? ByteArray)?.let(Wire::fields)
                        val counters = imeCounters
                        imeCounters = Pair(app?.get(1) as? Int ?: counters.first, field?.get(1) as? Int ?: counters.second)
                    }
                    22 in fields -> {
                        val field = (nested(fields, 22)[2] as? ByteArray)?.let(Wire::fields)
                        (field?.get(1) as? Int)?.let { imeCounters = Pair(imeCounters.first, it) }
                    }
                    21 in fields -> {
                        val batch = nested(fields, 21)
                        val counters = imeCounters
                        imeCounters = Pair(batch[1] as? Int ?: counters.first, batch[2] as? Int ?: counters.second)
                    }
                    40 in fields && !ready -> {
                        ready = true
                        channel.soTimeout = 95000
                        onReady()
                    }
                }
            }
        }

        fun key(code: Int) = send(10, Wire.number(1, code) + Wire.number(2, 3))

        fun type(text: String) {
            check(canType)
            val (app, field) = imeCounters
            val value = Wire.number(1, text.length) + Wire.number(2, text.length) + Wire.string(3, text)
            val edit = Wire.number(1, 1) + Wire.data(2, value)
            send(21, Wire.number(1, app) + Wire.number(2, field) + Wire.data(3, edit))
        }

        fun launchApp(link: String) {
            check(canLaunchApps) { "TV does not support opening app links" }
            send(90, Wire.string(1, link))
        }

        @Synchronized private fun send(field: Int, message: ByteArray) {
            Wire.write(output, Wire.data(field, message))
        }

        private fun nested(fields: Map<Int, Any>, field: Int) = Wire.fields(fields.getValue(field) as ByteArray)

        override fun close() = channel.close()
    }

    private fun exchange(channel: SSLSocket, field: Int, payload: ByteArray, expected: Int) {
        val request = Wire.number(1, 2) + Wire.number(2, 200) + Wire.data(field, payload)
        Wire.write(channel.outputStream, request)
        val response = Wire.fields(Wire.read(channel.inputStream))
        if (response[2] != 200 || expected !in response) {
            throw PairingProtocolException("TV pairing response ${response[2] ?: "missing"} at step $field.")
        }
    }

    class PairingProtocolException(message: String) : java.io.IOException(message)

    private fun fingerprint(certificate: X509Certificate) =
        MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded)
}
