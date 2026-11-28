package com.lumio.gallery.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val GCM = "AES/GCM/NoPadding"
internal const val NONCE_BYTES = 12
internal const val KEYSTORE = "AndroidKeyStore"

internal fun aesKey(alias: String, biometrics: Boolean = false, create: Boolean = true): SecretKey? =
    synchronized(DeviceKeys) {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return@synchronized it }
        if (!create) return@synchronized null
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
        if (biometrics) spec.setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            .setInvalidatedByBiometricEnrollment(true)
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec.build()) }.generateKey()
    }

internal fun encryptCipher(key: SecretKey): Cipher = Cipher.getInstance(GCM).apply { init(Cipher.ENCRYPT_MODE, key) }

internal fun decryptCipher(key: SecretKey, nonce: ByteArray): Cipher = Cipher.getInstance(GCM).apply {
    init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
}

internal fun seal(key: SecretKey, bytes: ByteArray, purpose: String): ByteArray =
    encryptCipher(key).let { cipher ->
        cipher.updateAAD(purpose.toByteArray())
        cipher.iv + cipher.doFinal(bytes)
    }

internal fun openSeal(key: SecretKey, bytes: ByteArray, purpose: String): ByteArray {
    require(bytes.size >= NONCE_BYTES + 16)
    return decryptCipher(key, bytes.copyOf(NONCE_BYTES)).let { cipher ->
        cipher.updateAAD(purpose.toByteArray())
        cipher.doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES)
    }
}

internal fun AtomicFile.hasContent(): Boolean = try {
    openRead().use { true }
} catch (e: FileNotFoundException) {
    if (baseFile.exists()) throw e
    false
}

internal fun AtomicFile.writeBytesSafely(bytes: ByteArray) {
    val output = startWrite()
    try {
        output.write(bytes)
        finishWrite(output)
    } catch (e: Exception) {
        failWrite(output)
        throw e
    }
}

internal object DeviceKeys {
    private val random = SecureRandom()
    fun random(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    @Synchronized
    fun protectedSecret(context: Context, alias: String, size: Int = 32): ByteArray {
        val envelope = AtomicFile(File(context.noBackupFilesDir, alias))
        if (envelope.hasContent()) {
            val key = checkNotNull(aesKey(alias, create = false))
            return openSeal(key, envelope.readFully(), alias)
        }
        val material = random(size)
        envelope.writeBytesSafely(seal(checkNotNull(aesKey(alias)), material, alias))
        return material
    }
}

internal class IndexEncryption(context: Context) {
    private val material = DeviceKeys.protectedSecret(context, "lumio_index_key_v1", 64)
    private val encryption = SecretKeySpec(material, 0, 32, "AES")
    private val authentication = SecretKeySpec(material, 32, 32, "HmacSHA256")
    private val mac = ThreadLocal.withInitial { Mac.getInstance("HmacSHA256").apply { init(authentication) } }

    fun lookup(domain: String, value: String): String =
        Base64.encodeToString(mac.get()!!.doFinal("$domain\u0000$value".toByteArray()), Base64.NO_WRAP)
    fun encode(domain: String, bytes: ByteArray) = seal(encryption, bytes, domain)
    fun decode(domain: String, bytes: ByteArray) = openSeal(encryption, bytes, domain)
}
