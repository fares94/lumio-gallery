package com.lumio.gallery.data

import android.content.Context
import android.graphics.BitmapFactory
import android.system.Os
import android.system.OsConstants
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

data class VaultEntry(val id: String, val name: String, val mime: String)

class PrivateVault internal constructor(private val context: Context, private val material: ByteArray) : AutoCloseable {
    private val legacy = directory(context, "private_vault")
    private val current = directory(context, "private_vault_v2").apply { mkdirs() }
    private var closed = false

    @Synchronized private fun key(): SecretKey {
        check(!closed)
        return SecretKeySpec(material, "AES")
    }

    @Synchronized internal fun wrap(cipher: Cipher): ByteArray {
        check(!closed)
        return cipher.doFinal(material)
    }

    @Synchronized override fun close() {
        material.fill(0)
        closed = true
    }

    private fun legacyKey(): SecretKey = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        .getKey("lumio_private_v1", null) as? SecretKey ?: error("Previous device key is unavailable")

    private fun open(file: File, previous: Boolean = false): InputStream {
        val input = DataInputStream(AtomicFile(file).openRead().buffered())
        try {
            if (!previous) return VaultInput(input, key(), file.name)
            check(input.readUnsignedByte() == NONCE_BYTES)
            val nonce = ByteArray(NONCE_BYTES).also(input::readFully)
            return CipherInputStream(input, decryptCipher(legacyKey(), nonce))
        } catch (e: Exception) {
            input.close()
            throw e
        }
    }

    private fun write(file: File, block: (OutputStream) -> Unit) {
        val temp = File.createTempFile(".vault-", ".tmp", current)
        try {
            temp.outputStream().buffered().use { out -> VaultOutput(out, key(), file.name).use(block) }
            java.io.RandomAccessFile(temp, "rw").use { it.fd.sync() }
            // Both live paths are on the same filesystem. Rename publishes the full ciphertext.
            check(temp.renameTo(file)) { "Could not commit encrypted file" }
        } finally {
            temp.delete()
        }
    }

    private fun publish(entry: VaultEntry, input: InputStream) {
        val data = File(current, "${entry.id}.data")
        val meta = File(current, "${entry.id}.meta")
        val checksum = MessageDigest.getInstance("SHA-256")
        write(data) { output ->
            val bytes = ByteArray(65536)
            var total = 0L
            while (true) {
                val count = input.read(bytes)
                if (count < 0) break
                total += count
                check(total <= 100L * 1024 * 1024) { "Private media must be smaller than 100 MB" }
                checksum.update(bytes, 0, count)
                output.write(bytes, 0, count)
            }
        }
        check(checksum.digest().contentEquals(digest(open(data)))) { "Encrypted copy verification failed" }
        write(meta) { out -> DataOutputStream(out).apply { writeUTF(entry.name); writeUTF(entry.mime); flush() } }
    }

    private fun digest(input: InputStream): ByteArray = input.use {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            sha.update(buffer, 0, count)
        }
        sha.digest()
    }

    private fun metadata(file: File, previous: Boolean = false): VaultEntry = open(file, previous).use {
        val input = DataInputStream(it)
        val entry = VaultEntry(file.nameWithoutExtension, input.readUTF(), input.readUTF())
        check(input.read() == -1)
        entry
    }

    fun add(item: MediaItem): VaultEntry = synchronized(fileLock) {
        val entry = VaultEntry(UUID.randomUUID().toString(), item.name, item.mime)
        try {
            val input = context.contentResolver.openInputStream(item.uri) ?: error("Cannot read media")
            input.use { publish(entry, it) }
            syncCurrentDirectory()
            entry
        } catch (e: Exception) {
            File(current, "${entry.id}.meta").delete()
            File(current, "${entry.id}.data").delete()
            throw e
        }
    }

    private fun syncCurrentDirectory() {
        val directory = Os.open(current.absolutePath, OsConstants.O_RDONLY or OsConstants.O_DIRECTORY, 0)
        try { Os.fsync(directory) } finally { Os.close(directory) }
    }

    fun migrateLegacy(): Int = synchronized(fileLock) {
        var remaining = 0
        for (file in legacy.listFiles().orEmpty().filter { it.extension == "meta" }) {
            val id = file.nameWithoutExtension
            val sourceData = File(legacy, "$id.data")
            val newMeta = File(current, "$id.meta")
            try {
                if (!newMeta.exists()) {
                    val entry = metadata(file, previous = true)
                    open(sourceData, previous = true).use { publish(entry, it) }
                } else {
                    metadata(newMeta)
                    digest(open(File(current, "$id.data")))
                }
                syncCurrentDirectory()
                if (file.delete()) sourceData.delete() else remaining++
            } catch (_: Exception) {
                // Preserve both original files on an authentication, storage or integrity error.
                remaining++
            }
        }
        remaining
    }

    fun list(): List<VaultEntry> = synchronized(fileLock) {
        current.listFiles().orEmpty().filter { it.extension == "meta" }.map(::metadataCurrent)
    }

    private fun metadataCurrent(file: File) = metadata(file)

    fun image(entry: VaultEntry): android.graphics.Bitmap? = open(File(current, "${entry.id}.data")).use {
        val bitmap = BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 })
        val buffer = ByteArray(8192)
        while (it.read(buffer) != -1) { /* Authenticate through the end frame. */ }
        bitmap
    }

    fun restore(entry: VaultEntry) = synchronized(fileLock) {
        val folder = if (entry.mime.startsWith("video/")) "Movies/Lumio" else "Pictures/Lumio"
        writeMedia(context, entry.name, entry.mime, folder) { out ->
            open(File(current, "${entry.id}.data")).use { it.copyTo(out) }
        }
        if (!File(current, "${entry.id}.meta").delete()) return@synchronized
        File(current, "${entry.id}.data").delete()
    }

    companion object {
        private val fileLock = Any()
        private fun directory(context: Context, name: String) = File(context.noBackupFilesDir, name)
        internal fun hasLegacyEntries(context: Context) =
            directory(context, "private_vault").listFiles().orEmpty().any { it.extension == "meta" }
        internal fun hasCurrentEntries(context: Context) =
            directory(context, "private_vault_v2").listFiles().orEmpty().any { it.extension == "meta" }
    }
}
