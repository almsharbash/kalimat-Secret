package com.sirr.vault

import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based AES-256-GCM encryption.
 * Format: magic(4) + salt(16) + nonce(12) + ciphertext and GCM tag.
 */
object VaultCrypto {
    private const val MAGIC = "SRV1"
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256
    private const val BUFFER_SIZE = 64 * 1024
    private val random = SecureRandom()

    private fun derive(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            try {
                SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(input: ByteArray, password: CharArray): ByteArray {
        try {
            val salt = ByteArray(16).also(random::nextBytes)
            val nonce = ByteArray(12).also(random::nextBytes)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, derive(password, salt), GCMParameterSpec(128, nonce))
                val encrypted = cipher.doFinal(input)
                return MAGIC.toByteArray(Charsets.US_ASCII) + salt + nonce + encrypted
            } finally {
                salt.fill(0)
                nonce.fill(0)
            }
        } finally {
            password.fill('\\u0000')
        }
    }

    fun decrypt(payload: ByteArray, password: CharArray): ByteArray {
        try {
            require(payload.size >= 48) { "ملف الخزنة غير صالح" }
            require(String(payload.copyOfRange(0, 4), Charsets.US_ASCII) == MAGIC) {
                "صيغة الملف غير معروفة"
            }
            val salt = payload.copyOfRange(4, 20)
            val nonce = payload.copyOfRange(20, 32)
            val encrypted = payload.copyOfRange(32, payload.size)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, derive(password, salt), GCMParameterSpec(128, nonce))
                return cipher.doFinal(encrypted)
            } finally {
                salt.fill(0)
                nonce.fill(0)
                encrypted.fill(0)
            }
        } finally {
            password.fill('\\u0000')
        }
    }

    /** Encrypts an input stream without holding the complete source file in memory. */
    fun saveEncrypted(input: InputStream, target: File, password: CharArray) {
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, derive(password, salt), GCMParameterSpec(128, nonce))
        val buffer = ByteArray(BUFFER_SIZE)
        try {
            FileOutputStream(target).use { output ->
                output.write(MAGIC.toByteArray(Charsets.US_ASCII))
                output.write(salt)
                output.write(nonce)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) {
                        val encrypted = cipher.update(buffer, 0, count)
                        if (encrypted != null) output.write(encrypted)
                    }
                }
                val finalBytes = cipher.doFinal()
                output.write(finalBytes)
                output.fd.sync()
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            buffer.fill(0)
        }
    }

    /**
     * Decrypts to a temporary destination. The caller should only expose the file
     * after this method returns: GCM authentication is checked by doFinal().
     */
    fun decryptToFile(source: File, target: File, password: CharArray) {
        val buffer = ByteArray(BUFFER_SIZE)
        val staging = File(
            target.parentFile ?: error("مسار التصدير غير صالح"),
            ".${target.name}.decrypt-${java.util.UUID.randomUUID()}.tmp"
        )
        try {
            FileInputStream(source).use { raw ->
                val input = DataInputStream(raw)
                val magic = ByteArray(4)
                input.readFully(magic)
                require(String(magic, Charsets.US_ASCII) == MAGIC) { "صيغة الملف غير معروفة" }
                val salt = ByteArray(16)
                val nonce = ByteArray(12)
                input.readFully(salt)
                input.readFully(nonce)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, derive(password, salt), GCMParameterSpec(128, nonce))
                FileOutputStream(staging).use { output ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > 0) {
                            val plain = cipher.update(buffer, 0, count)
                            if (plain != null) {
                                try {
                                    output.write(plain)
                                } finally {
                                    plain.fill(0)
                                }
                            }
                        }
                    }
                    val finalBytes = cipher.doFinal()
                    try {
                        output.write(finalBytes)
                        output.fd.sync()
                    } finally {
                        finalBytes.fill(0)
                    }
                }
            }
            // Publish the plaintext export only after GCM authentication succeeds.
            check(!target.exists()) { "ملف التصدير موجود بالفعل" }
            check(staging.renameTo(target)) { "تعذر إنهاء ملف التصدير" }
        } catch (e: Exception) {
            throw e
        } finally {
            staging.delete()
            buffer.fill(0)
            password.fill('\u0000')
        }
    }

    fun saveEncrypted(source: ByteArray, target: File, password: CharArray) {
        target.writeBytes(encrypt(source, password))
    }

    fun readEncrypted(source: File, password: CharArray): ByteArray =
        decrypt(source.readBytes(), password)
}
