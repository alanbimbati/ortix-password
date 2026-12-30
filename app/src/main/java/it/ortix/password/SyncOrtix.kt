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

internal fun Context.ortixLauncher() = packageManager.getLaunchIntentForPackage(CentroOrtix.PACCHETTO)

/** Talks to another process: call off the main thread. */
internal fun Context.readOrtix(): OrtixInfo {
    if (CentroOrtix.impronta(this, CentroOrtix.PACCHETTO) == null) return OrtixInfo(false)
    val centro = CentroOrtix(this)
    val contract = centro.contratto()
    val state = centro.stato()
    if (contract == 0 || !state.disponibile) return OrtixInfo(true)
    return OrtixInfo(
        true, contract, state.codice, state.spiegazione, state.percorso,
        if (state.percorso == null) emptyList() else centro.dispositivi()
            .map { OrtixDevice(it.nome, it.collegato, it.aggiornato) },
        if (state.conflitti == 0) emptyList()
        else centro.conflitti().map { OrtixConflict(it.copia, it.originale) }
    )
}

internal fun archivePath(uri: Uri): String? = runCatching {
    when {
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
