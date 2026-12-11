package com.androtv.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.security.auth.x500.X500Principal

internal object TlsIdentity {
    private const val entry = "remote-client"
    private const val wrappingAlias = "remote-identity-storage"
    private const val ivSize = 12

    @Synchronized
    fun load(context: Context): KeyStore.PrivateKeyEntry {
        val file = AtomicFile(File(context.noBackupFilesDir, "remote-identity-v3"))
        val wrappingKey = wrappingKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val store = KeyStore.getInstance("PKCS12")
        val password = charArrayOf()

        if (file.baseFile.exists()) {
            val stored = file.readFully()
            require(stored.size > ivSize) { "Invalid stored pairing identity" }
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(128, stored, 0, ivSize))
            val decoded = cipher.doFinal(stored, ivSize, stored.size - ivSize)
            try {
                store.load(decoded.inputStream(), password)
            } finally {
                decoded.fill(0)
            }
        } else {
            val random = SecureRandom()
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, random) }.generateKeyPair()
            val name = X500Principal("CN=Universal TV Remote")
            val now = System.currentTimeMillis()
            val day = 86_400_000L
            val certificate = JcaX509CertificateConverter().getCertificate(
                JcaX509v3CertificateBuilder(
                    name, BigInteger(128, random).setBit(127),
                    Date(now - day * 365), Date(now + day * 3650), name, pair.public
                ).build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
            )
            certificate.verify(pair.public)
            store.load(null, password)
            store.setKeyEntry(entry, pair.private, password, arrayOf(certificate))
            val serialized = java.io.ByteArrayOutputStream()
            store.store(serialized, password)
            val encoded = serialized.toByteArray()
            cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
            check(cipher.iv.size == ivSize)
            val encrypted = try {
                cipher.iv + cipher.doFinal(encoded)
            } finally {
                encoded.fill(0)
            }
            val output = file.startWrite()
            try {
                output.write(encrypted)
                file.finishWrite(output)
            } catch (failure: Exception) {
                file.failWrite(output)
                throw failure
            }
        }
        return store.getEntry(entry, KeyStore.PasswordProtection(password)) as KeyStore.PrivateKeyEntry
    }

    private fun wrappingKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(wrappingAlias, null) as? SecretKey
        if (existing != null) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(wrappingAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
    }
}
