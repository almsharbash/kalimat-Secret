package com.sirr.vault

import java.io.File

/**
 * Local-only file-management facade for the vault.
 *
 * Keeps file operations out of the Compose screen and delegates all path validation
 * and byte-level changes to VaultStore. No network, cloud, or content encryption.
 */
class LocalVaultFileManager(
    private val store: VaultStore
) {
    enum class SortOrder { NEWEST, NAME, SIZE }

    data class Entry(
        val file: File,
        val displayName: String,
        val sizeBytes: Long,
        val modifiedAt: Long,
        val extension: String
    )

    fun list(
        folder: File = store.rootFolder(),
        query: String = "",
        sortOrder: SortOrder = SortOrder.NEWEST
    ): List<Entry> {
        val normalizedQuery = query.trim()
        val entries = store.listFiles(folder)
            .map { file ->
                val name = store.displayName(file)
                Entry(
                    file = file,
                    displayName = name,
                    sizeBytes = file.length(),
                    modifiedAt = file.lastModified(),
                    extension = name.substringAfterLast('.', "").lowercase()
                )
            }
            .filter { normalizedQuery.isBlank() || it.displayName.contains(normalizedQuery, ignoreCase = true) }

        return when (sortOrder) {
            SortOrder.NEWEST -> entries.sortedByDescending { it.modifiedAt }
            SortOrder.NAME -> entries.sortedBy { it.displayName.lowercase() }
            SortOrder.SIZE -> entries.sortedByDescending { it.sizeBytes }
        }
    }

    fun copy(entry: Entry): Entry {
        val copied = store.copyStoredFile(entry.file)
        return copied.toEntry()
    }

    fun rename(entry: Entry, newName: String): Entry {
        val renamed = store.renameStoredFile(entry.file, newName)
        return renamed.toEntry()
    }

    fun delete(entry: Entry): Boolean = store.remove(entry.file)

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
