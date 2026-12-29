// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import it.ortix.password.Suggest.Evidence
import it.ortix.password.Suggest.Why
import org.junit.Assert.*
import org.junit.Test

class SuggestTest {
    private fun check(option: Int?, why: Why, vararg evidence: Evidence) {
        val result = Suggest.of(evidence.toList())
        assertEquals(why, result.why)
        assertEquals(option, result.option)
    }

    @Test fun historyWinsOverDates() =
        // The copy edited later still holds the value that the other one replaced.
        check(1, Why.HISTORY, Evidence(null, 90), Evidence(50, 50, setOf(0)))

    @Test fun contradictionTieAndMissing() {
        check(null, Why.CONTRADICTION, Evidence(10, 10, setOf(1)), Evidence(20, 20, setOf(0)))
        check(null, Why.SAME_DATE, Evidence(null, 10), Evidence(null, 10))
        check(null, Why.SAME_DATE, Evidence(10, 30), Evidence(10, 20))
        check(null, Why.NO_DATA, Evidence(null, 0), Evidence(null, 10))
    }

    @Test fun dates() {
        check(1, Why.ENTRY_DATE, Evidence(null, 10), Evidence(null, 20))
        // Field dates count more than the later edit of something else.
        check(1, Why.FIELD_DATE, Evidence(20, 40), Evidence(30, 30))
        check(0, Why.FIELD_DATE, Evidence(30, 30), Evidence(null, 20))
        check(null, Why.NO_DATA, Evidence(20, 20), Evidence(null, 40))
    }

    @Test fun threeValues() {
        check(2, Why.HISTORY, Evidence(null, 1), Evidence(null, 2, setOf(0)), Evidence(3, 3, setOf(0, 1)))
        // Two changes of the same original: the original is out, the later of the two is suggested.
        check(2, Why.FIELD_DATE, Evidence(null, 1), Evidence(2, 2, setOf(0)), Evidence(3, 3, setOf(0)))
    }

    @Test fun since() {
        assertEquals(20L, Suggest.since(listOf(10L to "a", 20L to "b", 30L to "b")))
        assertNull(Suggest.since(listOf(10L to "b", 30L to "b")))
        assertNull(Suggest.since(emptyList()))
    }

    @Test fun deletion() {
        assertEquals(0, Suggest.deletion(20, 10).option)
        assertEquals(1, Suggest.deletion(10, 20).option)
        assertEquals(Why.SAME_DATE, Suggest.deletion(10, 10).why)
        assertEquals(Why.NO_DATA, Suggest.deletion(10, 0).why)
    }
}
