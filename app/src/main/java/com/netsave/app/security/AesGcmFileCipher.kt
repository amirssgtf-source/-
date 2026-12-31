package com.netsave.app.security

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Streaming file encryption for NET SAVE.
 *
 * File format:
 *   8 bytes  magic/version ("NTSAVE01")
 *   12 bytes fresh random GCM nonce
 *   remaining bytes AES-256-GCM ciphertext + 16-byte authentication tag
 *
 * The 32-byte key is supplied by the caller and is never written to the encrypted file.
 * Both peers must obtain the same key through a separately authenticated pairing process.
 */
object AesGcmFileCipher {
    private val MAGIC = byteArrayOf(0x4e, 0x54, 0x53, 0x41, 0x56, 0x45, 0x30, 0x31)
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val BUFFER_SIZE = 64 * 1024
    private val secureRandom = SecureRandom()

    fun keyFromHex(hex: String): SecretKey {
        require(hex.length == 64 && hex.all { it.digitToIntOrNull(16) != null }) {
            "کلید باید دقیقاً ۶۴ رقم هگز (۳۲ بایت) باشد"
        }
        val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return SecretKeySpec(bytes, "AES")
    }

    fun generateKeyHex(): String {
        val bytes = ByteArray(32).also(secureRandom::nextBytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Encrypts a file without loading it entirely into memory.
     * Writes to a temporary file first, then atomically replaces the destination when possible.
     */
    fun encryptFile(
        input: File,
        output: File,
        key: SecretKey,
        associatedData: ByteArray? = null
    ) {
        require(input.isFile && input.canRead()) { "فایل ورودی قابل خواندن نیست" }
        require(input.canonicalFile != output.canonicalFile) { "فایل ورودی و خروجی نباید یکی باشند" }
        output.parentFile?.mkdirs()
        val temp = File(output.parentFile ?: output.absoluteFile.parentFile, output.name + ".partial")
        try {
            val nonce = ByteArray(NONCE_BYTES).also(secureRandom::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
            associatedData?.let(cipher::updateAAD)

            BufferedInputStream(FileInputStream(input)).use { source ->
                BufferedOutputStream(FileOutputStream(temp)).use { target ->
                    target.write(MAGIC)
                    target.write(nonce)
                    CipherOutputStream(target, cipher).use { encrypted ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            encrypted.write(buffer, 0, count)
                        }
                    }
                }
            }
            moveIntoPlace(temp, output)
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
    }

    /**
     * Authenticates and decrypts a NET SAVE encrypted file.
     * GCM authentication failure throws; incomplete output is deleted.
     */
    fun decryptFile(
        input: File,
        output: File,
        key: SecretKey,
        associatedData: ByteArray? = null
    ) {
        require(input.isFile && input.canRead()) { "فایل رمزنگاری‌شده قابل خواندن نیست" }
        require(input.canonicalFile != output.canonicalFile) { "فایل ورودی و خروجی نباید یکی باشند" }
        output.parentFile?.mkdirs()
        val temp = File(output.parentFile ?: output.absoluteFile.parentFile, output.name + ".partial")
        try {
            BufferedInputStream(FileInputStream(input)).use { source ->
                val header = ByteArray(MAGIC.size)
                readFully(source, header)
                require(header.contentEquals(MAGIC)) { "قالب فایل NET SAVE معتبر نیست" }

                val nonce = ByteArray(NONCE_BYTES)
                readFully(source, nonce)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
                associatedData?.let(cipher::updateAAD)

                BufferedOutputStream(FileOutputStream(temp)).use { target ->
                    CipherInputStream(source, cipher).use { decrypted ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val count = decrypted.read(buffer)
                            if (count < 0) break
                            target.write(buffer, 0, count)
                        }
                    }
                }
            }
            moveIntoPlace(temp, output)
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
    }

    private fun readFully(input: java.io.InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val count = input.read(buffer, offset, buffer.size - offset)
            require(count >= 0) { "فایل رمزنگاری‌شده ناقص است" }
            offset += count
        }
    }

    private fun moveIntoPlace(source: File, destination: File) {
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
