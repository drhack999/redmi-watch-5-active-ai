package dev.slava.watchai

import dev.slava.watchai.audio.OpusOggCodec
import dev.slava.watchai.data.ButtonActionType
import dev.slava.watchai.data.ButtonBinding
import dev.slava.watchai.data.ButtonBindingsCodec
import dev.slava.watchai.data.MediaControlMode
import dev.slava.watchai.data.WatchButton
import dev.slava.watchai.protocol.MusicSnapshot
import dev.slava.watchai.protocol.ProtoWire
import dev.slava.watchai.protocol.ProtoWriter
import dev.slava.watchai.protocol.WatchfacePackageParser
import dev.slava.watchai.protocol.XiaomiCmd
import dev.slava.watchai.protocol.XiaomiCrypto
import dev.slava.watchai.protocol.XiaomiMessages
import dev.slava.watchai.protocol.XiaomiSppCodec
import dev.slava.watchai.weather.WeatherSyncClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XiaomiProtocolTest {

    @Test
    fun crc16ArcMatchesCapturedSessionStart() {
        val frame = XiaomiSppCodec.encodeSessionStart()
        val expectedHex = "a5a5020016001d4d0101030001000002020000fc03020020000402001027"
        assertEquals(expectedHex, frame.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun alexaSpeakProtoMatchesWireStructure() {
        val raw = XiaomiMessages.buildAlexaInstruction(
            XiaomiCmd.ALEXA_RESULT_SPEAK_TEXT,
            "The time is 2:19 PM."
        )
        val parsed = ProtoWire.parse(raw)
        assertEquals(19, parsed.firstInt(1))
        assertEquals(0, parsed.firstInt(2))
        val instr = parsed.firstMessage(21)!!.firstMessage(1)!!.firstMessage(1)!!
        assertEquals(262, instr.firstInt(1))
        assertEquals("The time is 2:19 PM.", instr.firstMessage(6)!!.firstString(1))
    }

    @Test
    fun cyrillicStringsUseUtf8ByteLengthInVarint() {
        val sample = "Привет, тест 123"
        val utf8Size = sample.toByteArray(Charsets.UTF_8).size
        assertTrue(utf8Size > sample.length)

        val rawAlexa = XiaomiMessages.buildAlexaInstruction(XiaomiCmd.ALEXA_RESULT_SPEAK_TEXT, sample)
        val parsedAlexa = ProtoWire.parse(rawAlexa)
        val instr = parsedAlexa.firstMessage(21)!!.firstMessage(1)!!.firstMessage(1)!!
        val field6 = instr.firstMessage(6)!!
        assertEquals(utf8Size, field6.firstBytes(1)!!.size)
        assertEquals(sample, field6.firstString(1))

        val rawNotif = XiaomiMessages.buildNotification(99, "Тест", sample)
        val parsedNotif = ProtoWire.parse(rawNotif)
        val n3 = parsedNotif.firstMessage(9)!!.firstMessage(3)!!.firstMessage(1)!!
        assertEquals("Тест", n3.firstString(3))
        assertEquals(utf8Size, n3.firstBytes(5)!!.size)
        assertEquals(sample, n3.firstString(5))
    }

    @Test
    fun findPhoneAndNotificationAndMusicRoundTrip() {
        val findAck = ProtoWire.parse(XiaomiMessages.buildFindPhoneAck(1))
        assertEquals(2, findAck.firstInt(1))
        assertEquals(17, findAck.firstInt(2))
        assertEquals(1, findAck.firstMessage(4)!!.firstInt(5))

        val notif = ProtoWire.parse(XiaomiMessages.buildNotification(42, "Watch AI", "Hello"))
        assertEquals(7, notif.firstInt(1))
        assertEquals(0, notif.firstInt(2))
        val n3 = notif.firstMessage(9)!!.firstMessage(3)!!.firstMessage(1)!!
        assertEquals("Watch AI", n3.firstString(3))
        assertEquals("Hello", n3.firstString(5))
        assertEquals(42, n3.firstInt(7))

        val music = ProtoWire.parse(
            XiaomiMessages.buildMusicInfo(
                MusicSnapshot(true, "Track", "Artist", 30_000, 180_000, 75)
            )
        )
        val mi = music.firstMessage(20)!!.firstMessage(1)!!
        assertEquals(1, mi.firstInt(1))
        assertEquals(75, mi.firstInt(2))
        assertEquals("Track", mi.firstString(4))
        assertEquals("Artist", mi.firstString(5))
        assertEquals(30, mi.firstInt(6))
        assertEquals(180, mi.firstInt(7))
    }

    @Test
    fun hkdfAesCtrAndCcmRoundTrip() {
        val authKey = XiaomiCrypto.parseHexKey("00112233445566778899aabbccddeeff")
        val pNonce = ByteArray(16) { it.toByte() }
        val wNonce = ByteArray(16) { (16 + it).toByte() }
        val keys = XiaomiCrypto.deriveSessionKeys(authKey, pNonce, wNonce)

        val msg = "Привет, Watch 5 Active!".toByteArray(Charsets.UTF_8)
        val enc = XiaomiCrypto.aesCtrV2(keys.encryptionKey, msg, encrypt = true)
        val dec = XiaomiCrypto.aesCtrV2(keys.encryptionKey, enc, encrypt = false)
        assertArrayEquals(msg, dec)

        val ccmOut = XiaomiCrypto.aesCcmEncrypt(keys.encryptionKey, keys.encryptionNonce, 0, msg)
        assertEquals(msg.size + 4, ccmOut.size)
    }

    @Test
    fun oggOpusMuxerProducesValidOggHeader() {
        val fakeFrames = List(5) { ByteArray(80) { idx -> if (idx == 0) 0xB8.toByte() else idx.toByte() } }
        val split = OpusOggCodec.splitWatchAudioFrames(fakeFrames.fold(ByteArray(0)) { acc, b -> acc + b })
        assertEquals(5, split.size)

        val ogg = OpusOggCodec.muxToOgg(split, 16000)
        assertTrue(ogg.size > 100)
        assertEquals("OggS", String(ogg.copyOfRange(0, 4), Charsets.US_ASCII))
        assertTrue(String(ogg, Charsets.US_ASCII).contains("OpusHead"))
        assertTrue(String(ogg, Charsets.US_ASCII).contains("OpusTags"))
    }

    @Test
    fun opusNormalizationResamplesAndDownmixesCleanly() {
        val raw48k = ShortArray(480) { 1200 }
        val norm48 = OpusOggCodec.normalizeToMono16k(raw48k, srcSampleRate = 48000, srcChannels = 1)
        assertEquals(160, norm48.size)
        assertEquals(1200, norm48[0].toInt())

        val stereo24k = ShortArray(240 * 2) { idx -> if (idx % 2 == 0) 1000 else 3000 }
        val normStereo = OpusOggCodec.normalizeToMono16k(stereo24k, srcSampleRate = 24000, srcChannels = 2)
        assertEquals(160, normStereo.size)
        assertEquals(2000, normStereo[0].toInt())

        val wav = OpusOggCodec.pcmToWav(norm48, 16000)
        assertEquals(44 + norm48.size * 2, wav.size)
        val sr = ((wav[27].toInt() and 0xFF) shl 24) or
            ((wav[26].toInt() and 0xFF) shl 16) or
            ((wav[25].toInt() and 0xFF) shl 8) or
            (wav[24].toInt() and 0xFF)
        assertEquals(16000, sr)
    }

    @Test
    fun weatherPacketUsesZigZagNegativeTemperature() {
        val raw = XiaomiMessages.buildCurrentWeather(
            locationName = "Moscow",
            temperatureC = -2,
            conditionCode = 1,
            humidityPct = 78,
            windBeaufort = 3,
            pressureHpa = 1014f
        )
        val cmd = ProtoWire.parse(raw)
        assertEquals(10, cmd.firstInt(1))
        assertEquals(0, cmd.firstInt(2))
        val cur = cmd.firstMessage(12)!!.firstMessage(1)!!
        assertEquals("Moscow", cur.firstMessage(1)!!.firstString(3))
        assertEquals(1, cur.firstInt(2))
        val tempRaw = cur.firstMessage(3)!!.firstVarint(2)!!
        val decodedSigned = ((tempRaw ushr 1) xor -(tempRaw and 1L)).toInt()
        assertEquals(-2, decodedSigned)
    }

    @Test
    fun cameraRemoteAndSilentModeMatchProtoWireStructure() {
        val camCmd = ProtoWire.parse(XiaomiMessages.buildCameraRemoteSet(true))
        assertEquals(XiaomiCmd.TYPE_SYSTEM, camCmd.firstInt(1))
        assertEquals(XiaomiCmd.SYS_CAMERA_REMOTE_SET, camCmd.firstInt(2))
        assertEquals(1, camCmd.firstMessage(4)!!.firstMessage(15)!!.firstInt(1))

        val silentCmd = ProtoWire.parse(XiaomiMessages.buildPhoneSilentMode(true))
        assertEquals(XiaomiCmd.TYPE_SYSTEM, silentCmd.firstInt(1))
        assertEquals(XiaomiCmd.SYS_SILENT_MODE_SET_PHONE, silentCmd.firstInt(2))
        assertEquals(1, silentCmd.firstMessage(4)!!.firstMessage(37)!!.firstMessage(1)!!.firstInt(1))
    }

    @Test
    fun watchMediaKeyParsesPlayNextPrevAndRelativeVolume() {
        fun buildIncomingMediaKey(key: Int, volume: Int? = null) = ProtoWire.parse(
            ProtoWriter().apply {
                writeInt32Field(1, XiaomiCmd.TYPE_MUSIC)
                writeInt32Field(2, XiaomiCmd.MUSIC_BUTTON)
                writeMessageField(20) {
                    writeMessageField(2) {
                        writeInt32Field(1, key)
                        if (volume != null) {
                            writeInt32Field(2, volume)
                        }
                    }
                }
            }.toByteArray()
        )

        val nextEv = XiaomiMessages.parseMediaKeyEvent(buildIncomingMediaKey(XiaomiCmd.MEDIA_KEY_NEXT), 50)
        assertNotNull(nextEv)
        assertEquals(XiaomiCmd.MEDIA_KEY_NEXT, nextEv!!.key)

        val volUpFrom50 = XiaomiMessages.parseMediaKeyEvent(buildIncomingMediaKey(XiaomiCmd.MEDIA_KEY_VOL, 60), 50)!!
        assertTrue(volUpFrom50.isVolumeUp)

        val volDownFrom80 = XiaomiMessages.parseMediaKeyEvent(buildIncomingMediaKey(XiaomiCmd.MEDIA_KEY_VOL, 70), 80)!!
        assertFalse(volDownFrom80.isVolumeUp)

        val volUpMax = XiaomiMessages.parseMediaKeyEvent(buildIncomingMediaKey(XiaomiCmd.MEDIA_KEY_VOL, 100), 100)!!
        assertTrue(volUpMax.isVolumeUp)

        val volDownMin = XiaomiMessages.parseMediaKeyEvent(buildIncomingMediaKey(XiaomiCmd.MEDIA_KEY_VOL, 0), 0)!!
        assertFalse(volDownMin.isVolumeUp)
    }

    @Test
    fun buttonBindingsJsonRoundTripAndModeCycle() {
        val original = mapOf(
            WatchButton.MUSIC_PREV to ButtonBinding(ButtonActionType.MEDIA_SEEK_BACK, paramInt = 30),
            WatchButton.MUSIC_PLAY_PAUSE to ButtonBinding(ButtonActionType.TELEGRAM_SEND, paramText = "Дом", paramExtra = "12345"),
            WatchButton.MUSIC_NEXT to ButtonBinding(ButtonActionType.PC_CUSTOM_KEY, paramText = "Ctrl+Shift+M"),
            WatchButton.MUSIC_VOL_UP to ButtonBinding(ButtonActionType.TIMER_TOGGLE, paramInt = 25),
            WatchButton.MUSIC_VOL_DOWN to ButtonBinding(ButtonActionType.WEBHOOK_HTTP, paramText = "http://192.168.1.10/hook", paramMethod = "POST", paramExtra = "{\"on\":true}"),
            WatchButton.FIND_PHONE to ButtonBinding(ButtonActionType.FLASHLIGHT_TOGGLE),
            WatchButton.CAMERA_SHUTTER to ButtonBinding(ButtonActionType.TAKE_SCREENSHOT)
        )
        val encoded = ButtonBindingsCodec.encode(original)
        val decoded = ButtonBindingsCodec.decode(encoded)

        assertEquals(ButtonActionType.MEDIA_SEEK_BACK, decoded[WatchButton.MUSIC_PREV]!!.action)
        assertEquals(30, decoded[WatchButton.MUSIC_PREV]!!.paramInt)
        assertEquals("Дом", decoded[WatchButton.MUSIC_PLAY_PAUSE]!!.paramText)
        assertEquals("12345", decoded[WatchButton.MUSIC_PLAY_PAUSE]!!.paramExtra)
        assertEquals("Ctrl+Shift+M", decoded[WatchButton.MUSIC_NEXT]!!.paramText)
        assertEquals(25, decoded[WatchButton.MUSIC_VOL_UP]!!.paramInt)
        assertEquals("{\"on\":true}", decoded[WatchButton.MUSIC_VOL_DOWN]!!.paramExtra)
        assertEquals(ButtonActionType.FLASHLIGHT_TOGGLE, decoded[WatchButton.FIND_PHONE]!!.action)
        assertEquals(ButtonActionType.TAKE_SCREENSHOT, decoded[WatchButton.CAMERA_SHUTTER]!!.action)

        assertEquals(MediaControlMode.CUSTOM, MediaControlMode.MUSIC.next())
        assertEquals(MediaControlMode.SLIDES, MediaControlMode.CUSTOM.next())
        assertEquals(MediaControlMode.MUSIC, MediaControlMode.SLIDES.next())
    }

    @Test
    fun watchfacePackageParserAndMassChunksMatchProtocol() {
        val bin = ByteArray(256)
        bin[0] = 0x5A.toByte()
        bin[1] = 0xA5.toByte()
        bin[2] = 0x34.toByte()
        bin[3] = 0x12.toByte()
        val idBytes = "167210066".toByteArray(Charsets.US_ASCII)
        System.arraycopy(idBytes, 0, bin, 0x28, idBytes.size)
        val nameBytes = "NothingRus V2".toByteArray(Charsets.US_ASCII)
        System.arraycopy(nameBytes, 0, bin, 0x68, nameBytes.size)

        val parsed = WatchfacePackageParser.parse(bin, "fallback.bin").getOrThrow()
        assertTrue(parsed.isGen2Magic)
        assertEquals("167210066", parsed.id)
        assertEquals("NothingRus V2", parsed.name)
        assertEquals(16, parsed.md5.size)

        val massPayload = WatchfacePackageParser.buildMassUploadPayload(
            fileBytes = parsed.bytes,
            md5 = parsed.md5,
            dataType = XiaomiCmd.MASS_TYPE_WATCHFACE,
            resumePosition = 0
        )
        assertEquals(0x00, massPayload[0].toInt() and 0xFF)
        assertEquals(16, massPayload[1].toInt() and 0xFF)
        assertArrayEquals(parsed.md5, massPayload.copyOfRange(2, 18))
        val expectedLen = java.nio.ByteBuffer.wrap(massPayload, 18, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        assertEquals(bin.size, expectedLen)
        assertEquals(22 + bin.size + 4, massPayload.size)

        val chunks = WatchfacePackageParser.splitMassChunks(massPayload, watchChunkSize = 128)
        assertTrue(chunks.size >= 2)
        val firstTotal = java.nio.ByteBuffer.wrap(chunks[0], 0, 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
        val firstIdx = java.nio.ByteBuffer.wrap(chunks[0], 2, 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
        assertEquals(chunks.size, firstTotal)
        assertEquals(1, firstIdx)

        val wfInstall = ProtoWire.parse(XiaomiMessages.buildWatchfaceInstallStart(parsed.id, parsed.bytes.size))
        assertEquals(4, wfInstall.firstInt(1))
        assertEquals(4, wfInstall.firstInt(2))
        val startMsg = wfInstall.firstMessage(6)!!.firstMessage(6)!!
        assertEquals("167210066", startMsg.firstString(1))
        assertEquals(256, startMsg.firstInt(2))
        assertEquals(65536, startMsg.firstInt(3))

        val explicitReady = XiaomiMessages.parseWatchfaceInstallReply(
            ProtoWire.parse(
                ProtoWriter().apply {
                    writeInt32Field(1, 4)
                    writeInt32Field(2, 4)
                    writeMessageField(6) { writeInt32Field(5, 0) }
                }.toByteArray()
            )
        )
        assertEquals(0, explicitReady.status)
        assertFalse(explicitReady.inferredProto3Zero)

        val proto3Ready = XiaomiMessages.parseWatchfaceInstallReply(
            ProtoWire.parse(
                ProtoWriter().apply {
                    writeInt32Field(1, 4)
                    writeInt32Field(2, 4)
                    writeMessageField(6) {}
                }.toByteArray()
            )
        )
        assertEquals(0, proto3Ready.status)
        assertTrue(proto3Ready.inferredProto3Zero)

        val cmdErrReply = XiaomiMessages.parseWatchfaceInstallReply(
            ProtoWire.parse(
                ProtoWriter().apply {
                    writeInt32Field(1, 4)
                    writeInt32Field(2, 4)
                    writeInt32Field(100, 4)
                }.toByteArray()
            )
        )
        assertEquals(-1004, cmdErrReply.status)
        assertEquals(4, cmdErrReply.cmdStatus)

        // Captured live packet from Redmi Watch 5 Active (fw 2.2.111):
        // {1: 4, 2: 4, 6: {9: {1: "167210065", 2: 0, 4: 4096}}}
        val liveWatch5ActiveHex = "0804100432124a100a093136373231303036351000208020"
        val liveWatch5ActiveBytes = liveWatch5ActiveHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val liveReply = XiaomiMessages.parseWatchfaceInstallReply(
            ProtoWire.parse(liveWatch5ActiveBytes),
            liveWatch5ActiveHex
        )
        assertEquals(0, liveReply.status)
        assertEquals(0, liveReply.prepareStatus)
        assertEquals(4096, liveReply.expectedSliceLength)
        assertFalse(liveReply.inferredProto3Zero)

        val nestedRejectReply = XiaomiMessages.parseWatchfaceInstallReply(
            ProtoWire.parse(
                ProtoWriter().apply {
                    writeInt32Field(1, 4)
                    writeInt32Field(2, 4)
                    writeMessageField(6) {
                        writeMessageField(9) {
                            writeStringField(1, "167210065")
                            writeInt32Field(2, 2)
                        }
                    }
                }.toByteArray()
            )
        )
        assertEquals(2, nestedRejectReply.status)

        val massReq = ProtoWire.parse(XiaomiMessages.buildMassUploadRequest(16, parsed.md5, parsed.bytes.size))
        assertEquals(22, massReq.firstInt(1))
        assertEquals(0, massReq.firstInt(2))
        val reqBody = massReq.firstMessage(24)!!.firstMessage(1)!!
        assertEquals(16, reqBody.firstInt(1))
        assertArrayEquals(parsed.md5, reqBody.firstBytes(2))
        assertEquals(256, reqBody.firstInt(3))

        val massAckProto3Zero = XiaomiMessages.parseMassUploadAck(
            ProtoWire.parse(
                ProtoWriter().apply {
                    writeInt32Field(1, 22)
                    writeInt32Field(2, 0)
                    writeMessageField(24) {
                        writeMessageField(2) {
                            writeBytesField(1, parsed.md5)
                            writeInt32Field(5, 2048)
                        }
                    }
                }.toByteArray()
            )
        )
        assertNotNull(massAckProto3Zero)
        assertEquals(0, massAckProto3Zero!!.errno)
        assertEquals(2048, massAckProto3Zero.chunkSize)
    }

    @Test
    fun sppSlidingWindowHandlesWraparoundAckAndNack() {
        val win = XiaomiSppCodec.SppV2SlidingWindow()
        win.onSent(254, byteArrayOf(1))
        win.onSent(255, byteArrayOf(2))
        win.onSent(0, byteArrayOf(3))
        win.onSent(1, byteArrayOf(4))
        assertEquals(4, win.size())

        assertEquals(2, win.onAck(255))
        assertEquals(2, win.size())

        val resend = win.onNack(1)
        assertEquals(1, resend.size)
        assertEquals(4, resend[0][0].toInt())
        assertEquals(1, win.size())

        assertEquals(1, win.onAck(1))
        assertTrue(win.isEmpty())
    }

    @Test
    fun weatherMappingAndWireEncodingRespectBounds() {
        for (wmo in -10..110) {
            val code = WeatherSyncClient.wmoToXiaomiCondition(wmo)
            assertTrue("WMO $wmo mapped to out-of-range $code", code in 0..33)
        }
        assertEquals(0, WeatherSyncClient.wmoToXiaomiCondition(0))
        assertEquals(2, WeatherSyncClient.wmoToXiaomiCondition(3))
        assertEquals(18, WeatherSyncClient.wmoToXiaomiCondition(45))
        assertEquals(6, WeatherSyncClient.wmoToXiaomiCondition(61))
        assertEquals(13, WeatherSyncClient.wmoToXiaomiCondition(73))
        assertEquals(4, WeatherSyncClient.wmoToXiaomiCondition(95))

        val subzero = ProtoWire.parse(
            XiaomiMessages.buildCurrentWeather(
                locationName = "   ",
                temperatureC = -25,
                conditionCode = 99
            )
        )
        assertEquals(10, subzero.firstInt(1))
        assertEquals(0, subzero.firstInt(2))
        val current = subzero.firstMessage(12)!!.firstMessage(1)!!
        assertEquals("Watch", current.firstMessage(1)!!.firstString(3))
        assertEquals(33, current.firstInt(2))
        // ZigZag sint32(-25) = 49
        assertEquals(49, current.firstMessage(3)!!.firstInt(2))

        val negClamped = ProtoWire.parse(
            XiaomiMessages.buildCurrentWeather(
                locationName = "City",
                temperatureC = -1,
                conditionCode = -4
            )
        ).firstMessage(12)!!.firstMessage(1)!!
        assertEquals(0, negClamped.firstInt(2))
        // ZigZag sint32(-1) = 1
        assertEquals(1, negClamped.firstMessage(3)!!.firstInt(2))

        val zeroC = ProtoWire.parse(
            XiaomiMessages.buildCurrentWeather(
                locationName = "City",
                temperatureC = 0,
                conditionCode = 18
            )
        ).firstMessage(12)!!.firstMessage(1)!!
        assertEquals(18, zeroC.firstInt(2))
        assertEquals(0, zeroC.firstMessage(3)!!.firstInt(2))
    }
}
