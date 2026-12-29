// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import org.junit.Assert.*
import org.junit.Test

class LabelsTest {
    @Test fun readableSidesAndFiles() {
        val name = "Casa.sync-conflict-20261228-100501-ABC1234.kdbx"
        assertEquals("La mia copia", Labels.side(0, 2))
        assertEquals("L’altra copia", Labels.side(1, 2))
        assertEquals("Altra copia 2", Labels.side(2, 3))
        assertEquals("conflitto del 28/12/2026 10:05, dispositivo ABC1234", Labels.file(name))
        assertEquals("Vecchia.kdbx", Labels.file("Vecchia.kdbx"))
        assertEquals("28/12 10:05 · ABC1234", Labels.short(name))
        assertNull(Labels.conflict("sync-conflict.kdbx"))
    }
}
