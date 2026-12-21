package io.github.jeremiahcallahan.spokecanvas.protocol

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Conditional AES-128-ECB payload cipher matching `Utils.joinStringToEncrypt` / `AESHelper`
 * (docs/protocol.md §3.2).
 */
object AesPayloadCipher {
    private const val BLOCK_SIZE: Int = 16
    private val keySpec = SecretKeySpec("lmblaiwaoeosdwwe".encodeToByteArray(), "AES")

    /**
     * Zero-pads with `16 - (plain.size % 16)` zero bytes (always appending 1..16 zero bytes)
     * and encrypts using `AES/ECB/NoPadding`.
     */
    fun encrypt(plain: ByteArray): ByteArray {
        val padLen = BLOCK_SIZE - (plain.size % BLOCK_SIZE)
        val padded = ByteArray(plain.size + padLen)
        plain.copyInto(padded)
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        return cipher.doFinal(padded)
    }

    fun decrypt(encrypted: ByteArray): ByteArray {
        require(encrypted.isNotEmpty() && encrypted.size % BLOCK_SIZE == 0) {
            "Ciphertext length must be a positive multiple of $BLOCK_SIZE, got ${encrypted.size}"
        }
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec)
        return cipher.doFinal(encrypted)
    }
}
