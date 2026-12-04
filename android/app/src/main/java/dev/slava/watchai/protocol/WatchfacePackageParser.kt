package dev.slava.watchai.protocol

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipInputStream
import kotlin.math.ceil

data class ParsedWatchface(
    val id: String,
    val name: String,
    val magicHex: String,
    val isGen2Magic: Boolean,
    val bytes: ByteArray,
    val md5: ByteArray
)

object WatchfacePackageParser {
    const val MASS_TYPE_WATCHFACE = 16

    fun parse(rawBytes: ByteArray, fallbackFileName: String = "watchface.bin"): Result<ParsedWatchface> {
        return runCatching {
            val bytes = unwrapZipIfNeeded(rawBytes)
            require(bytes.size >= 128) { "Файл слишком маленький (${bytes.size} Б)" }
            require(bytes[0] == 0x5A.toByte() && bytes[1] == 0xA5.toByte()) {
                val head = bytes.take(4).joinToString("") { "%02x".format(it) }
                "Неверная сигнатура файла ($head != 5aa5...). Поддерживаются только .bin / .face для Xiaomi/Redmi Watch."
            }

            val isGen2 = bytes[2] == 0x34.toByte() && bytes[3] == 0x12.toByte()
            val magicHex = bytes.take(4).joinToString(" ") { "%02X".format(it) }
            val md5 = MessageDigest.getInstance("MD5").digest(bytes)

            val id = extractWatchfaceId(bytes) ?: fallbackNumericId(md5)
            val name = extractWatchfaceName(bytes)
                ?.takeIf { it.isNotBlank() }
                ?: fallbackFileName.substringBeforeLast('.').ifBlank { "Custom $id" }

            ParsedWatchface(
                id = id,
                name = name,
                magicHex = magicHex,
                isGen2Magic = isGen2,
                bytes = bytes,
                md5 = md5
            )
        }
    }

    private fun unwrapZipIfNeeded(rawBytes: ByteArray): ByteArray {
        if (rawBytes.size < 4 || rawBytes[0] != 0x50.toByte() || rawBytes[1] != 0x4B.toByte()) {
            return rawBytes
        }
        ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
            var fallbackEntryBytes: ByteArray? = null
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) continue
                val data = zis.readBytes()
                if (data.size >= 128 && data[0] == 0x5A.toByte() && data[1] == 0xA5.toByte()) {
                    return data
                }
                if (entry.name.endsWith(".bin", ignoreCase = true) ||
                    entry.name.endsWith(".face", ignoreCase = true)
                ) {
                    fallbackEntryBytes = data
                }
            }
            if (fallbackEntryBytes != null) return fallbackEntryBytes
        }
        throw IllegalArgumentException("ZIP-архив не содержит бинарный файл циферблата (5A A5)")
    }

    private fun extractWatchfaceId(bytes: ByteArray): String? {
        // Primary Xiaomi Gen2 header ID sits at offset 0x28 as null-terminated ASCII digits
        readAsciiString(bytes, 0x28, 24)?.let { candidate ->
            val digits = Regex("\\d{6,14}").find(candidate)?.value
            if (digits != null) return digits
        }
        // Fallback scan in 0x20..0x48 (matches AstroBox resutils)
        val region = readPrintableScan(bytes, 0x20, 0x48)
        return Regex("\\d{6,14}").find(region)?.value
    }

    private fun extractWatchfaceName(bytes: ByteArray): String? {
        return readAsciiString(bytes, 0x68, 64)
    }

    private fun readAsciiString(bytes: ByteArray, offset: Int, maxLen: Int): String? {
        if (offset >= bytes.size) return null
        val end = minOf(bytes.size, offset + maxLen)
        val sb = StringBuilder()
        for (i in offset until end) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) break
            if (b in 0x20..0x7E) {
                sb.append(b.toChar())
            }
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun readPrintableScan(bytes: ByteArray, start: Int, end: Int): String {
        val sb = StringBuilder()
        for (i in start until minOf(end, bytes.size)) {
            val b = bytes[i].toInt() and 0xFF
            sb.append(if (b in 0x30..0x39) b.toChar() else ' ')
        }
        return sb.toString()
    }

    private fun fallbackNumericId(md5: ByteArray): String {
        val v = ((md5[0].toLong() and 0xFF) shl 24) or
            ((md5[1].toLong() and 0xFF) shl 16) or
            ((md5[2].toLong() and 0xFF) shl 8) or
            (md5[3].toLong() and 0xFF)
        val num = 100_000_000L + (v % 899_999_999L)
        return num.toString()
    }

    fun buildMassUploadPayload(
        fileBytes: ByteArray,
        md5: ByteArray,
        dataType: Int = MASS_TYPE_WATCHFACE,
        resumePosition: Int = 0
    ): ByteArray {
        val safeResume = resumePosition.coerceIn(0, fileBytes.size)
        val bodyLen = 2 + 16 + 4 + (fileBytes.size - safeResume)
        val buf1 = ByteBuffer.allocate(bodyLen).order(ByteOrder.LITTLE_ENDIAN)
        buf1.put(0.toByte())
        buf1.put(dataType.toByte())
        buf1.put(md5, 0, 16)
        buf1.putInt(fileBytes.size)
        buf1.put(fileBytes, safeResume, fileBytes.size - safeResume)
        val rawHeaderPlusData = buf1.array()

        val crc = CRC32().apply { update(rawHeaderPlusData) }.value.toInt()
        val buf2 = ByteBuffer.allocate(rawHeaderPlusData.size + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf2.put(rawHeaderPlusData)
        buf2.putInt(crc)
        return buf2.array()
    }

    fun splitMassChunks(massPayload: ByteArray, watchChunkSize: Int): List<ByteArray> {
        val effectiveChunk = if (watchChunkSize > 12) watchChunkSize else 2048
        val sliceSize = (effectiveChunk - 6).coerceIn(256, 4090)
        val totalParts = ceil(massPayload.size.toDouble() / sliceSize).toInt().coerceAtLeast(1)
        val result = ArrayList<ByteArray>(totalParts)
        var offset = 0
        var part = 1
        while (offset < massPayload.size) {
            val end = minOf(offset + sliceSize, massPayload.size)
            val chunk = ByteBuffer.allocate(4 + (end - offset)).order(ByteOrder.LITTLE_ENDIAN)
            chunk.putShort(totalParts.toShort())
            chunk.putShort(part.toShort())
            chunk.put(massPayload, offset, end - offset)
            result.add(chunk.array())
            offset = end
            part++
        }
        return result
    }
}
