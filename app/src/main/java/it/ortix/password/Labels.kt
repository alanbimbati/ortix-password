// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

/** Readable names for the copies being compared. Pure text, no file access. */
internal object Labels {
    private val CONFLICT =
        Regex("(?i).*\\.sync-conflict-([0-9]{4})([0-9]{2})([0-9]{2})-([0-9]{2})([0-9]{2})[0-9]{2}-([A-Z0-9]+)\\.kdbx")

    /** "conflitto del 28/12/2026 10:00, dispositivo ABC1234", or null for any other name. */
    fun conflict(name: String): String? = CONFLICT.matchEntire(name)?.destructured?.let { (y, m, d, h, min, device) ->
        "conflitto del $d/$m/$y $h:$min, dispositivo $device"
    }

    /** Whose side a copy is on. Copy 0 is always the open archive. */
    fun side(index: Int, total: Int): String = when {
        index == 0 -> "La mia copia"
        total == 2 -> "L’altra copia"
        else -> "Altra copia $index"
    }

    /** Date, time and device only: for the screens that already name several copies. */
    fun short(name: String): String = CONFLICT.matchEntire(name)?.destructured?.let { (_, m, d, h, min, device) ->
        "$d/$m $h:$min · $device"
    } ?: name

    /** The file of a copy, in words. */
    fun file(name: String): String = conflict(name) ?: name
}
