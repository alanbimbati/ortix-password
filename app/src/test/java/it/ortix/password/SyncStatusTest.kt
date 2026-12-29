// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class SyncStatusTest {
    private val root = "/storage/emulated/10"
    private val archive = "$root/Ortix/Chiavi/finto.kdbx"
    private val copy = "finto.sync-conflict-20261229-120000-ABCDEFG.kdbx"
    private val shared = OrtixInfo(true, true, "aggiornata", "Aggiornata su Pc", "$root/Ortix",
        listOf(OrtixDevice("Pc", true, true, 0)))

    @Test fun withoutOrtix() {
        val view = SyncStatus.view(OrtixInfo(false), archive, false)
        assertTrue("installa Ortix" in view.text)
        assertTrue(view.actions.isEmpty())
        assertFalse(view.inside)
    }

    @Test fun ortixSilentSaysNothingAboutTheFolder() {
        val view = SyncStatus.view(OrtixInfo(true), archive, true)
        assertTrue("non risponde" in view.text)
        assertEquals(listOf(OrtixAction.OPEN), view.actions)
    }

    @Test fun unassignedOffersTheArchiveFolderButNotAVolumeRoot() {
        val none = OrtixInfo(true, true, "non_assegnata", "Ortix non ha ancora una cartella.")
        assertTrue(OrtixAction.CHOOSE_FOLDER in SyncStatus.view(none, archive, null).actions)
        assertEquals(listOf(OrtixAction.OPEN), SyncStatus.view(none, "$root/finto.kdbx", null).actions)
        assertEquals(listOf(OrtixAction.OPEN), SyncStatus.view(none, null, null).actions)
    }

    @Test fun anotherFolderIsNeverAttributedToTheArchive() {
        for (path in listOf("$root/Download/finto.kdbx", "$root/OrtixBis/finto.kdbx", "$root/finto.kdbx")) {
            val view = SyncStatus.view(shared.copy(conflicts = listOf(copy), conflictCount = 1), path, true)
            assertFalse(view.inside)
            assertTrue(view.conflicts.isEmpty())
            assertFalse("Aggiornata" in view.text || "Pc" in view.text)
        }
        assertFalse(SyncStatus.view(shared, null, true).inside)
    }

    @Test fun insideShowsOrtixWordsAndDevices() {
        val view = SyncStatus.view(shared, archive, false)
        assertTrue(view.inside)
        assertTrue("Cartella: Ortix\nAggiornata su Pc" in view.text)
        assertTrue("• Pc: collegato, allineato" in view.text)
        assertEquals(listOf(OrtixAction.OPEN), view.actions)
        val alone = shared.copy(code = "non_collegata", explanation = "Non collegata", devices = emptyList())
        assertEquals(listOf(OrtixAction.SHARE, OrtixAction.OPEN),
            SyncStatus.view(alone, archive, false).actions)
    }

    @Test fun onlyThisArchiveConflictsAreListed() {
        val view = SyncStatus.view(shared.copy(conflictCount = 4, conflicts = listOf(
            "Chiavi/$copy", copy, "Chiavi/altro.sync-conflict-20261229-120000-ABCDEFG.kdbx",
            "note.sync-conflict-20261229-120000-ABCDEFG.txt")), archive, true)
        assertEquals(listOf(copy), view.conflicts)
        assertTrue("Altri file in conflitto nella cartella: 3" in view.text)
    }

    @Test fun documentPaths() {
        assertEquals("$root/Ortix/a.kdbx", SyncStatus.path("primary:Ortix/a.kdbx", root))
        assertEquals("$root/Documents/a.kdbx", SyncStatus.path("home:a.kdbx", root))
        assertEquals("/storage/1A2B-3C4D/a.kdbx", SyncStatus.path("1A2B-3C4D:a.kdbx", root))
        assertNull(SyncStatus.path("primary:../a.kdbx", root))
        assertNull(SyncStatus.path("msf:42", root))
        assertNull(SyncStatus.path("42", root))
    }

    /** The client is Ortix's own file: change it there, then copy it again. */
    @Test fun clientIsTheOrtixCopy() {
        val bytes = File("src/main/java/it/ortix/centro/CentroOrtix.kt").readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("616bc1a95ab8cc9f6227630801b455a81912f710236487606f41f643f4502aad", hash)
    }
}
