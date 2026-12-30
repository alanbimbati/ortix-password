// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

/** `names`: what the archive's own folder contains. */
internal data class FolderReport(val marker: Boolean, val conflicts: List<Uri>, val names: List<String> = emptyList())

// Ortix File may supply a different implementation. A marker says nothing about peers.
internal fun interface FolderInspector {
    fun inspect(tree: Uri, archive: Uri): FolderReport
}

internal class LocalFolder(private val context: Context) : FolderInspector {
    override fun inspect(tree: Uri, archive: Uri): FolderReport {
        // Both providers use path-based document IDs.
        require(tree.authority in listOf("com.android.externalstorage.documents", ORTIX_FILES) &&
            archive.authority == tree.authority)
        val id = DocumentsContract.getDocumentId(archive)
        val path = FolderRules.parents(DocumentsContract.getTreeDocumentId(tree), id)
        val name = id.substringAfter(':').substringAfterLast('/')
        val conflicts = mutableListOf<Uri>()
        var marker = false
        var found = false
        val names = mutableListOf<String>()
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        for (dir in path) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir)
            checkNotNull(context.contentResolver.query(children, columns, null, null, null)).use { cursor ->
                while (cursor.moveToNext()) {
                    val child = cursor.getString(0) ?: continue
                    val display = cursor.getString(1) ?: continue
                    if (display == ".stfolder") marker = true
                    if (dir != path.last()) continue
                    names.add(display)
                    if (child == id) found = true
                    if (cursor.getString(2) != Document.MIME_TYPE_DIR && FolderRules.conflict(name, display)
                        && child == id.dropLast(name.length) + display) {
                        conflicts.add(DocumentsContract.buildDocumentUriUsingTree(tree, child))
                    }
                }
            }
        }
        check(found)
        return FolderReport(marker, conflicts, names)
    }
}
