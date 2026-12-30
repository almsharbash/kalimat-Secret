package com.sirr.vault

import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based encryption for local vault payloads.
 * Format: magic(4) + salt(16) + nonce(12) + AES-GCM ciphertext.
 */
object VaultCrypto {
    private const val MAGIC = "SRV1"
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256
    private val random = SecureRandom()

    private fun derive(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(input: ByteArray, password: CharArray): ByteArray {
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, derive(password, salt), GCMParameterSpec(128, nonce))
        val encrypted = cipher.doFinal(input)
        return MAGIC.toByteArray(Charsets.US_ASCII) + salt + nonce + encrypted
    }

    fun decrypt(payload: ByteArray, password: CharArray): ByteArray {
        require(payload.size > 32) { "ملف الخزنة غير صالح" }
        require(String(payload.copyOfRange(0, 4), Charsets.US_ASCII) == MAGIC) {
            "صيغة الملف غير معروفة"
        }
        val salt = payload.copyOfRange(4, 20)
        val nonce = payload.copyOfRange(20, 32)
        val encrypted = payload.copyOfRange(32, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, derive(password, salt), GCMParameterSpec(128, nonce))
        return cipher.doFinal(encrypted)
    }

    fun saveEncrypted(source: ByteArray, target: File, password: CharArray) {
        target.writeBytes(encrypt(source, password))
    }

    fun readEncrypted(source: File, password: CharArray): ByteArray =
        decrypt(source.readBytes(), password)
}
