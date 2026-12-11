package com.androtv.remote

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

// The remote protocol uses length-delimited protobuf messages.
internal object Wire {
    fun number(field: Int, value: Int) = bytes {
        writeVarint(field shl 3)
        writeVarint(value)
    }

    fun data(field: Int, value: ByteArray) = bytes {
        writeVarint((field shl 3) or 2)
        writeVarint(value.size)
        write(value)
    }

    fun string(field: Int, value: String) = data(field, value.toByteArray(Charsets.UTF_8))

    fun read(input: InputStream): ByteArray {
        val count = input.readVarint()
        require(count in 1..65536) { "Invalid TV message size" }
        return ByteArray(count).also { java.io.DataInputStream(input).readFully(it) }
    }

    fun write(output: OutputStream, message: ByteArray) {
        output.writeVarint(message.size)
        output.write(message)
        output.flush()
    }

    fun fields(message: ByteArray): Map<Int, Any> {
        val input = message.inputStream()
        val fields = mutableMapOf<Int, Any>()
        val reader = java.io.DataInputStream(input)
        while (input.available() > 0) {
            val tag = input.readVarint()
            require(tag ushr 3 > 0) { "Invalid TV field" }
            val value: Any = when (tag and 7) {
                0 -> input.readVarint()
                1 -> reader.readLong()
                2 -> {
                    val size = input.readVarint()
                    require(size in 0..input.available()) { "Incomplete TV message" }
                    ByteArray(size).also { reader.readFully(it) }
                }
                5 -> reader.readInt()
                else -> error("Unsupported TV message field")
            }
            fields[tag ushr 3] = value
        }
        return fields
    }

    private inline fun bytes(block: ByteArrayOutputStream.() -> Unit) =
        ByteArrayOutputStream().apply(block).toByteArray()

    private fun OutputStream.writeVarint(value: Int) {
        var remaining = value
        while (remaining ushr 7 != 0) {
            write((remaining and 127) or 128)
            remaining = remaining ushr 7
        }
        write(remaining)
    }

    private fun InputStream.readVarint(): Int {
        var value = 0
        for (shift in 0..63 step 7) {
            val byte = read()
            if (byte < 0) throw EOFException("TV closed the connection")
            if (shift < 32) value = value or ((byte and 127) shl shift)
            if (byte and 128 == 0) return value
        }
        error("Invalid TV message")
    }
}
