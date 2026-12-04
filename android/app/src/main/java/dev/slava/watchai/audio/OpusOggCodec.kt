package dev.slava.watchai.audio

import android.media.MediaCodec
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

object OpusOggCodec {
    private val OGG_CRC_TABLE = IntArray(256) { idx ->
        var r = idx shl 24
        for (j in 0 until 8) {
            r = if ((r and Int.MIN_VALUE) != 0) (r shl 1) xor 0x04C11DB7 else r shl 1
        }
        r
    }

    private fun oggCrc(page: ByteArray): Int {
        var crc = 0
        for (b in page) {
            val lookup = ((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF
            crc = (crc shl 8) xor OGG_CRC_TABLE[lookup]
        }
        return crc
    }

    private fun buildOggPage(
        serial: Int,
        seq: Int,
        flags: Int,
        granulePos: Long,
        packets: List<ByteArray>
    ): ByteArray {
        val lacing = ByteArrayOutputStream()
        val body = ByteArrayOutputStream()
        for (pkt in packets) {
            var remaining = pkt.size
            while (remaining >= 255) {
                lacing.write(255)
                remaining -= 255
            }
            lacing.write(remaining)
            body.write(pkt)
        }
        val lacingBytes = lacing.toByteArray()
        val bodyBytes = body.toByteArray()

        val page = ByteBuffer.allocate(27 + lacingBytes.size + bodyBytes.size)
            .order(ByteOrder.LITTLE_ENDIAN)
        page.put('O'.code.toByte())
        page.put('g'.code.toByte())
        page.put('g'.code.toByte())
        page.put('S'.code.toByte())
        page.put(0.toByte()) // stream structure version
        page.put(flags.toByte())
        page.putLong(granulePos)
        page.putInt(serial)
        page.putInt(seq)
        page.putInt(0) // CRC placeholder
        page.put(lacingBytes.size.toByte())
        page.put(lacingBytes)
        page.put(bodyBytes)

        val arr = page.array()
        val crc = oggCrc(arr)
        ByteBuffer.wrap(arr, 22, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc)
        return arr
    }

    fun buildOpusHead(sampleRate: Int = 16000, channels: Int = 1, preSkip: Int = 0): ByteArray =
        ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusHead".toByteArray(Charsets.US_ASCII))
            put(1.toByte())
            put(channels.toByte())
            putShort(preSkip.toShort())
            putInt(sampleRate)
            putShort(0.toShort())
            put(0.toByte())
        }.array()

    fun buildOpusTags(vendor: String = "WatchAI"): ByteArray {
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(16 + vendorBytes.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusTags".toByteArray(Charsets.US_ASCII))
            putInt(vendorBytes.size)
            put(vendorBytes)
            putInt(0)
        }.array()
    }

    /**
     * Muxes raw 20ms mono Opus frames from Channel 3 into a standard Ogg/Opus file.
     */
    fun muxToOgg(frames: List<ByteArray>, inputSampleRate: Int = 16000): ByteArray {
        val out = ByteArrayOutputStream()
        val serial = 0x57415443 // "WATC"
        out.write(buildOggPage(serial, 0, 0x02, 0L, listOf(buildOpusHead(inputSampleRate))))
        out.write(buildOggPage(serial, 1, 0x00, 0L, listOf(buildOpusTags())))

        var granule = 0L
        var seq = 2
        // Batch 10 frames (200ms) per page for compact headers
        var i = 0
        while (i < frames.size) {
            val end = minOf(i + 10, frames.size)
            val slice = frames.subList(i, end)
            granule += slice.size * 960L // 20ms in 48kHz Ogg Opus granule units
            val flags = if (end == frames.size) 0x04 else 0x00
            out.write(buildOggPage(serial, seq++, flags, granule, slice))
            i = end
        }
        return out.toByteArray()
    }

    /**
     * Splits a Channel 3 cmd=2 audio payload (without the 4-byte 00 02 <len> header)
     * into individual 20ms Opus frames (80 bytes CBR on Redmi Watch 5 Active).
     */
    fun splitWatchAudioFrames(payload: ByteArray): List<ByteArray> {
        if (payload.isEmpty()) return emptyList()
        if (payload.size % 80 == 0 && (payload[0].toInt() and 0xFF) == 0xB8) {
            val frames = ArrayList<ByteArray>(payload.size / 80)
            var off = 0
            while (off + 80 <= payload.size) {
                frames.add(payload.copyOfRange(off, off + 80))
                off += 80
            }
            return frames
        }
        return listOf(payload)
    }

    data class DecodedPcm(
        val samples: ShortArray,
        val sampleRate: Int,
        val channelCount: Int
    )

    /**
     * Decodes raw Opus frames using Android's MediaCodec without assuming 48 kHz output.
     */
    fun decodeFramesWithInfo(frames: List<ByteArray>): DecodedPcm {
        if (frames.isEmpty()) return DecodedPcm(ShortArray(0), 16000, 1)
        var codec: MediaCodec? = null
        return try {
            codec = MediaCodec.createDecoderByType("audio/opus")
            val format = MediaFormat.createAudioFormat("audio/opus", 48000, 1).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(buildOpusHead(16000, 1, 0)))
                setByteBuffer(
                    "csd-1",
                    ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(0L).apply { flip() }
                )
                setByteBuffer(
                    "csd-2",
                    ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(80_000_000L).apply { flip() }
                )
            }
            codec.configure(format, null, null, 0)
            codec.start()

            val pcmChunks = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var outputSampleRate = runCatching {
                codec.outputFormat.takeIf { it.containsKey(MediaFormat.KEY_SAMPLE_RATE) }
                    ?.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            }.getOrNull() ?: 48000
            var outputChannels = runCatching {
                codec.outputFormat.takeIf { it.containsKey(MediaFormat.KEY_CHANNEL_COUNT) }
                    ?.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }.getOrNull() ?: 1

            var inputIdx = 0
            var inputEos = false
            var outputEos = false
            var ptsUs = 0L
            var eosIdlePolls = 0

            while (!outputEos && eosIdlePolls < 40) {
                if (!inputEos) {
                    val inBufId = codec.dequeueInputBuffer(10_000)
                    if (inBufId >= 0) {
                        if (inputIdx < frames.size) {
                            val fr = frames[inputIdx++]
                            val inBuf = codec.getInputBuffer(inBufId)!!
                            inBuf.clear()
                            inBuf.put(fr)
                            codec.queueInputBuffer(inBufId, 0, fr.size, ptsUs, 0)
                            ptsUs += 20_000L
                        } else {
                            codec.queueInputBuffer(
                                inBufId, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEos = true
                        }
                    }
                }

                val outBufId = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outBufId == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            outputSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            outputChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                    outBufId >= 0 -> {
                        eosIdlePolls = 0
                        runCatching {
                            val outFmt = codec.outputFormat
                            if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                outputSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                outputChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        if (info.size > 0) {
                            val outBuf = codec.getOutputBuffer(outBufId)!!
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            outBuf.get(chunk)
                            pcmChunks.write(chunk)
                        }
                        codec.releaseOutputBuffer(outBufId, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEos = true
                        }
                    }
                    outBufId == MediaCodec.INFO_TRY_AGAIN_LATER && inputEos -> {
                        eosIdlePolls++
                    }
                }
            }

            val rawBytes = pcmChunks.toByteArray()
            val sampleCount = rawBytes.size / 2
            val rawSamples = ShortArray(sampleCount)
            ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(rawSamples)
            DecodedPcm(
                samples = rawSamples,
                sampleRate = outputSampleRate.coerceAtLeast(8000),
                channelCount = outputChannels.coerceAtLeast(1)
            )
        } catch (_: Throwable) {
            DecodedPcm(ShortArray(0), 16000, 1)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    /**
     * Converts arbitrary decoded PCM (any sample rate / channel count) to clean 16 kHz mono PCM.
     */
    fun normalizeToMono16k(samples: ShortArray, srcSampleRate: Int, srcChannels: Int = 1): ShortArray {
        if (samples.isEmpty() || srcSampleRate <= 0) return ShortArray(0)
        val ch = srcChannels.coerceAtLeast(1)
        val mono = if (ch == 1) {
            samples
        } else {
            val frames = samples.size / ch
            ShortArray(frames) { idx ->
                var acc = 0
                val base = idx * ch
                for (c in 0 until ch) {
                    acc += samples[base + c].toInt()
                }
                (acc / ch).toShort()
            }
        }
        if (srcSampleRate == 16000) return mono
        if (srcSampleRate == 48000) {
            val downCount = mono.size / 3
            return ShortArray(downCount) { idx ->
                val base = idx * 3
                ((mono[base].toInt() + mono[base + 1].toInt() + mono[base + 2].toInt()) / 3).toShort()
            }
        }
        val outCount = ((mono.size.toLong() * 16000L) / srcSampleRate.toLong()).toInt().coerceAtLeast(1)
        if (mono.size == 1) return ShortArray(outCount) { mono[0] }
        return ShortArray(outCount) { i ->
            val srcPos = i.toDouble() * srcSampleRate.toDouble() / 16000.0
            val idx0 = srcPos.toInt().coerceIn(0, mono.size - 1)
            val idx1 = (idx0 + 1).coerceIn(0, mono.size - 1)
            val frac = srcPos - idx0
            val v = mono[idx0] * (1.0 - frac) + mono[idx1] * frac
            v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /**
     * Decodes raw Opus frames to 16 kHz mono 16-bit PCM using Android's native MediaCodec.
     * Returns empty ShortArray if hardware/software decoder is unavailable.
     */
    fun decodeFramesToPcm16k(frames: List<ByteArray>): ShortArray {
        val decoded = decodeFramesWithInfo(frames)
        return normalizeToMono16k(decoded.samples, decoded.sampleRate, decoded.channelCount)
    }

    fun pcmToWav(samples: ShortArray, sampleRate: Int = 16000): ByteArray {
        val dataBytes = samples.size * 2
        val bb = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataBytes)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16) // PCM chunk size
        bb.putShort(1.toShort()) // PCM
        bb.putShort(1.toShort()) // Mono
        bb.putInt(sampleRate)
        bb.putInt(sampleRate * 2)
        bb.putShort(2.toShort())
        bb.putShort(16.toShort())
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataBytes)
        for (s in samples) {
            bb.putShort(s)
        }
        return bb.array()
    }

    fun computeRms(samples: ShortArray): Double {
        if (samples.isEmpty()) return 0.0
        var sumSq = 0.0
        for (s in samples) {
            val d = s.toDouble()
            sumSq += d * d
        }
        return sqrt(sumSq / samples.size)
    }
}
