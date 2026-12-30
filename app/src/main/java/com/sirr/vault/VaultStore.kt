package com.sirr.vault

import android.content.Context
import java.io.File

class VaultStore(context: Context) {
    private val root = File(context.filesDir, "private_vault").apply { mkdirs() }
    private val marker = File(root, ".password-check")

    fun hasPassword(): Boolean = marker.exists()

    fun setPassword(password: CharArray) {
        require(password.size >= 6) { "استخدم 6 أحرف أو أرقام على الأقل" }
        val check = VaultCrypto.encrypt("SIRR-VAULT-OK".toByteArray(), password)
        marker.writeBytes(check)
    }

    fun verifyPassword(password: CharArray): Boolean = try {
        String(VaultCrypto.readEncrypted(marker, password)) == "SIRR-VAULT-OK"
    } catch (_: Exception) { false }

    fun importFile(displayName: String, bytes: ByteArray, password: CharArray): String {
        val safe = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
            .ifBlank { "private_file" }
        val id = "${System.currentTimeMillis()}_${safe}.svault"
        VaultCrypto.saveEncrypted(bytes, File(root, id), password)
        return id
    }

    fun listFiles(): List<File> = root.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".svault") }
        ?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun remove(file: File) { file.delete() }

    fun exportBytes(file: File, password: CharArray): ByteArray =
        VaultCrypto.readEncrypted(file, password)

    fun displayName(file: File): String =
        file.name.substringAfter('_').removeSuffix(".svault").replace('_', ' ')
}
