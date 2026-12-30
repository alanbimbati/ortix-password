// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

// Texts, titles and buttons are the common ones of the Ortix contract 2: change them there first.

internal data class OrtixDevice(val name: String, val connected: Boolean, val updated: Boolean)

internal data class OrtixConflict(val copy: String, val original: String)

/** What Ortix answered. `folder` is the only folder it keeps for this app. */
internal data class OrtixInfo(
    val installed: Boolean,
    /** 0 when Ortix is missing or does not answer. */
    val contract: Int = 0,
    val code: String = "",
    val explanation: String = "",
    val folder: String? = null,
    val devices: List<OrtixDevice> = emptyList(),
    /** Paths relative to `folder`. */
    val conflicts: List<OrtixConflict> = emptyList()
)

internal enum class OrtixAction(val label: String) {
    USE_FOLDER("Usa la cartella di Ortix"),
    SHARE("Condividi"),
    STOP("Smetti di condividere"),
    OPEN("Apri Ortix")
}

internal data class SyncView(
    val text: String,
    /** True only when the archive is inside the folder Ortix keeps for this app. */
    val inside: Boolean,
    /** Conflicts of that folder; empty unless `inside`. */
    val conflicts: List<OrtixConflict>,
    /** Names of this archive's own conflict copies among them. */
    val copies: List<String>,
    val actions: List<OrtixAction>
)

internal object SyncStatus {
    const val MISSING = "Per tenere questi dati uguali sui tuoi dispositivi serve l'app Ortix."
    const val SILENT = "Ortix non risponde. Aprilo una volta e torna qui; se non basta, aggiornalo."
    const val FAILED = "Non sono riuscito ad aprire Ortix. Aprilo e riprova."
    const val NOT_BACKUP = "Non è una copia di sicurezza: quello che elimini qui sparisce anche di là."

    fun title(code: String): String = when (code) {
        "non_assegnata" -> "Nessuna cartella"
        "non_collegata" -> "Non collegata"
        "collegata" -> "Condivisa · in attesa"
        "in_corso" -> "Sincronizzazione in corso"
        "aggiornata" -> "✓ Sincronizzata"
        "spento" -> "Sincronizzazione spenta"
        "attesa" -> "Sincronizzazione in attesa"
        "errore" -> "Problema con la sincronizzazione"
        "ignorata" -> "Esclusa dalla sincronizzazione"
        else -> "Stato non disponibile"
    }

    fun conflictTitle(count: Int): String = if (count == 1) "1 conflitto" else "$count conflitti"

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

    /** The archive's folder, unless it is a volume root, which cannot be assigned. */
    fun proposal(archive: String?): String? =
        archive?.substringBeforeLast('/')?.takeUnless { it.isEmpty() || volumeRoot.matches(it) }

    fun within(directory: String, folder: String): Boolean {
        val root = folder.trimEnd('/')
        return directory.equals(root, true) || directory.startsWith("$root/", true)
    }

    fun view(ortix: OrtixInfo, archive: String?): SyncView {
        fun plain(text: String, vararg actions: OrtixAction) =
            SyncView(text, false, emptyList(), emptyList(), actions.toList())

        if (!ortix.installed) return plain(MISSING)
        if (ortix.contract == 0) return plain(SILENT, OrtixAction.OPEN)

        val directory = archive?.substringBeforeLast('/')?.takeIf { it.isNotEmpty() }
        val folder = ortix.folder ?: return plain(
            "${title(ortix.code)}\n${ortix.explanation}\nNessun file verrà spostato.",
            OrtixAction.USE_FOLDER, OrtixAction.OPEN)
        if (directory == null) return plain("Non riesco a capire in quale cartella sta l’archivio, " +
            "quindi non so se è quella di Ortix («${short(folder)}»).", OrtixAction.OPEN)
        if (!within(directory, folder)) return plain("L’archivio sta in «${short(directory)}». Ortix tiene " +
            "per Password la cartella «${short(folder)}»: il suo stato non riguarda l’archivio.\n" +
            "Cambiando cartella in Ortix nessun file si sposta.", OrtixAction.USE_FOLDER, OrtixAction.OPEN)

        val text = StringBuilder("${title(ortix.code)}\n${ortix.explanation}\nCartella: ${short(folder)}")
        if (ortix.devices.isNotEmpty()) {
            text.append('\n')
            for (device in ortix.devices) text.append("\n• ${device.name}: ${state(device)}")
        }
        text.append("\n\n$NOT_BACKUP")
        val name = archive.substringAfterLast('/')
        val relative = directory.drop(folder.trimEnd('/').length).trim('/')
        val copies = ortix.conflicts.map { it.copy }.filter {
            it.substringBeforeLast('/', "").equals(relative, true) &&
                FolderRules.conflict(name, it.substringAfterLast('/'))
        }.map { it.substringAfterLast('/') }
        val actions = listOfNotNull(OrtixAction.SHARE,
            OrtixAction.STOP.takeIf { ortix.devices.isNotEmpty() }, OrtixAction.OPEN)
        return SyncView(text.toString(), true, ortix.conflicts, copies, actions)
    }

    private fun state(device: OrtixDevice): String = when {
        device.updated -> "allineato adesso"
        device.connected -> "collegato, non ancora allineato"
        else -> "non collegato"
    }
}
