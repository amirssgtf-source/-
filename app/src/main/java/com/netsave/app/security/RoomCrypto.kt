package com.netsave.app.security

import java.security.spec.PBEKeySpec
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.SecretKeySpec
import android.util.Base64

/**
 * Shared room secret derivation. The invite code is a bearer secret; exchange it
 * privately and verify it with the room owner. It is never sent in message bodies.
 */
object RoomCrypto {
    fun key(inviteCode: String, roomId: String): SecretKey {
        require(inviteCode.length >= 16) { "کد دعوت معتبر نیست" }
        val spec = PBEKeySpec(inviteCode.toCharArray(), ("NETSAVE:" + roomId).toByteArray(Charsets.UTF_8), 180_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    fun encryptText(value: String, key: SecretKey): String =
        Base64.encodeToString(AesGcmBox.encrypt(value.toByteArray(Charsets.UTF_8), key), Base64.NO_WRAP)

    fun decryptText(value: String, key: SecretKey): String =
        String(AesGcmBox.decrypt(Base64.decode(value, Base64.NO_WRAP), key), Charsets.UTF_8)
}
