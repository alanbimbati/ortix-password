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
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import it.ortix.centro.CentroOrtix

internal fun Context.ortixLauncher() = packageManager.getLaunchIntentForPackage(CentroOrtix.PACCHETTO)

/** Talks to another process: call off the main thread. */
internal fun Context.readOrtix(): OrtixInfo {
    if (ortixLauncher() == null) return OrtixInfo(false)
    val centro = CentroOrtix(this)
    val state = centro.stato()
    if (!state.disponibile) return OrtixInfo(true)
    return OrtixInfo(
        true, true, state.codice, state.spiegazione, state.percorso,
        if (state.percorso == null) emptyList() else centro.dispositivi()
            .map { OrtixDevice(it.nome, it.collegato, it.aggiornato, it.visto) },
        state.conflitti,
        if (state.conflitti == 0) emptyList() else centro.conflitti().map { it.copia }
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

/** What each Ortix action does; `done` runs when the user leaves for Ortix. */
internal fun Activity.ortixButtons(
    actions: List<OrtixAction>, archive: String?, done: () -> Unit
): List<Pair<String, () -> Unit>> = actions.map { action ->
    when (action) {
        OrtixAction.OPEN -> "Apri Ortix"
        OrtixAction.CHOOSE_FOLDER -> "Usa la cartella dell’archivio"
        OrtixAction.SHARE -> "Condividi con un dispositivo"
    } to {
        val centro = CentroOrtix(this)
        val ok = when (action) {
            OrtixAction.OPEN -> runCatching { startActivity(checkNotNull(ortixLauncher())) }.isSuccess
            OrtixAction.CHOOSE_FOLDER -> centro.richiediCartella(this, archive?.substringBeforeLast('/'))
            OrtixAction.SHARE -> centro.richiediCondivisione(this)
        }
        if (ok) done()
        else Toast.makeText(this, "Apri Ortix e riprova da lì.", Toast.LENGTH_LONG).show()
    }
}

/**
 * Scrollable body of the status dialog: the text, then one full width button per action.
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
