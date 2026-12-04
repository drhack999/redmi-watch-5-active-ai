package dev.slava.watchai.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object XiaomiSppCodec {
    const val TYPE_NACK = 0
    const val TYPE_ACK = 1
    const val TYPE_SESSION_CONFIG = 2
    const val TYPE_DATA = 3

    const val CHANNEL_PROTOBUF = 1
    const val CHANNEL_DATA = 2
    const val CHANNEL_VOICE = 3
    const val CHANNEL_ACTIVITY = 5

    const val OP_PLAINTEXT = 1
    const val OP_ENCRYPTED = 2

    val V1_VERSION_PROBE = byteArrayOf(
        0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(), 0x00,
        0xC0.toByte(), 0x03, 0x00, 0x00, 0x03, 0x00, 0xEF.toByte()
    )

    val SESSION_START_PAYLOAD = byteArrayOf(
        0x01,
        0x01, 0x03, 0x00, 0x01, 0x00, 0x00,
        0x02, 0x02, 0x00, 0x00, 0xFC.toByte(),
        0x03, 0x02, 0x00, 0x20, 0x00,
        0x04, 0x02, 0x00, 0x10, 0x27
    )

    data class Frame(
        val type: Int,
        val seq: Int,
        val payload: ByteArray
    )

    data class DataPayload(
        val channel: Int,
        val opCode: Int,
        val body: ByteArray
    )

    sealed class StreamItem {
        data class V1Version(val raw: ByteArray) : StreamItem()
        data class V2Frame(val frame: Frame) : StreamItem()
    }

    fun crc16Arc(payload: ByteArray): Int {
        var crc = 0
        for (b in payload) {
            val bv = b.toInt() and 0xFF
            for (j in 0 until 8) {
                crc = crc shl 1
                if (((crc ushr 16) and 1) xor ((bv ushr j) and 1) == 1) {
                    crc = crc xor 0x8005
                }
            }
        }
        return (Integer.reverse(crc) ushr 16) and 0xFFFF
    }

    fun encodeFrame(type: Int, seq: Int, payload: ByteArray): ByteArray {
        val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0xA5.toByte())
        buf.put(0xA5.toByte())
        buf.put((type and 0x0F).toByte())
        buf.put((seq and 0xFF).toByte())
        buf.putShort(payload.size.toShort())
        buf.putShort(crc16Arc(payload).toShort())
        buf.put(payload)
        return buf.array()
    }

    fun encodeAck(seq: Int): ByteArray = encodeFrame(TYPE_ACK, seq, ByteArray(0))

    fun encodeSessionStart(): ByteArray = encodeFrame(TYPE_SESSION_CONFIG, 0, SESSION_START_PAYLOAD)

    fun encodeDataFrame(seq: Int, channel: Int, opCode: Int, body: ByteArray): ByteArray {
        val payload = ByteArray(2 + body.size)
        payload[0] = (channel and 0x0F).toByte()
        payload[1] = (opCode and 0xFF).toByte()
        System.arraycopy(body, 0, payload, 2, body.size)
        return encodeFrame(TYPE_DATA, seq, payload)
    }

    fun decodeDataPayload(payload: ByteArray): DataPayload? {
        if (payload.size < 2) return null
        val channel = payload[0].toInt() and 0x0F
        val opCode = payload[1].toInt() and 0xFF
        val body = payload.copyOfRange(2, payload.size)
        return DataPayload(channel, opCode, body)
    }

    /**
     * Stateful RFCOMM stream framer handling both initial V1 version response (badcfe...ef)
     * and SPP V2 frames (a5a5...).
     */
    class StreamBuffer {
        private val buffer = ByteArrayOutputStream()

        fun append(chunk: ByteArray, len: Int = chunk.size): List<StreamItem> {
            buffer.write(chunk, 0, len)
            val result = mutableListOf<StreamItem>()
            var data = buffer.toByteArray()
            var offset = 0

            while (offset < data.size) {
                val b0 = data[offset].toInt() and 0xFF
                val b1 = if (offset + 1 < data.size) data[offset + 1].toInt() and 0xFF else -1

                if (b0 == 0xBA && b1 == 0xDC) {
                    var efIdx = -1
                    for (i in offset + 2 until data.size) {
                        if ((data[i].toInt() and 0xFF) == 0xEF) {
                            efIdx = i
                            break
                        }
                    }
                    val a5Idx = findA5A5(data, offset + 2)
                    val endIdx = when {
                        efIdx != -1 && (a5Idx == -1 || efIdx < a5Idx) -> efIdx + 1
                        a5Idx != -1 -> a5Idx
                        else -> -1
                    }
                    if (endIdx == -1) break
                    result.add(StreamItem.V1Version(data.copyOfRange(offset, endIdx)))
                    offset = endIdx
                    continue
                }

                if (b0 == 0xA5 && b1 == 0xA5) {
                    if (offset + 8 > data.size) break
                    val bb = ByteBuffer.wrap(data, offset, 8).order(ByteOrder.LITTLE_ENDIAN)
                    bb.short // preamble
                    val type = bb.get().toInt() and 0x0F
                    val seq = bb.get().toInt() and 0xFF
                    val plen = bb.short.toInt() and 0xFFFF
                    val givenCrc = bb.short.toInt() and 0xFFFF
                    if (offset + 8 + plen > data.size) break
                    val payload = data.copyOfRange(offset + 8, offset + 8 + plen)
                    offset += 8 + plen
                    if (crc16Arc(payload) == givenCrc) {
                        result.add(StreamItem.V2Frame(Frame(type, seq, payload)))
                    }
                    continue
                }

                // Resync to next V1 or V2 preamble
                val nextA5 = findA5A5(data, offset + 1)
                if (nextA5 == -1) {
                    // Keep last byte if it's 0xA5 or 0xBA
                    val last = data[data.size - 1].toInt() and 0xFF
                    offset = if (last == 0xA5 || last == 0xBA) data.size - 1 else data.size
                    break
                } else {
                    offset = nextA5
                }
            }

            buffer.reset()
            if (offset < data.size) {
                buffer.write(data, offset, data.size - offset)
            }
            return result
        }

        fun reset() = buffer.reset()

        private fun findA5A5(data: ByteArray, start: Int): Int {
            for (i in start until data.size - 1) {
                if ((data[i].toInt() and 0xFF) == 0xA5 && (data[i + 1].toInt() and 0xFF) == 0xA5) {
                    return i
                }
            }
            return -1
        }
    }

    /**
     * Go-Back-N SPP V2 TX sliding window for bulk Mass transfers (watchfaces, icons, firmware).
     */
    class SppV2SlidingWindow {
        private data class Entry(val seq: Int, val frame: ByteArray)
        private val entries = ArrayList<Entry>()

        @Synchronized
        fun onSent(seq: Int, frame: ByteArray) {
            entries.add(Entry(seq and 0xFF, frame))
        }

        @Synchronized
        fun onAck(ackSeq: Int): Int {
            val target = ackSeq and 0xFF
            val idx = entries.indexOfFirst { it.seq == target }
            if (idx < 0) return 0
            entries.subList(0, idx + 1).clear()
            return idx + 1
        }

        @Synchronized
        fun onNack(expectedSeq: Int): List<ByteArray> {
            val target = expectedSeq and 0xFF
            val idx = entries.indexOfFirst { it.seq == target }
            if (idx > 0) {
                entries.subList(0, idx).clear()
                return entries.map { it.frame }
            }
            if (idx == 0) {
                return entries.map { it.frame }
            }
            val tailNext = entries.lastOrNull()?.let { (it.seq + 1) and 0xFF }
            if (tailNext == target) {
                entries.clear()
                return emptyList()
            }
            return entries.map { it.frame }
        }

        @Synchronized
        fun unackedFrames(): List<ByteArray> = entries.map { it.frame }

        @Synchronized
        fun size(): Int = entries.size

        @Synchronized
        fun isEmpty(): Boolean = entries.isEmpty()

        @Synchronized
        fun clear() = entries.clear()
    }
}
