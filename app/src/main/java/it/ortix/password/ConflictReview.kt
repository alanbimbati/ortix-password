// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.content.Context
import android.net.Uri
import com.kunzisoft.keepass.database.ContextualDatabase
import com.kunzisoft.keepass.database.element.Database
import com.kunzisoft.keepass.database.element.Group
import com.kunzisoft.keepass.database.element.Entry
import com.kunzisoft.keepass.utils.AppUtil.getLimits
import com.kunzisoft.keepass.utils.getUriInputStream

internal data class Review(val uri: Uri, val hash: ByteArray, val summary: String, val safe: Boolean)

internal fun Context.compareConflict(db: ContextualDatabase, uri: Uri): Review {
    val digest = digest(uri)
    val other = Database()
    try {
        db.reloadData(checkNotNull(contentResolver.getUriInputStream(uri)), getLimits(), null, other)
        check(other.isMergeDataAllowed() && db.rootGroup?.nodeId == other.rootGroup?.nodeId)
        check(digest.contentEquals(digest(uri)))
        val local = inventory(db)
        val incoming = inventory(other)
        val added = incoming.keys - local.keys
        val absent = local.keys - incoming.keys
        val changed = local.keys.intersect(incoming.keys).count { local[it] != incoming[it] }
        // Upstream assumes that equal modification times imply identical data.
        // On two offline devices that is not always true.
        var ties = 0
        var edited = 0
        for (group in other.getAllGroupsWithoutRoot() + checkNotNull(other.rootGroup)) {
            for (incomingEntry in group.getChildEntries()) {
                val entry = db.getEntryById(incomingEntry.nodeId) ?: continue
                val differs = entry.title != incomingEntry.title ||
                    entry.username != incomingEntry.username ||
                    !entry.password.contentEquals(incomingEntry.password) ||
                    entry.url != incomingEntry.url || entry.notes != incomingEntry.notes ||
                    entry.getExtraFields().sortedBy { it.name } != incomingEntry.getExtraFields().sortedBy { it.name } ||
                    attachmentContents(db, entry) != attachmentContents(other, incomingEntry)
                if (differs) {
                    edited++
                    if (entry.lastModificationTime.isEquals(incomingEntry.lastModificationTime)) ties++
                }
            }
        }
        val details = if (ties > 0) {
            "$ties voci diverse hanno la stessa data di modifica. Unione sospesa. Conserva entrambe le copie e controllale separatamente."
        } else {
            "Confronto indicativo. Verifica anche cronologia e cestino dopo l’unione. " +
                "Conserveremo una copia cifrata e il file in conflitto."
        }
        return Review(uri, digest, "Voci e cartelle solo nella copia: ${added.size}\n" +
            "Solo qui: ${absent.size}\nCon data, posizione o conteggi diversi: $changed\n\n" +
            "Voci con campi o allegati diversi: $edited\n\n$details", ties == 0)
    } finally {
        other.clearAndClose()
    }
}

private fun inventory(db: Database): Map<String, List<Any?>> = buildMap {
    fun walk(group: Group) {
        for (entry in group.getChildEntries()) {
            put("e${entry.nodeId}", listOf(group.nodeId, entry.lastModificationTime,
                entry.getHistory().size, entry.getAttachments(db.attachmentPool).size))
        }
        for (child in group.getChildGroups()) {
            put("g${child.nodeId}", listOf(group.nodeId, child.lastModificationTime))
            walk(child)
        }
    }
    walk(checkNotNull(db.rootGroup))
}


private fun attachmentContents(db: Database, entry: Entry) =
    entry.getAttachments(db.attachmentPool).associate { attachment ->
        attachment.name to attachment.binaryData.getUnGzipInputDataStream(db.binaryCache).fingerprint().toList()
    }
