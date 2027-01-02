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
 * Accepts only ordinary relative backup paths. Hidden internal directories,
 * traversal segments and platform-specific path separators are rejected.
 */
internal fun isSafeBackupPath(name: String): Boolean {
    if (name.startsWith('/') || name.contains('\\')) return false
    val segments = name.split('/')
    return segments.all { segment ->
        segment.isNotBlank() && segment != "." && segment != ".." &&
            !segment.startsWith(".") && !segment.contains(':')
    }
}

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

    /** Root of the local vault; callers may browse child folders but cannot escape it. */
    fun rootFolder(): File = root

    fun listFolders(parent: File = root): List<File> {
        require(isVaultDirectory(parent)) { "المجلد خارج الخزنة" }
        return parent.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
    }

    fun listFiles(parent: File = root): List<File> {
        require(isVaultDirectory(parent)) { "المجلد خارج الخزنة" }
        return parent.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".vault") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    private val trashFolder: File
        get() = File(root, ".trash")

    /** Sidecar metadata preserves the original relative folder without touching file bytes. */
    private val trashMetadataFolder: File
        get() = File(root, ".trash-meta")

    fun listTrashFiles(): List<File> {
        val trash = trashFolder
        if (!trash.isDirectory) return emptyList()
        return trash.listFiles()?.filter { isVaultFile(it) }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    fun moveToTrash(file: File): Boolean {
        if (!isVaultFile(file) || file.parentFile?.canonicalFile == trashFolder.canonicalFile) return false
        val trash = trashFolder
        if (!trash.exists() && !trash.mkdir()) return false
        val metadata = trashMetadataFolder
        if (!metadata.exists() && !metadata.mkdir()) return false
        val target = File(trash, file.name)
        val sidecar = File(metadata, file.name + ".path")
        if (target.exists() || sidecar.exists()) return false
        val rootPrefix = root.canonicalPath + File.separator
        val sourcePath = file.canonicalPath
        if (!sourcePath.startsWith(rootPrefix)) return false
        val relativeParent = file.parentFile?.canonicalPath
            ?.removePrefix(root.canonicalPath)
            ?.trimStart(File.separatorChar)
            .orEmpty()
        return try {
            sidecar.writeText(relativeParent, Charsets.UTF_8)
            if (file.renameTo(target)) true else {
                sidecar.delete()
                false
            }
        } catch (_: Exception) {
            sidecar.delete()
            false
        }
    }

    /**
     * Restores to the original folder recorded at deletion time. If that folder
     * no longer exists, it is recreated safely beneath the vault root.
     */
    fun restoreFromTrash(file: File, targetFolder: File = root): Boolean {
        if (!isVaultFile(file) || file.parentFile?.canonicalFile != trashFolder.canonicalFile) return false
        val sidecar = File(trashMetadataFolder, file.name + ".path")
        val relativeParent = try {
            if (sidecar.isFile) sidecar.readText(Charsets.UTF_8) else ""
        } catch (_: Exception) {
            return false
        }
        val segments = if (relativeParent.isBlank()) emptyList() else relativeParent.split(File.separatorChar)
        if (segments.any { it.isBlank() || it == "." || it == ".." || it.startsWith(".") || it.contains('/') || it.contains('\\') }) return false
        var destination = root
        for (segment in segments) {
            destination = File(destination, segment)
            if (!destination.exists() && !destination.mkdir()) return false
            if (!isVaultDirectory(destination)) return false
        }
        // Legacy trash entries without metadata use the caller-provided safe folder.
        if (!sidecar.exists()) {
            if (!isVaultDirectory(targetFolder)) return false
            destination = targetFolder
        }
        val target = File(destination, file.name)
        if (target.exists() || !file.renameTo(target)) return false
        sidecar.delete()
        return true
    }

    fun deletePermanently(file: File): Boolean {
        if (!isVaultFile(file) || file.parentFile?.canonicalFile != trashFolder.canonicalFile) return false
        val deleted = file.delete()
        if (deleted) File(trashMetadataFolder, file.name + ".path").delete()
        return deleted
    }

    fun listAllFiles(): List<File> {
        val result = mutableListOf<File>()
        fun walk(folder: File) {
            folder.listFiles()?.forEach { child ->
                when {
                    child.isDirectory && child.canonicalFile != trashFolder.canonicalFile &&
                        !child.name.startsWith(".") -> walk(child)
                    isVaultFile(child) && child.parentFile?.canonicalFile != trashFolder.canonicalFile ->
                        result.add(child)
                }
            }
        }
        walk(root)
        return result.sortedByDescending { it.lastModified() }
    }

    fun createFolder(parent: File, name: String): File {
        require(isVaultDirectory(parent)) { "المجلد الأب خارج الخزنة" }
        val safeName = sanitizeFolderName(name)
        require(safeName.isNotBlank()) { "اسم المجلد غير صالح" }
        val folder = File(parent, safeName)
        check(!folder.exists()) { "يوجد مجلد أو ملف بهذا الاسم بالفعل" }
        check(folder.mkdir()) { "تعذر إنشاء المجلد" }
        return folder
    }

    fun moveStoredFile(file: File, targetFolder: File): File {
        require(isVaultFile(file)) { "الملف المصدر غير موجود داخل الخزنة" }
        require(isVaultDirectory(targetFolder)) { "المجلد الهدف خارج الخزنة" }
        check(targetFolder.canonicalFile != file.parentFile?.canonicalFile) { "الملف موجود بالفعل في هذا المجلد" }
        val target = File(targetFolder, file.name)
        check(!target.exists()) { "يوجد ملف بالاسم نفسه في المجلد الهدف" }
        check(file.renameTo(target)) { "تعذر نقل الملف" }
        return target
    }

    /** Renames a vault folder without touching any of its contents. */
    fun renameFolder(folder: File, newName: String): File {
        require(isVaultDirectory(folder) && folder.canonicalFile != root.canonicalFile) {
            "لا يمكن إعادة تسمية جذر الخزنة أو مجلد خارجها"
        }
        require(folder.isDirectory) { "العنصر المحدد ليس مجلداً" }
        val safeName = sanitizeFolderName(newName)
        require(safeName.isNotBlank()) { "اسم المجلد غير صالح" }
        val parent = folder.parentFile ?: error("تعذر تحديد المجلد الأب")
        val target = File(parent, safeName)
        if (target.canonicalFile == folder.canonicalFile) return folder
        check(!target.exists()) { "يوجد مجلد أو ملف بهذا الاسم بالفعل" }
        check(folder.renameTo(target)) { "تعذرت إعادة تسمية المجلد" }
        return target
    }

    /** Deletes only an empty folder; never recursively removes user files. */
    fun removeEmptyFolder(folder: File): Boolean {
        if (!isVaultDirectory(folder) || folder.canonicalFile == root.canonicalFile) return false
        if (!folder.isDirectory || folder.list()?.isNotEmpty() != false) return false
        return folder.delete()
    }

    /** Copies the original bytes directly into the selected local folder; no encryption. */
    fun importFile(
        displayName: String,
        input: InputStream,
        password: CharArray,
        folder: File = root
    ): String {
        try {
            require(isVaultDirectory(folder)) { "مجلد الحفظ خارج الخزنة" }
            val safe = sanitizeName(displayName)
            val id = UUID.randomUUID().toString() + "_" + safe + ".vault"
            val target = File(folder, id)
            val temp = File(folder, id + ".tmp")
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

    /**
     * Creates an independent byte-for-byte copy inside the vault.
     * The source remains untouched and the new file receives a fresh internal ID.
     */
    fun copyStoredFile(file: File): File {
        require(isVaultFile(file)) { "الملف المصدر غير موجود داخل الخزنة" }
        val name = sanitizeName(displayName(file))
        val id = UUID.randomUUID().toString() + "_" + name + ".vault"
        val parent = file.parentFile ?: root
        val target = File(parent, id)
        val temp = File(parent, id + ".tmp")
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
        val target = File(file.parentFile ?: root, internalId + "_" + safeName + ".vault")
        if (target == file) return file
        check(!target.exists()) { "يوجد ملف بهذا الاسم بالفعل" }
        check(file.renameTo(target)) { "تعذرت إعادة تسمية الملف" }
        return target
    }

    /** Moves a file to the private recycle bin; bytes remain unchanged and recoverable. */
    fun remove(file: File): Boolean = moveToTrash(file)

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
    fun createBackup(target: File, files: List<File> = listAllFiles()) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tmp")
        try {
            ZipOutputStream(FileOutputStream(temp).buffered()).use { zip ->
                files.forEach { file ->
                    require(isVaultFile(file) && file.parentFile?.canonicalFile != trashFolder.canonicalFile) {
                        "توجد ملفات محددة لم تعد موجودة داخل الخزنة أو موجودة في سلة المحذوفات"
                    }
                    val rootPrefix = root.canonicalPath + File.separator
                    val canonicalPath = file.canonicalPath
                    require(canonicalPath.startsWith(rootPrefix)) { "مسار الملف خارج الخزنة" }
                    val relativePath = canonicalPath.removePrefix(rootPrefix)
                        .replace(File.separatorChar, '/')
                    val entry = ZipEntry(relativePath)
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
        val createdDirectories = mutableListOf<File>()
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
                    val segments = name.split('/')
                    val safePath = isSafeBackupPath(name)
                    val shouldRestore = !entry.isDirectory && safePath &&
                        segments.lastOrNull()?.endsWith(".vault", ignoreCase = false) == true

                    var target: File? = null
                    if (shouldRestore) {
                        var parent = root
                        for (segment in segments.dropLast(1)) {
                            parent = File(parent, segment)
                            check(isVaultDirectory(parent) || !parent.exists()) {
                                "مسار مجلد غير صالح في النسخة الاحتياطية"
                            }
                            if (!parent.exists()) {
                                check(parent.mkdir()) { "تعذر إنشاء مجلد مستعاد" }
                                createdDirectories.add(parent)
                            } else {
                                check(parent.isDirectory) { "يتعارض اسم مجلد مع ملف موجود" }
                            }
                        }
                        val storedName = segments.last()
                        val originalName = storedName.substringAfter('_').removeSuffix(".vault")
                        target = File(parent, UUID.randomUUID().toString() + "_" +
                            sanitizeName(originalName) + ".vault")
                    }
                    val temp = target?.let { File(it.parentFile, it.name + ".tmp") }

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
            createdDirectories.asReversed().forEach { it.delete() }
            throw e
        }
    }

    private fun FileOutputStreamOrNull(file: File?): FileOutputStream? =
        file?.let { FileOutputStream(it) }

    fun displayName(file: File): String =
        file.name.substringAfter('_').removeSuffix(".vault").replace('_', ' ')

    private fun isVaultDirectory(directory: File): Boolean {
        val canonicalRoot = root.canonicalFile
        val canonicalDirectory = directory.canonicalFile
        return canonicalDirectory == canonicalRoot ||
            (canonicalDirectory.path.startsWith(canonicalRoot.path + File.separator) &&
                canonicalDirectory.isDirectory)
    }

    private fun isVaultFile(file: File): Boolean {
        val canonicalRoot = root.canonicalFile
        val canonicalFile = file.canonicalFile
        return canonicalFile.path.startsWith(canonicalRoot.path + File.separator) &&
            canonicalFile.isFile && canonicalFile.name.endsWith(".vault")
    }

    private fun sanitizeFolderName(name: String): String =
        name.trim()
            .replace(Regex("[/\\\\:*?\"<>|]"), "_")
            .replace(Regex("\\p{Cntrl}"), "_")
            .take(80)
            .takeUnless { it == "." || it == ".." }
            .orEmpty()

    private fun sanitizeName(name: String): String =
        name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
            .take(100).ifBlank { "private_file" }
}
