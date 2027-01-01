package com.sirr.vault

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Local vault storage. User files are stored byte-for-byte, without encryption.
 * The password check protects the app entry only; it is not used to transform files.
 */
class VaultStore(context: Context) {
    private companion object {
        const val MAX_BACKUP_ENTRIES = 100_000
        const val MAX_BACKUP_ENTRY_BYTES = 10L * 1024 * 1024 * 1024
        const val MAX_BACKUP_TOTAL_BYTES = 20L * 1024 * 1024 * 1024
    }

    private val root = File(context.filesDir, "private_vault").apply { mkdirs() }
    private val marker = File(root, ".password-check")
    private val random = SecureRandom()

    fun hasPassword(): Boolean = marker.isFile && marker.length() == 48L

    fun setPassword(password: CharArray) {
        try {
            require(password.size >= 6) { "استخدم 6 أحرف أو أرقام على الأقل" }
            check(!marker.exists()) { "إعداد كلمة المرور موجود بالفعل" }
            val salt = ByteArray(16).also(random::nextBytes)
            val digest = passwordDigest(password, salt)
            FileOutputStream(marker).use { output ->
                output.write(salt)
                output.write(digest)
                output.fd.sync()
            }
            salt.fill(0)
            digest.fill(0)
        } finally {
            password.fill('\u0000')
        }
    }

    fun verifyPassword(password: CharArray): Boolean {
        return try {
            if (!hasPassword()) return false
            val stored = marker.readBytes()
            val salt = stored.copyOfRange(0, 16)
            val expected = stored.copyOfRange(16, 48)
            val actual = passwordDigest(password, salt)
            try {
                MessageDigest.isEqual(expected, actual)
            } finally {
                stored.fill(0)
                salt.fill(0)
                expected.fill(0)
                actual.fill(0)
            }
        } catch (_: Exception) {
            false
        } finally {
            password.fill('\u0000')
        }
    }

    private fun passwordDigest(password: CharArray, salt: ByteArray): ByteArray {
        val bytes = String(password).toByteArray(Charsets.UTF_8)
        return try {
            MessageDigest.getInstance("SHA-256").digest(salt + bytes)
        } finally {
            bytes.fill(0)
        }
    }

    /** Copies the original bytes directly into the local vault; no encryption. */
    fun importFile(displayName: String, input: InputStream, password: CharArray): String {
        try {
            val safe = sanitizeName(displayName)
            val id = UUID.randomUUID().toString() + "_" + safe + ".vault"
            val target = File(root, id)
            val temp = File(root, id + ".tmp")
            try {
                input.use { source ->
                    FileOutputStream(temp).use { output ->
                        source.copyTo(output)
                        output.fd.sync()
                    }
                }
                check(temp.renameTo(target)) { "تعذر حفظ الملف داخل الخزنة" }
                return id
            } catch (e: Exception) {
                temp.delete()
                target.delete()
                throw e
            }
        } finally {
            password.fill('\u0000')
        }
    }

