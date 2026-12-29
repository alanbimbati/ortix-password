// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class OrtixDevice(val name: String, val connected: Boolean, val updated: Boolean, val seen: Long)

/** What Ortix answered. `folder` is the only folder it keeps for this app. */
internal data class OrtixInfo(
    val installed: Boolean,
    val answers: Boolean = false,
    val code: String = "",
    val explanation: String = "",
    val folder: String? = null,
    val devices: List<OrtixDevice> = emptyList(),
    val conflictCount: Int = 0,
    /** Conflict copies, relative to `folder`. */
    val conflicts: List<String> = emptyList()
)

internal enum class OrtixAction { OPEN, CHOOSE_FOLDER, SHARE }

internal data class SyncView(
    val text: String,
    /** True only when the archive is inside the folder Ortix keeps for this app. */
    val inside: Boolean,
    /** Names of this archive's conflict copies, as seen by Ortix. */
    val conflicts: List<String>,
    val actions: List<OrtixAction>
)

internal object SyncStatus {
    /** Path of a document of Android's storage provider, or null when it can't be known. */
    fun path(documentId: String, primaryRoot: String): String? {
        val volume = documentId.substringBefore(':', "")
        val relative = documentId.substringAfter(':', "")
        if (relative.isEmpty()) return null
        if (volume == "raw") return relative
        if (relative.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
        return when {
            volume == "primary" -> "$primaryRoot/$relative"
            volume == "home" -> "$primaryRoot/Documents/$relative"
            Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}").matches(volume) -> "/storage/$volume/$relative"
            else -> null
        }
    }

    private val volumeRoot = Regex("/storage/(emulated/[0-9]+|[^/]+)")

    fun short(path: String): String =
        if (volumeRoot.matches(path)) "memoria del telefono"
        else path.replaceFirst(Regex("^/storage/emulated/[0-9]+/"), "")

    fun within(directory: String, folder: String): Boolean {
        val root = folder.trimEnd('/')
        return directory.equals(root, true) || directory.startsWith("$root/", true)
    }

    fun view(ortix: OrtixInfo, archive: String?, marker: Boolean?): SyncView {
        val signal = when (marker) {
            true -> "Trovato .stfolder. Lo stato degli altri dispositivi è sconosciuto."
            false -> "Segnale .stfolder non visibile."
            null -> "Per cercare .stfolder e conflitti tocca «Scegli cartella» e indica quella dell’archivio."
        }
        fun plain(text: String, vararg actions: OrtixAction) =
            SyncView(text, false, emptyList(), actions.toList())

        if (!ortix.installed) return plain("$signal\n\nPer sapere con chi è condivisa e se è allineata " +
            "installa Ortix. In alternativa, con Syncthing-Fork aggiungi la cartella dell’archivio e " +
            "condividila con l’altro dispositivo.")
        if (!ortix.answers) return plain("$signal\n\nOrtix è installata ma non risponde: aprila e, " +
            "se serve, aggiornala.", OrtixAction.OPEN)

        val directory = archive?.substringBeforeLast('/')?.takeIf { it.isNotEmpty() }
        // A volume root is not a folder that can be assigned.
        val choose = directory?.takeUnless { volumeRoot.matches(it) }
        val choice = if (choose != null) arrayOf(OrtixAction.OPEN, OrtixAction.CHOOSE_FOLDER)
            else arrayOf(OrtixAction.OPEN)
        val folder = ortix.folder
            ?: return plain("$signal\n\n${ortix.explanation}\nNessun file verrà spostato.", *choice)
        if (directory == null) return plain("Non riesco a capire in quale cartella sta l’archivio, " +
            "quindi non so se è quella di Ortix («${short(folder)}»).", OrtixAction.OPEN)
        if (!within(directory, folder)) return plain("L’archivio sta in «${short(directory)}». Ortix tiene " +
            "per Password la cartella «${short(folder)}»: il suo stato non riguarda l’archivio.\n" +
            "Cambiando cartella in Ortix nessun file si sposta.", *choice)

        val text = StringBuilder("Cartella: ${short(folder)}\n${ortix.explanation}")
        val notShared = ortix.code == "non_collegata"
        if (ortix.devices.isNotEmpty()) {
            text.append("\n\nCondivisa con:")
            for (device in ortix.devices) text.append("\n• ${device.name}: ${state(device)}")
        } else if (notShared) {
            text.append("\n\nNon è condivisa con altri dispositivi.")
        } else {
            text.append("\n\nOrtix non elenca dispositivi: non si sa con chi è condivisa.")
        }
        val name = archive.substringAfterLast('/')
        val relative = directory.drop(folder.trimEnd('/').length).trim('/')
        val copies = ortix.conflicts.filter {
            it.substringBeforeLast('/', "").equals(relative, true) &&
                FolderRules.conflict(name, it.substringAfterLast('/'))
        }.map { it.substringAfterLast('/') }
        val others = ortix.conflictCount - copies.size
        if (others > 0) text.append("\n\nAltri file in conflitto nella cartella: $others. Si vedono in Ortix.")
        return SyncView(text.toString(), true, copies,
            if (notShared) listOf(OrtixAction.SHARE, OrtixAction.OPEN) else listOf(OrtixAction.OPEN))
    }

    private fun state(device: OrtixDevice): String = when {
        device.updated -> "collegato, allineato"
        device.connected -> "collegato, non ancora allineato"
        device.seen > 0 -> "non collegato, visto il " +
            SimpleDateFormat("d/M 'alle' HH:mm", Locale.ITALY).format(Date(device.seen))
        else -> "non collegato"
    }
}
