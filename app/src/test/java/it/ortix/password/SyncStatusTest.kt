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
    private val shared = OrtixInfo(true, 2, "aggiornata", "Aggiornata su Pc", "$root/Ortix",
        listOf(OrtixDevice("Pc", true, true)))

    @Test fun withoutOrtix() {
        val view = SyncStatus.view(OrtixInfo(false), archive)
        assertEquals("Per tenere questi dati uguali sui tuoi dispositivi serve l'app Ortix.", view.text)
        assertTrue(view.actions.isEmpty())
        assertFalse(view.inside)
    }

    @Test fun ortixSilentShowsTheCommonTextAndNotItsExplanation() {
        val view = SyncStatus.view(OrtixInfo(true, 0, explanation = "versione vecchia"), archive)
        assertEquals("Ortix non risponde. Aprilo una volta e torna qui; se non basta, aggiornalo.", view.text)
        assertEquals(listOf(OrtixAction.OPEN), view.actions)
    }

    @Test fun oldContractStillShowsTheFolder() {
        assertTrue(SyncStatus.view(shared.copy(contract = 1), archive).inside)
    }

    @Test fun unassignedOffersOrtixFolderButNeverAVolumeRoot() {
        val none = OrtixInfo(true, 2, "non_assegnata", "Ortix non ha ancora una cartella.")
        val view = SyncStatus.view(none, archive)
        assertTrue(view.text.startsWith("Nessuna cartella\n"))
        assertTrue(OrtixAction.USE_FOLDER in view.actions)
        assertEquals("$root/Ortix/Chiavi", SyncStatus.proposal(archive))
        assertNull(SyncStatus.proposal("$root/finto.kdbx"))
        assertNull(SyncStatus.proposal(null))
    }

    @Test fun anotherFolderIsNeverAttributedToTheArchive() {
        val dirty = shared.copy(conflicts = listOf(OrtixConflict(copy, "finto.kdbx")))
        for (path in listOf("$root/Download/finto.kdbx", "$root/OrtixBis/finto.kdbx", "$root/finto.kdbx")) {
            val view = SyncStatus.view(dirty, path)
            assertFalse(view.inside)
            assertTrue(view.conflicts.isEmpty() && view.copies.isEmpty())
            assertFalse("Sincronizzata" in view.text || "Pc" in view.text)
        }
        assertFalse(SyncStatus.view(shared, null).inside)
    }

    @Test fun insideShowsTitleExplanationAndDevices() {
        val view = SyncStatus.view(shared, archive)
        assertTrue(view.text.startsWith("✓ Sincronizzata\nAggiornata su Pc\nCartella: Ortix"))
        assertTrue("• Pc: allineato adesso" in view.text)
        assertTrue(view.text.endsWith(
            "Non è una copia di sicurezza: quello che elimini qui sparisce anche di là."))
        assertEquals(listOf(OrtixAction.SHARE, OrtixAction.STOP, OrtixAction.OPEN), view.actions)
        val alone = shared.copy(code = "non_collegata", devices = emptyList())
        assertEquals(listOf(OrtixAction.SHARE, OrtixAction.OPEN), SyncStatus.view(alone, archive).actions)
    }

    @Test fun onlyAligned() {
        for (code in listOf("non_assegnata", "non_collegata", "collegata", "spento", "attesa",
            "in_corso", "errore", "ignorata", "sconosciuto", "nuovo"))
            assertFalse("Sincronizzata" in SyncStatus.title(code))
        assertEquals("Condivisa · in attesa", SyncStatus.title("collegata"))
        assertEquals("Stato non disponibile", SyncStatus.title("nuovo"))
    }

    @Test fun conflictsOfTheFolderAndOfTheArchive() {
        val all = listOf("Chiavi/$copy", copy, "Chiavi/altro.sync-conflict-20261229-120000-ABCDEFG.kdbx")
            .map { OrtixConflict(it, "x") }
        val view = SyncStatus.view(shared.copy(conflicts = all), archive)
        assertEquals(all, view.conflicts)
        assertEquals(listOf(copy), view.copies)
        assertEquals("1 conflitto", SyncStatus.conflictTitle(1))
        assertEquals("3 conflitti", SyncStatus.conflictTitle(3))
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
        assertEquals("b86c24dcd9a5ee8e4dbdb485b664be73388fd42ecfcb013c197bad736a033c2f", hash)
    }
}
