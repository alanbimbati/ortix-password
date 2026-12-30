// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import it.ortix.centro.CentroOrtix

/** Ortix's documents provider for the folders it assigns: IDs are `package:relative path`. */
internal const val ORTIX_FILES = "it.ortix.file.cartelle"

@Suppress("DEPRECATION")
internal fun ortixHome() = SyncStatus.home(Environment.getExternalStorageDirectory().path)

internal fun Context.ortixTree(): Uri = DocumentsContract.buildTreeDocumentUri(ORTIX_FILES, "$packageName:")

internal fun Context.ortixLauncher() = packageManager.getLaunchIntentForPackage(CentroOrtix.PACCHETTO)

/** Talks to another process: call off the main thread. */
internal fun Context.readOrtix(): OrtixInfo {
    if (CentroOrtix.impronta(this, CentroOrtix.PACCHETTO) == null) return OrtixInfo(false)
    val centro = CentroOrtix(this)
    val contract = centro.contratto()
    val state = centro.stato()
    if (contract == 0 || !state.disponibile) return OrtixInfo(true)
    val home = ortixHome()
    return OrtixInfo(
        true, contract, state.codice, state.spiegazione, state.percorso,
        if (state.percorso == null) emptyList() else centro.dispositivi()
            .map { OrtixDevice(it.nome, it.collegato, it.aggiornato) },
        if (state.conflitti == 0) emptyList()
        else centro.conflitti().map { OrtixConflict(it.copia, it.originale) },
        // Taken again at every read: the access ends when Ortix takes the folder away.
        centro.accesso(state)?.uri?.toString(),
        contract >= 2 && state.percorso == null &&
            centro.cartelle().any { it.percorso.trimEnd('/').equals(home, true) }
    )
}

internal fun archivePath(uri: Uri, ortixFolder: String? = null): String? = runCatching {
    when {
        uri.authority == ORTIX_FILES -> DocumentsContract.getDocumentId(uri).substringAfter(':')
            .takeIf { it.isNotEmpty() && ortixFolder != null }?.let { "$ortixFolder/$it" }
        uri.scheme == "file" -> uri.path
        uri.authority == "com.android.externalstorage.documents" ->
            @Suppress("DEPRECATION")
            SyncStatus.path(DocumentsContract.getDocumentId(uri),
                Environment.getExternalStorageDirectory().path)
        else -> null
    }
}.getOrNull()

/** Asks Ortix to show its own screen; the person decides there. Call off the main thread. */
internal fun Activity.askOrtix(action: OrtixAction, archive: String?): Boolean = runCatching {
    val centro = CentroOrtix(this)
    when (action) {
        OrtixAction.OPEN -> {
            startActivity(checkNotNull(ortixLauncher()))
            true
        }
        OrtixAction.USE_FOLDER -> centro.richiediCartella(this, SyncStatus.proposal(archive))
        OrtixAction.MOVE -> centro.richiediCartella(this, ortixHome())
        OrtixAction.SHARE -> centro.richiediCondivisione(this)
        OrtixAction.STOP -> centro.richiediRevoca(this)
    }
}.getOrDefault(false)

internal fun Activity.ortixFailed() {
    AlertDialog.Builder(this)
        .setMessage(SyncStatus.FAILED)
        .setPositiveButton(OrtixAction.OPEN.label) { _, _ ->
            runCatching { startActivity(checkNotNull(ortixLauncher())) }
        }
        .setNegativeButton("Chiudi", null)
        .show()
}

/**
 * Scrollable body of the status dialog: each String is a paragraph, each Pair a full width button.
 * The buttons stay here because three dialog buttons get cut off on small screens.
 */
internal fun Activity.syncPanel(parts: List<Any>): ScrollView {
    val space = (20 * resources.displayMetrics.density).toInt()
    val column = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(space, space / 2, space, 0)
    }
    for (part in parts) column.addView(if (part is Pair<*, *>) MaterialButton(this).apply {
        text = part.first as String
        isAllCaps = false
        @Suppress("UNCHECKED_CAST")
        setOnClickListener { (part.second as () -> Unit)() }
    } else TextView(this).apply {
        text = part as String
        textSize = 16f
    })
    return ScrollView(this).apply { addView(column) }
}

internal class OrtixFile(val name: String, val uri: Uri, val size: Long)

/** The files of the folder Ortix gave this app. Call off the main thread. */
internal fun Context.ortixFiles(tree: Uri): List<OrtixFile> {
    val root = DocumentsContract.getTreeDocumentId(tree)
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
    val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE)
    val found = mutableListOf<OrtixFile>()
    checkNotNull(contentResolver.query(children, columns, null, null, null)).use { cursor ->
        while (cursor.moveToNext()) {
            if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) continue
            found += OrtixFile(cursor.getString(1) ?: continue,
                DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0) ?: continue),
                cursor.getLong(3))
        }
    }
    return found
}

/** The archives among them, by name. */
internal fun List<OrtixFile>.archives(): List<OrtixFile> =
    SyncStatus.archives(map { it.name }).mapNotNull { name -> firstOrNull { it.name == name } }

/** A new empty document in that folder, or null. Call off the main thread. */
internal fun Context.ortixCreate(tree: Uri, name: String): Uri? = runCatching {
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    DocumentsContract.createDocument(contentResolver, parent, "application/octet-stream", name)
}.getOrNull()