    fun listFiles(): List<File> = root.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".vault") }
        ?.sortedByDescending { it.lastModified() } ?: emptyList()

    /**
     * Creates an independent byte-for-byte copy inside the vault.
     * The source remains untouched and the new file receives a fresh internal ID.
     */
    fun copyStoredFile(file: File): File {
        require(isVaultFile(file)) { "الملف المصدر غير موجود داخل الخزنة" }
        val name = sanitizeName(displayName(file))
        val id = UUID.randomUUID().toString() + "_" + name + ".vault"
        val target = File(root, id)
        val temp = File(root, id + ".tmp")
        try {
            FileInputStream(file).use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            check(temp.renameTo(target)) { "تعذر إنشاء نسخة الملف داخل الخزنة" }
            return target
        } catch (e: Exception) {
            temp.delete()
            target.delete()
            throw e
        }
    }

    /**
     * Renames the display name without changing the file contents or internal identity.
     * The operation is an atomic same-directory rename and refuses to overwrite a file.
     */
    fun renameStoredFile(file: File, newDisplayName: String): File {
        require(isVaultFile(file)) { "الملف غير موجود داخل الخزنة" }
        val safeName = sanitizeName(newDisplayName)
        require(safeName.isNotBlank()) { "اسم الملف غير صالح" }
        val internalId = file.name.substringBefore('_')
        val target = File(root, internalId + "_" + safeName + ".vault")
        if (target == file) return file
        check(!target.exists()) { "يوجد ملف بهذا الاسم بالفعل" }
        check(file.renameTo(target)) { "تعذرت إعادة تسمية الملف" }
        return target
    }

    fun remove(file: File): Boolean {
        val canonicalRoot = root.canonicalFile
        val canonicalTarget = file.canonicalFile
        if (canonicalTarget.parentFile != canonicalRoot || !canonicalTarget.isFile ||
            !canonicalTarget.name.endsWith(".vault")) return false
        return canonicalTarget.delete()
    }

    /** Copies the original, unencrypted bytes to a caller-owned destination. */
    fun exportToFile(file: File, target: File, password: CharArray) {
        try {
            require(isVaultFile(file)) { "الملف غير موجود داخل الخزنة" }
            target.parentFile?.mkdirs()
            FileInputStream(file).use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
        } finally {
            password.fill('\u0000')
        }
    }

    /** Creates a portable ZIP backup containing the original file bytes and names. */
    fun createBackup(target: File, files: List<File> = listFiles()) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tmp")
        try {
            ZipOutputStream(FileOutputStream(temp).buffered()).use { zip ->
                files.forEach { file ->
                    require(isVaultFile(file)) { "توجد ملفات محددة لم تعد موجودة داخل الخزنة" }
                    val entry = ZipEntry(file.name)
                    zip.putNextEntry(entry)
                    FileInputStream(file).use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            check(temp.renameTo(target)) { "تعذر إكمال ملف النسخة الاحتياطية" }
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    /**
     * Restores a portable backup. New files are staged one at a time and tracked;
     * if the archive is damaged or storage fails, every file created by this
     * restore operation is removed so the vault is not left half-restored.
     * Existing vault files are never overwritten or modified.
     */
    fun restoreBackup(input: InputStream): Int {
        val restoredFiles = mutableListOf<File>()
        var expandedBytes = 0L
        var archiveEntries = 0

        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    archiveEntries++
                    check(archiveEntries <= MAX_BACKUP_ENTRIES) {
                        "تحتوي النسخة الاحتياطية على عدد مدخلات يتجاوز الحد المسموح"
                    }

                    val name = entry.name
                    val shouldRestore = !entry.isDirectory &&
                        name.endsWith(".vault", ignoreCase = false) &&
                        !name.contains('/') && !name.contains('\\\\') &&
                        name != "." && name != ".."

                    val target = if (shouldRestore) {
                        val originalName = name.substringAfter('_').removeSuffix(".vault")
                        File(root, UUID.randomUUID().toString() + "_" +
                            sanitizeName(originalName) + ".vault")
                    } else null
                    val temp = target?.let { File(root, it.name + ".tmp") }

                    try {
                        temp?.let { check(!it.exists()) { "ملف مؤقت موجود مسبقاً" } }
                        FileOutputStreamOrNull(temp).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var entryBytes = 0L
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                entryBytes += count
                                expandedBytes += count
                                check(entryBytes <= MAX_BACKUP_ENTRY_BYTES &&
                                    expandedBytes <= MAX_BACKUP_TOTAL_BYTES) {
                                    "حجم البيانات داخل النسخة الاحتياطية يتجاوز الحد المسموح"
                                }
                                output?.write(buffer, 0, count)
                            }
                            output?.fd?.sync()
                        }
                        if (target != null && temp != null) {
                            check(temp.renameTo(target)) { "تعذر استعادة أحد الملفات" }
                            restoredFiles.add(target)
                        }
                    } catch (e: Exception) {
                        temp?.delete()
                        target?.delete()
                        throw e
                    } finally {
                        zip.closeEntry()
                    }
                }
            }
            return restoredFiles.size
        } catch (e: Exception) {
            restoredFiles.forEach { it.delete() }
            throw e
        }
    }

    private fun FileOutputStreamOrNull(file: File?): FileOutputStream? =
        file?.let { FileOutputStream(it) }

    fun displayName(file: File): String =
        file.name.substringAfter('_').removeSuffix(".vault").replace('_', ' ')

    private fun isVaultFile(file: File): Boolean =
        file.canonicalFile.parentFile == root.canonicalFile &&
            file.isFile && file.name.endsWith(".vault")

    private fun sanitizeName(name: String): String =
        name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
            .take(100).ifBlank { "private_file" }
}
