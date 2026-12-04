package dev.slava.watchai.protocol

import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class XiaomiSessionKeys(
    val decryptionKey: ByteArray,
    val encryptionKey: ByteArray,
    val decryptionNonce: ByteArray,
    val encryptionNonce: ByteArray
)

object XiaomiCrypto {
    private val MIWEAR_AUTH_INFO = "miwear-auth".toByteArray(Charsets.US_ASCII)

    fun parseHexKey(hexInput: String): ByteArray {
        val cleaned = hexInput.trim().removePrefix("0x").removePrefix("0X").replace(" ", "")
        require(cleaned.length == 32 && cleaned.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "Auth Key должен состоять из 32 hex-символов (16 байт)"
        }
        return ByteArray(16) { i ->
            cleaned.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { SecureRandom().nextBytes(it) }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun deriveSessionKeys(authKey: ByteArray, phoneNonce: ByteArray, watchNonce: ByteArray): XiaomiSessionKeys {
        val salt = phoneNonce + watchNonce
        val prk = hmacSha256(salt, authKey)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(prk, "HmacSHA256"))

        val output = ByteArray(64)
        var tmp = ByteArray(0)
        var counter = 1
        var offset = 0
        while (offset < output.size) {
            mac.update(tmp)
            mac.update(MIWEAR_AUTH_INFO)
            mac.update(counter.toByte())
            tmp = mac.doFinal()
            val copyLen = minOf(tmp.size, output.size - offset)
            System.arraycopy(tmp, 0, output, offset, copyLen)
            offset += copyLen
            counter++
        }

        return XiaomiSessionKeys(
            decryptionKey = output.copyOfRange(0, 16),
            encryptionKey = output.copyOfRange(16, 32),
            decryptionNonce = output.copyOfRange(32, 36),
            encryptionNonce = output.copyOfRange(36, 40)
        )
    }

    fun aesCcmEncrypt(key: ByteArray, nonce4: ByteArray, counter: Int, plaintext: ByteArray): ByteArray {
        val nonce12 = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put(nonce4)
            .putInt(0)
            .putInt(counter)
            .array()

        val engine = AESEngine.newInstance()
        val ccm = CCMBlockCipher.newInstance(engine)
        ccm.init(true, AEADParameters(KeyParameter(key), 32, nonce12, null))
        val out = ByteArray(ccm.getOutputSize(plaintext.size))
        val len = ccm.processBytes(plaintext, 0, plaintext.size, out, 0)
        ccm.doFinal(out, len)
        return out
    }

    /**
     * Xiaomi SPP/BLE V2 uses AES-128-CTR with IV equal to the 16-byte session key per packet.
     */
    fun aesCtrV2(key: ByteArray, data: ByteArray, encrypt: Boolean): ByteArray {
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(
            if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(key)
        )
        return cipher.doFinal(data)
    }
}
