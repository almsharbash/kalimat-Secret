package com.sirr.vault

import android.content.Context
import java.io.File

class VaultStore(context: Context) {
    private val root = File(context.filesDir, "private_vault").apply { mkdirs() }
    private val marker = File(root, ".password-check")

    fun hasPassword(): Boolean = marker.exists()

    /**
     * Password arrays passed to this store are treated as short-lived secrets
     * and are cleared before the method returns.
     */
    fun setPassword(password: CharArray) {
        try {
            require(password.size >= 6) { "استخدم 6 أحرف أو أرقام على الأقل" }
            val check = VaultCrypto.encrypt("SIRR-VAULT-OK".toByteArray(), password)
            marker.writeBytes(check)
        } finally {
            password.fill('\u0000')
        }
    }

    fun verifyPassword(password: CharArray): Boolean = try {
        String(VaultCrypto.readEncrypted(marker, password)) == "SIRR-VAULT-OK"
    } catch (_: Exception) {
        false
    } finally {
        password.fill('\u0000')
    }

    fun importFile(displayName: String, bytes: ByteArray, password: CharArray): String {
        try {
            val safe = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
                .ifBlank { "private_file" }
            val id = "${System.currentTimeMillis()}_${safe}.svault"
            VaultCrypto.saveEncrypted(bytes, File(root, id), password)
            return id
        } finally {
            password.fill('\u0000')
        }
    }

    fun listFiles(): List<File> = root.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".svault") }
        ?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun remove(file: File) {
        if (file.parentFile?.canonicalFile == root.canonicalFile) {
            file.delete()
        }
    }

    fun exportBytes(file: File, password: CharArray): ByteArray {
        try {
            require(file.parentFile?.canonicalFile == root.canonicalFile && file.isFile) {
                "الملف غير موجود داخل الخزنة"
            }
            return VaultCrypto.readEncrypted(file, password)
        } finally {
            password.fill('\u0000')
        }
    }

    fun displayName(file: File): String =
        file.name.substringAfter('_').removeSuffix(".svault").replace('_', ' ')
}
