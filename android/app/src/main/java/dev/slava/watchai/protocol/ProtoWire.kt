package dev.slava.watchai.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Lightweight Proto2 wire encoder/decoder supporting explicit zero defaults
 * and full unknown-field inspection for Xiaomi watch protobuf packets.
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun writeVarintField(fieldNumber: Int, value: Long) {
        writeVarintRaw(((fieldNumber shl 3) or 0).toLong())
        writeVarintRaw(value)
    }

    fun writeInt32Field(fieldNumber: Int, value: Int) {
        writeVarintField(fieldNumber, value.toLong() and 0xFFFFFFFFL)
    }

    fun writeSint32Field(fieldNumber: Int, value: Int) {
        val zigzag = ((value shl 1) xor (value shr 31)).toLong() and 0xFFFFFFFFL
        writeVarintField(fieldNumber, zigzag)
    }

    fun writeBoolField(fieldNumber: Int, value: Boolean) {
        writeVarintField(fieldNumber, if (value) 1L else 0L)
    }

    fun writeFloatField(fieldNumber: Int, value: Float) {
        writeVarintRaw(((fieldNumber shl 3) or 5).toLong())
        val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value).array()
        out.write(bytes)
    }

    fun writeBytesField(fieldNumber: Int, data: ByteArray) {
        writeVarintRaw(((fieldNumber shl 3) or 2).toLong())
        writeVarintRaw(data.size.toLong())
        out.write(data)
    }

    fun writeStringField(fieldNumber: Int, text: String) {
        writeBytesField(fieldNumber, text.toByteArray(StandardCharsets.UTF_8))
    }

    inline fun writeMessageField(fieldNumber: Int, block: ProtoWriter.() -> Unit) {
        val child = ProtoWriter()
        child.block()
        writeBytesField(fieldNumber, child.toByteArray())
    }

    private fun writeVarintRaw(value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write((v and 0x7F).toInt())
                return
            }
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

data class ProtoField(
    val number: Int,
    val wireType: Int,
    val varint: Long = 0L,
    val bytes: ByteArray = ByteArray(0),
    val fixed32: Int = 0,
    val fixed64: Long = 0L
) {
    fun asString(): String = String(bytes, StandardCharsets.UTF_8)

    fun asMessageOrNull(): ProtoMessage? = runCatching { ProtoWire.parse(bytes) }.getOrNull()
}

class ProtoMessage(val fields: List<ProtoField>) {
    fun firstVarint(fieldNumber: Int): Long? =
        fields.firstOrNull { it.number == fieldNumber && it.wireType == 0 }?.varint

    fun firstInt(fieldNumber: Int): Int? = firstVarint(fieldNumber)?.toInt()

    fun firstBytes(fieldNumber: Int): ByteArray? =
        fields.firstOrNull { it.number == fieldNumber && it.wireType == 2 }?.bytes

    fun firstString(fieldNumber: Int): String? =
        firstBytes(fieldNumber)?.let { String(it, StandardCharsets.UTF_8) }

    fun firstMessage(fieldNumber: Int): ProtoMessage? =
        firstBytes(fieldNumber)?.let { ProtoWire.parse(it) }

    fun allMessages(fieldNumber: Int): List<ProtoMessage> =
        fields.filter { it.number == fieldNumber && it.wireType == 2 }.mapNotNull { it.asMessageOrNull() }

    fun toPrettyString(depth: Int = 0): String {
        val sb = StringBuilder()
        sb.append("{")
        fields.forEachIndexed { idx, f ->
            if (idx > 0) sb.append(", ")
            sb.append(f.number).append(": ")
            when (f.wireType) {
                0 -> sb.append(f.varint)
                1 -> sb.append("0x").append(f.fixed64.toString(16))
                5 -> sb.append("0x").append(f.fixed32.toString(16))
                2 -> {
                    val nested = if (depth < 4 && f.bytes.isNotEmpty()) {
                        runCatching { ProtoWire.parse(f.bytes) }.getOrNull()
                    } else null
                    val printable = f.bytes.isNotEmpty() && isLikelyUtf8(f.bytes)
                    when {
                        printable -> sb.append('"').append(f.asString().replace("\n", "\\n")).append('"')
                        nested != null && nested.fields.isNotEmpty() -> sb.append(nested.toPrettyString(depth + 1))
                        else -> sb.append("hex(").append(f.bytes.joinToString("") { "%02x".format(it) }).append(")")
                    }
                }
            }
        }
        sb.append("}")
        return sb.toString()
    }

    private fun isLikelyUtf8(data: ByteArray): Boolean {
        val s = runCatching { String(data, StandardCharsets.UTF_8) }.getOrNull() ?: return false
        if (s.toByteArray(StandardCharsets.UTF_8).size != data.size) return false
        return s.all { ch -> ch == '\n' || ch == '\r' || ch == '\t' || !ch.isISOControl() }
    }
}

object ProtoWire {
    fun parse(data: ByteArray): ProtoMessage {
        val fields = mutableListOf<ProtoField>()
        var pos = 0
        while (pos < data.size) {
            val (tag, nextPos) = readVarint(data, pos)
            pos = nextPos
            val number = (tag ushr 3).toInt()
            val wireType = (tag and 0x07).toInt()
            if (number <= 0) throw IllegalArgumentException("Invalid proto field number: $number")
            when (wireType) {
                0 -> {
                    val (v, p) = readVarint(data, pos)
                    pos = p
                    fields.add(ProtoField(number, wireType, varint = v))
                }
                1 -> {
                    if (pos + 8 > data.size) throw IllegalArgumentException("Truncated fixed64")
                    val v = ByteBuffer.wrap(data, pos, 8).order(ByteOrder.LITTLE_ENDIAN).long
                    pos += 8
                    fields.add(ProtoField(number, wireType, fixed64 = v))
                }
                2 -> {
                    val (lenLong, p) = readVarint(data, pos)
                    pos = p
                    val len = lenLong.toInt()
                    if (len < 0 || pos + len > data.size) throw IllegalArgumentException("Truncated bytes")
                    val slice = data.copyOfRange(pos, pos + len)
                    pos += len
                    fields.add(ProtoField(number, wireType, bytes = slice))
                }
                5 -> {
                    if (pos + 4 > data.size) throw IllegalArgumentException("Truncated fixed32")
                    val v = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    pos += 4
                    fields.add(ProtoField(number, wireType, fixed32 = v))
                }
                else -> throw IllegalArgumentException("Unsupported wire type $wireType")
            }
        }
        return ProtoMessage(fields)
    }

    private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int> {
        var pos = start
        var value = 0L
        var shift = 0
        while (pos < data.size && shift < 64) {
            val b = data[pos++].toInt() and 0xFF
            value = value or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) {
                return value to pos
            }
            shift += 7
        }
        throw IllegalArgumentException("Malformed varint")
    }
}
