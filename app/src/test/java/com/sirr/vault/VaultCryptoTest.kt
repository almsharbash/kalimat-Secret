package com.sirr.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VaultCryptoTest {
    @Test
    fun encryptDecryptRoundTrip() {
        val password = "correct horse battery".toCharArray()
        val original = "private vault regression test".toByteArray()

        val encrypted = VaultCrypto.encrypt(original, password.copyOf())
        val decrypted = VaultCrypto.decrypt(encrypted, password.copyOf())

        assertArrayEquals(original, decrypted)
        decrypted.fill(0)
        encrypted.fill(0)
        password.fill('\\u0000')
    }

    @Test
    fun wrongPasswordIsRejected() {
        val encrypted = VaultCrypto.encrypt(
            "authenticated content".toByteArray(),
            "right-password".toCharArray()
        )

        var rejected = false
        try {
            VaultCrypto.decrypt(encrypted, "wrong-password".toCharArray())
        } catch (_: Exception) {
            rejected = true
        } finally {
            encrypted.fill(0)
        }

        assertTrue("AES-GCM must reject an incorrect password", rejected)
    }

    @Test
    fun streamingFileRoundTripPreservesLargeContent() {
        val directory = Files.createTempDirectory("sirr-vault-test").toFile()
        val source = File(directory, "source.bin")
        val encrypted = File(directory, "stored.svault")
        val exported = File(directory, "exported.bin")
        val original = ByteArray(256 * 1024) { index -> (index * 31).toByte() }

        try {
            source.writeBytes(original)
            VaultCrypto.saveEncrypted(
                source.inputStream(),
                encrypted,
                "stream-password".toCharArray()
            )
            VaultCrypto.decryptToFile(
                encrypted,
                exported,
                "stream-password".toCharArray()
            )

            assertArrayEquals(original, exported.readBytes())
        } finally {
            original.fill(0)
            directory.deleteRecursively()
        }
    }

    @Test
    fun tamperedCiphertextDoesNotPublishPlaintextExport() {
        val directory = Files.createTempDirectory("sirr-vault-tamper-test").toFile()
        val source = File(directory, "source.bin")
        val encrypted = File(directory, "stored.svault")
        val exported = File(directory, "exported.bin")

        try {
            source.writeBytes("must remain authenticated".toByteArray())
            VaultCrypto.saveEncrypted(
                source.inputStream(),
                encrypted,
                "tamper-password".toCharArray()
            )
            val damaged = encrypted.readBytes()
            damaged[damaged.lastIndex] = (damaged.last().toInt() xor 0x01).toByte()
            encrypted.writeBytes(damaged)
            damaged.fill(0)

            var rejected = false
            try {
                VaultCrypto.decryptToFile(
                    encrypted,
                    exported,
                    "tamper-password".toCharArray()
                )
            } catch (_: Exception) {
                rejected = true
            }

            assertTrue("AES-GCM must reject modified ciphertext", rejected)
            assertFalse("Unauthenticated plaintext must not be published", exported.exists())
            assertTrue(
                "Temporary plaintext staging files must be removed",
                directory.listFiles()?.none { it.name.contains(".decrypt-") } ?: true
            )
        } finally {
            directory.deleteRecursively()
        }
    }
}
