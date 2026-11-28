package com.lumio.gallery.data

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private const val PIN_ALIAS = "lumio_vault_pin_pepper_v1"
private const val BIO_ALIAS = "lumio_vault_biometric_v2"
private const val PIN_SALT_BYTES = 16
private const val PIN_ROUNDS = 600_000

internal class VaultAccess(private val context: Context) {
    private val pin = AtomicFile(File(context.noBackupFilesDir, "vault_pin_v2"))
    private val bio = AtomicFile(File(context.noBackupFilesDir, "vault_bio_v2"))
    private val attempts = context.getSharedPreferences("lumio_vault_attempts", Context.MODE_PRIVATE)

    fun hasPin() = pin.hasContent()
    fun hasBiometrics() = bio.hasContent()

    private fun derive(value: String, salt: ByteArray): SecretKeySpec {
        val pepper = DeviceKeys.protectedSecret(context, PIN_ALIAS)
        val spec = PBEKeySpec(value.toCharArray(), salt + pepper, PIN_ROUNDS, 256)
        pepper.fill(0)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            SecretKeySpec(bytes, "AES").also { bytes.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }

    private fun storePin(value: String, key: ByteArray) {
        require(value.length in 8..16 && value.all { it in '0'..'9' }) { "Use 8–16 digits" }
        val salt = DeviceKeys.random(PIN_SALT_BYTES)
        pin.writeBytesSafely(salt + seal(derive(value, salt), key, PIN_ALIAS))
    }

    private fun unlockKey(value: String): ByteArray {
        val now = System.currentTimeMillis()
        check(now >= attempts.getLong("until", 0)) { "Wait before trying another PIN" }
        val count = (attempts.getInt("failures", 0) + 1).coerceAtMost(20)
        val delay = if (count < 5) 0L else (30_000L shl (count - 5).coerceAtMost(7)).coerceAtMost(3_600_000L)
        check(attempts.edit().putInt("failures", count).putLong("until", now + delay).commit())
        val envelope = pin.readFully()
        val salt = envelope.copyOf(PIN_SALT_BYTES)
        val key = try {
            openSeal(derive(value, salt), envelope.copyOfRange(PIN_SALT_BYTES, envelope.size), PIN_ALIAS)
        } catch (_: javax.crypto.AEADBadTagException) {
            error("Incorrect PIN")
        }
        check(attempts.edit().clear().commit())
        return key
    }

    fun unlock(value: String, create: Boolean): PrivateVault = synchronized(lock) {
        if (!create) return@synchronized PrivateVault(context, unlockKey(value))
        check(!hasPin() && !PrivateVault.hasCurrentEntries(context)) { "The existing album PIN is required" }
        val key = DeviceKeys.random(32)
        try {
            storePin(value, key)
            PrivateVault(context, key.copyOf())
        } finally {
            key.fill(0)
        }
    }

    fun change(old: String, replacement: String) = synchronized(lock) {
        val key = unlockKey(old)
        try { storePin(replacement, key) } finally { key.fill(0) }
    }

    fun enrollmentCipher(): Cipher = synchronized(lock) {
        // Keep the old enrollment until a replacement is successfully authenticated.
        encryptCipher(checkNotNull(aesKey(BIO_ALIAS, biometrics = true)))
    }

    fun biometricCipher(): Cipher {
        val data = bio.readFully()
        return decryptCipher(checkNotNull(aesKey(BIO_ALIAS, biometrics = true, create = false)), data.copyOf(NONCE_BYTES))
            .apply { updateAAD(BIO_ALIAS.toByteArray()) }
    }

    fun enableBiometrics(vault: PrivateVault, cipher: Cipher) = synchronized(lock) {
        cipher.updateAAD(BIO_ALIAS.toByteArray())
        bio.writeBytesSafely(cipher.iv + vault.wrap(cipher))
    }

    fun openBiometrics(cipher: Cipher): PrivateVault {
        val data = bio.readFully()
        val key = cipher.doFinal(data, NONCE_BYTES, data.size - NONCE_BYTES)
        return PrivateVault(context, key)
    }

    fun disableBiometrics() = synchronized(lock) {
        bio.delete()
        KeyStore.getInstance(KEYSTORE).apply { load(null); deleteEntry(BIO_ALIAS) }
    }

    private companion object { val lock = Any() }
}
