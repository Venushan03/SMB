package com.example.crypto

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object E2eeCryptoManager {
    private const val PBKDF2_ITERATIONS = 2000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12
    const val STREAM_MAGIC = "VSENC2"
    const val STREAM_CHUNK_SIZE = 1024 * 1024 // 1 MB chunks
    const val STREAM_HEADER_SIZE = 20

    private val secureRandom = SecureRandom()

    fun generatePin(): String {
        val number = secureRandom.nextInt(9000) + 1000
        return number.toString()
    }

    fun generateRandomBytes(length: Int): ByteArray {
        return ByteArray(length).also { secureRandom.nextBytes(it) }
    }

    fun generateHexToken(byteLength: Int = 24): String {
        return toHex(generateRandomBytes(byteLength))
    }

    fun deriveAesKey(pin: String, saltBytes: ByteArray): ByteArray {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(pin.toCharArray(), saltBytes, PBKDF2_ITERATIONS, KEY_BITS)
        return factory.generateSecret(spec).encoded
    }

    fun computeHmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message)
    }

    fun verifyChallengeProof(
        pin: String,
        saltHex: String,
        nonceHex: String,
        clientProofHex: String
    ): ByteArray? {
        return try {
            val salt = fromHex(saltHex)
            val nonce = fromHex(nonceHex)
            val clientProof = fromHex(clientProofHex)
            val derivedKey = deriveAesKey(pin, salt)
            val expectedProof = computeHmacSha256(derivedKey, nonce)
            if (MessageDigest.isEqual(expectedProof, clientProof)) {
                derivedKey
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun encryptAesGcm(key: ByteArray, plaintext: ByteArray): ByteArray {
        return encryptAesGcmRange(key, plaintext, 0, plaintext.size)
    }

    fun encryptAesGcmRange(key: ByteArray, buffer: ByteArray, offset: Int, length: Int): ByteArray {
        val iv = generateRandomBytes(IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertextWithTag = cipher.doFinal(buffer, offset, length)
        return ByteArray(IV_BYTES + ciphertextWithTag.size).apply {
            System.arraycopy(iv, 0, this, 0, IV_BYTES)
            System.arraycopy(ciphertextWithTag, 0, this, IV_BYTES, ciphertextWithTag.size)
        }
    }

    fun decryptAesGcm(key: ByteArray, ivAndCiphertextWithTag: ByteArray): ByteArray {
        require(ivAndCiphertextWithTag.size >= IV_BYTES + 16) { "Invalid encrypted payload" }
        val iv = ivAndCiphertextWithTag.copyOfRange(0, IV_BYTES)
        val body = ivAndCiphertextWithTag.copyOfRange(IV_BYTES, ivAndCiphertextWithTag.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(body)
    }

    fun buildStreamHeader(plainSizeBytes: Long, chunkSize: Int = STREAM_CHUNK_SIZE): ByteArray {
        val buf = ByteBuffer.allocate(STREAM_HEADER_SIZE)
        buf.put(STREAM_MAGIC.toByteArray(Charsets.US_ASCII))
        buf.putShort(1) // Version 1
        buf.putLong(plainSizeBytes)
        buf.putInt(chunkSize)
        return buf.array()
    }

    fun computeChunkedStreamLength(plainSizeBytes: Long, chunkSize: Int = STREAM_CHUNK_SIZE): Long {
        val chunkCount = if (plainSizeBytes <= 0L) 1L else (plainSizeBytes + chunkSize - 1L) / chunkSize
        return STREAM_HEADER_SIZE.toLong() + plainSizeBytes + chunkCount * 28L
    }

    fun keyFingerprint(key: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key)
        return (0 until 6).joinToString(":") { idx ->
            "%02X".format(digest[idx])
        }
    }

    fun toHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val hexArray = "0123456789abcdef".toCharArray()
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = hexArray[v ushr 4]
            chars[i * 2 + 1] = hexArray[v and 0x0F]
        }
        return String(chars)
    }

    fun fromHex(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Invalid hex length" }
        return ByteArray(clean.length / 2) { idx ->
            val hi = clean[idx * 2].digitToInt(16)
            val lo = clean[idx * 2 + 1].digitToInt(16)
            ((hi shl 4) or lo).toByte()
        }
    }
}
