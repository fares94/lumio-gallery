package com.lumio.gallery.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.SecretKey

private const val CHUNK_BYTES = 64 * 1024
private const val FORMAT = 0x4C564632
private const val OVERHEAD = NONCE_BYTES + 16

internal class VaultOutput(
    output: OutputStream, private val key: SecretKey, private val name: String
) : OutputStream() {
    private val sink = DataOutputStream(output)
    private val buffer = ByteArray(CHUNK_BYTES)
    private var position = 0
    private var frame = 0
    private var closed = false

    init { sink.writeInt(FORMAT) }

    override fun write(value: Int) {
        check(!closed)
        buffer[position++] = value.toByte()
        if (position == buffer.size) emit()
    }

    override fun write(bytes: ByteArray, start: Int, length: Int) {
        check(!closed)
        var offset = start
        var left = length
        while (left > 0) {
            val chunk = minOf(left, buffer.size - position)
            bytes.copyInto(buffer, position, offset, offset + chunk)
            position += chunk
            offset += chunk
            left -= chunk
            if (position == buffer.size) emit()
        }
    }

    private fun emit() {
        val data = buffer.copyOf(position)
        val encrypted = try { seal(key, data, "$name:${frame++}") } finally { data.fill(0) }
        sink.writeInt(encrypted.size)
        sink.write(encrypted)
        position = 0
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            if (position > 0) emit()
            emit()
        } finally {
            buffer.fill(0)
            sink.close()
        }
    }
}

internal class VaultInput(
    private val source: DataInputStream, private val key: SecretKey, private val name: String
) : InputStream() {
    private var buffer = byteArrayOf()
    private var position = 0
    private var frame = 0
    private var finished = false

    init { check(source.readInt() == FORMAT) }

    private fun availableFrame(): Boolean {
        if (position < buffer.size) return true
        if (finished) return false
        buffer.fill(0)
        val size = source.readInt()
        check(size in OVERHEAD..CHUNK_BYTES + OVERHEAD)
        val encrypted = ByteArray(size).also(source::readFully)
        buffer = openSeal(key, encrypted, "$name:${frame++}")
        position = 0
        if (buffer.isEmpty()) {
            check(source.read() == -1)
            finished = true
        }
        return !finished
    }

    override fun read(): Int = if (availableFrame()) buffer[position++].toInt() and 255 else -1

    override fun read(target: ByteArray, start: Int, length: Int): Int {
        if (length == 0) return 0
        if (!availableFrame()) return -1
        val count = minOf(length, buffer.size - position)
        buffer.copyInto(target, start, position, position + count)
        position += count
        return count
    }

    override fun close() {
        buffer.fill(0)
        source.close()
    }
}
