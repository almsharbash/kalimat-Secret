package com.sirr.vault

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

class VaultStore(context: Context) {
    private val root = File(context.filesDir, "private_vault").apply { mkdirs() }
    private val marker = File(root, ".password-check")

    fun hasPassword(): Boolean = marker.isFile && marker.length() > 0L

    fun setPassword(password: CharArray) {
        val temp = File(root, ".password-check-" + UUID.randomUUID().toString() + ".tmp")
        try {
            require(password.size >= 6) { "استخدم 6 أحرف أو أرقام على الأقل" }
            check(!marker.exists()) { "إعداد كلمة المرور موجود بالفعل" }
            val checkBytes = VaultCrypto.encrypt("SIRR-VAULT-OK".toByteArray(), password)
            try {
                FileOutputStream(temp).use { output ->
                    output.write(checkBytes)
                    output.fd.sync()
                }
            } finally {
                checkBytes.fill(0)
            }
            check(temp.renameTo(marker)) { "تعذر حفظ إعداد كلمة المرور" }
        } finally {
            temp.delete()
            password.fill('\u0000')
        }
    }

    fun verifyPassword(password: CharArray): Boolean {
        return try {
            if (!hasPassword()) {
                false
            } else {
                val plain = VaultCrypto.readEncrypted(marker, password)
                try {
                    plain.contentEquals("SIRR-VAULT-OK".toByteArray())
                } finally {
                    plain.fill(0)
                }
            }
        } catch (_: Exception) {
            false
        } finally {
            password.fill('\u0000')
        }
    }

    /** Streams the selected document directly into encrypted vault storage. */
    fun importFile(displayName: String, input: InputStream, password: CharArray): String {
        val safe = displayName.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").let { if (it.length > 80) it.take(70) + it.takeLast(10) else it }
            .ifBlank { "private_file" }
        val id = UUID.randomUUID().toString() + "_" + safe + ".svault"
        val target = File(root, id)
        val temp = File(root, id + ".tmp")
        try {
            VaultCrypto.saveEncrypted(input, temp, password)
            check(temp.renameTo(target)) { "تعذر تثبيت الملف المشفر داخل الخزنة" }
            return id
        } catch (e: Exception) {
            temp.delete()
            target.delete()
            throw e
        } finally {
            password.fill('\u0000')
        }
    }

    fun listFiles(): List<File> = root.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".svault") }
        ?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun remove(file: File): Boolean {
        // Resolve the complete target path so a symlink cannot pass a
        // parent-only check and point outside the private vault directory.
        val canonicalRoot = root.canonicalFile
        val canonicalTarget = file.canonicalFile
        if (canonicalTarget.parentFile != canonicalRoot || !canonicalTarget.isFile) {
            return false
        }
        return canonicalTarget.delete()
    }

    /** Writes authenticated plaintext to a caller-owned temporary export file. */
    fun exportToFile(file: File, target: File, password: CharArray) {
        try {
            require(file.parentFile?.canonicalFile == root.canonicalFile && file.isFile) {
                "الملف غير موجود داخل الخزنة"
            }
            target.parentFile?.mkdirs()
            VaultCrypto.decryptToFile(file, target, password)
        } finally {
            password.fill('\u0000')
        }
    }

    fun displayName(file: File): String =
        file.name.substringAfter('_').removeSuffix(".svault").replace('_', ' ')
}
