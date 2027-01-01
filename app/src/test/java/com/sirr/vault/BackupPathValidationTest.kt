package com.sirr.vault

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPathValidationTest {
    @Test
    fun acceptsOrdinaryRelativeVaultPaths() {
        assertTrue(isSafeBackupPath("file-id_document.pdf.vault"))
        assertTrue(isSafeBackupPath("Pictures/file-id_photo.jpg.vault"))
        assertTrue(isSafeBackupPath("Projects/2027/file-id_notes.txt.vault"))
    }

    @Test
    fun rejectsHiddenInternalDirectories() {
        assertFalse(isSafeBackupPath(".trash/file-id_deleted.pdf.vault"))
        assertFalse(isSafeBackupPath(".trash-meta/file-id_deleted.pdf.vault"))
        assertFalse(isSafeBackupPath("Projects/.internal/file-id_notes.txt.vault"))
    }

    @Test
    fun rejectsTraversalAndAbsolutePaths() {
        assertFalse(isSafeBackupPath("../file-id_notes.txt.vault"))
        assertFalse(isSafeBackupPath("Projects/../file-id_notes.txt.vault"))
        assertFalse(isSafeBackupPath("/absolute/file-id_notes.txt.vault"))
        assertFalse(isSafeBackupPath("Projects//file-id_notes.txt.vault"))
    }

    @Test
    fun rejectsPlatformSpecificOrDriveQualifiedPaths() {
        assertFalse(isSafeBackupPath("Projects\\file-id_notes.txt.vault"))
        assertFalse(isSafeBackupPath("C:/file-id_notes.txt.vault"))
    }
}
