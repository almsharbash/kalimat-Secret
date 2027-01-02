package com.sirr.vault

import java.io.File
import java.io.InputStream

/**
 * Domain-facing contract for all user-visible vault file operations.
 * UI code depends on this contract rather than reaching into VaultStore.
 */
interface VaultFileRepository {
    fun list(folder: File, query: String = "", sortOrder: LocalVaultFileManager.SortOrder = LocalVaultFileManager.SortOrder.NEWEST): List<LocalVaultFileManager.Entry>
    fun listFolders(folder: File): List<File>
    fun listAllFiles(): List<File>
    fun displayName(file: File): String
    fun importFile(displayName: String, input: InputStream, password: CharArray, folder: File): String
    fun createBackup(target: File, files: List<File>? = null)
    fun restoreBackup(input: InputStream): Int
    fun createFolder(parent: File, name: String): File
    fun renameFolder(folder: File, newName: String): File
    fun deleteEmptyFolder(folder: File): Boolean
    fun move(entry: LocalVaultFileManager.Entry, targetFolder: File): LocalVaultFileManager.Entry
    fun moveFile(file: File, targetFolder: File): File
    fun copyFile(file: File): File
    fun renameFile(file: File, newName: String): File
    fun copy(entry: LocalVaultFileManager.Entry): LocalVaultFileManager.Entry
    fun rename(entry: LocalVaultFileManager.Entry, newName: String): LocalVaultFileManager.Entry
    fun moveToTrash(entry: LocalVaultFileManager.Entry): Boolean
    fun moveFileToTrash(file: File): Boolean
    fun listTrash(): List<File>
    fun restoreFromTrash(file: File): Boolean
    fun deletePermanently(file: File): Boolean
}

/**
 * Local-only implementation. VaultStore remains the single authority for
 * canonical-path validation and byte-level persistence.
 */
class LocalVaultFileManager(
    private val store: VaultStore
) : VaultFileRepository {
    enum class SortOrder { NEWEST, NAME, SIZE }

    data class Entry(
        val file: File,
        val displayName: String,
        val sizeBytes: Long,
        val modifiedAt: Long,
        val extension: String
    )

    override fun list(
        folder: File,
        query: String,
        sortOrder: SortOrder
    ): List<Entry> {
        val normalizedQuery = query.trim()
        val entries = store.listFiles(folder)
            .map { it.toEntry() }
            .filter { normalizedQuery.isBlank() || it.displayName.contains(normalizedQuery, ignoreCase = true) }

        return when (sortOrder) {
            SortOrder.NEWEST -> entries.sortedByDescending { it.modifiedAt }
            SortOrder.NAME -> entries.sortedBy { it.displayName.lowercase() }
            SortOrder.SIZE -> entries.sortedByDescending { it.sizeBytes }
        }
    }

    override fun listFolders(folder: File): List<File> = store.listFolders(folder)

    override fun listAllFiles(): List<File> = store.listAllFiles()

    override fun displayName(file: File): String = store.displayName(file)

    override fun importFile(displayName: String, input: InputStream, password: CharArray, folder: File): String =
        store.importFile(displayName, input, password, folder)

    override fun createBackup(target: File, files: List<File>?) {
        if (files == null) store.createBackup(target) else store.createBackup(target, files)
    }

    override fun restoreBackup(input: InputStream): Int = store.restoreBackup(input)

    override fun createFolder(parent: File, name: String): File =
        store.createFolder(parent, name)

    override fun renameFolder(folder: File, newName: String): File =
        store.renameFolder(folder, newName)

    override fun deleteEmptyFolder(folder: File): Boolean =
        store.removeEmptyFolder(folder)

    override fun move(entry: Entry, targetFolder: File): Entry =
        store.moveStoredFile(entry.file, targetFolder).toEntry()

    override fun moveFile(file: File, targetFolder: File): File =
        store.moveStoredFile(file, targetFolder)

    override fun copyFile(file: File): File = store.copyStoredFile(file)

    override fun renameFile(file: File, newName: String): File =
        store.renameStoredFile(file, newName)

    override fun copy(entry: Entry): Entry =
        store.copyStoredFile(entry.file).toEntry()

    override fun rename(entry: Entry, newName: String): Entry =
        store.renameStoredFile(entry.file, newName).toEntry()

    override fun moveToTrash(entry: Entry): Boolean = store.moveToTrash(entry.file)

    override fun moveFileToTrash(file: File): Boolean = store.moveToTrash(file)

    override fun listTrash(): List<File> = store.listTrashFiles()

    override fun restoreFromTrash(file: File): Boolean = store.restoreFromTrash(file)

    override fun deletePermanently(file: File): Boolean = store.deletePermanently(file)

    private fun File.toEntry(): Entry {
        val name = store.displayName(this)
        return Entry(
            file = this,
            displayName = name,
            sizeBytes = length(),
            modifiedAt = lastModified(),
            extension = name.substringAfterLast('.', "").lowercase()
        )
    }
}
