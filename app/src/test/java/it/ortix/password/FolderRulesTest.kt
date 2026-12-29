package it.ortix.password

import org.junit.Assert.*
import org.junit.Test

class FolderRulesTest {
    @Test fun matchingArchiveOnly() {
        val copy = "a.b.sync-conflict-20261227-141030-ABC1234.kdbx"
        assertTrue(FolderRules.conflict("a.b.kdbx", copy))
        assertFalse(FolderRules.conflict("a.kdbx", copy))
        assertFalse(FolderRules.conflict("a.b.kdbx", "$copy.tmp"))
        assertFalse(FolderRules.conflict("a.b.kdbx", copy.replace("ABC1234", "../bad")))
    }

    @Test fun onlyAuthorizedAncestors() {
        assertEquals(listOf("primary:Sync", "primary:Sync/More"),
            FolderRules.parents("primary:Sync", "primary:Sync/More/a.kdbx"))
        for (invalid in listOf("primary:Sync2/a.kdbx", "primary:Sync/../a.kdbx", "other:Sync/a.kdbx")) {
            assertThrows(IllegalArgumentException::class.java) {
                FolderRules.parents("primary:Sync", invalid)
            }
        }
    }
}
