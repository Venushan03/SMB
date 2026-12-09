package com.example

import com.example.crypto.E2eeCryptoManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class E2eeCryptoTest {

    @Test
    fun pinGenerationProducesFourDigits() {
        repeat(25) {
            val pin = E2eeCryptoManager.generatePin()
            assertEquals(4, pin.length)
            assertTrue(pin.all { it.isDigit() })
        }
    }

    @Test
    fun challengeResponseAndAesGcmRoundTripWork() {
        val pin = "4829"
        val salt = E2eeCryptoManager.generateRandomBytes(16)
        val nonce = E2eeCryptoManager.generateRandomBytes(16)
        val clientKey = E2eeCryptoManager.deriveAesKey(pin, salt)
        val proof = E2eeCryptoManager.computeHmacSha256(clientKey, nonce)

        val verifiedKey = E2eeCryptoManager.verifyChallengeProof(
            pin = pin,
            saltHex = E2eeCryptoManager.toHex(salt),
            nonceHex = E2eeCryptoManager.toHex(nonce),
            clientProofHex = E2eeCryptoManager.toHex(proof)
        )
        assertNotNull(verifiedKey)
        assertArrayEquals(clientKey, verifiedKey)

        val wrongPinResult = E2eeCryptoManager.verifyChallengeProof(
            pin = "0000",
            saltHex = E2eeCryptoManager.toHex(salt),
            nonceHex = E2eeCryptoManager.toHex(nonce),
            clientProofHex = E2eeCryptoManager.toHex(proof)
        )
        assertNull(wrongPinResult)

        val message = "VenuShare encrypted payload by Venushan".toByteArray(Charsets.UTF_8)
        val encrypted = E2eeCryptoManager.encryptAesGcm(verifiedKey!!, message)
        val decrypted = E2eeCryptoManager.decryptAesGcm(clientKey, encrypted)
        assertArrayEquals(message, decrypted)
    }

    @Test(expected = AEADBadTagException::class)
    fun tamperedCiphertextIsRejected() {
        val key = E2eeCryptoManager.deriveAesKey("1234", "salt".toByteArray())
        val encrypted = E2eeCryptoManager.encryptAesGcm(key, "secret file bytes".toByteArray())
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 0xFF).toByte()
        E2eeCryptoManager.decryptAesGcm(key, encrypted)
    }

    @Test
    fun chunkedStreamHeaderAndLengthCalculationAreExact() {
        val key = E2eeCryptoManager.deriveAesKey("7391", "salt".toByteArray())
        val chunkSize = 100
        val plain = ByteArray(250) { (it % 251).toByte() }
        val header = E2eeCryptoManager.buildStreamHeader(plain.size.toLong(), chunkSize)
        assertEquals(E2eeCryptoManager.STREAM_HEADER_SIZE, header.size)
        assertEquals("VSENC2", String(header, 0, 6, Charsets.US_ASCII))

        val c0 = E2eeCryptoManager.encryptAesGcmRange(key, plain, 0, 100)
        val c1 = E2eeCryptoManager.encryptAesGcmRange(key, plain, 100, 100)
        val c2 = E2eeCryptoManager.encryptAesGcmRange(key, plain, 200, 50)
        val totalSent = header.size + c0.size + c1.size + c2.size
        assertEquals(E2eeCryptoManager.computeChunkedStreamLength(plain.size.toLong(), chunkSize), totalSent.toLong())

        val decoded = E2eeCryptoManager.decryptAesGcm(key, c0) +
            E2eeCryptoManager.decryptAesGcm(key, c1) +
            E2eeCryptoManager.decryptAesGcm(key, c2)
        assertArrayEquals(plain, decoded)
    }
}
