package com.netsave.app.security

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM payload helper.
 *
 * Wire format: 12-byte nonce followed by ciphertext and the 128-bit authentication tag.
 * A fresh random nonce is generated for every encryption operation.
 * Key agreement, identity verification and key persistence are deliberately separate tasks.
 */
object AesGcmBox {
    private const val NONCE_SIZE = 12
    private const val TAG_SIZE_BITS = 128
    private val random = SecureRandom()

    fun encrypt(plainText: ByteArray, key: SecretKey, associatedData: ByteArray? = null): ByteArray {
        val nonce = ByteArray(NONCE_SIZE).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, nonce))
        associatedData?.let(cipher::updateAAD)
        val encrypted = cipher.doFinal(plainText)
        return nonce + encrypted
    }

    fun decrypt(payload: ByteArray, key: SecretKey, associatedData: ByteArray? = null): ByteArray {
        require(payload.size > NONCE_SIZE) { "Encrypted payload is too short" }
        val nonce = payload.copyOfRange(0, NONCE_SIZE)
        val encrypted = payload.copyOfRange(NONCE_SIZE, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, nonce))
        associatedData?.let(cipher::updateAAD)
        return cipher.doFinal(encrypted)
    }
}
