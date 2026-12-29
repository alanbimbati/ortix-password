// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.kunzisoft.keepass.database.ContextualDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun Context.ortixPrefs() = getSharedPreferences("ortix", Context.MODE_PRIVATE)
internal fun Context.treeUri() = ortixPrefs().getString("tree", null)?.let(Uri::parse)

internal class FolderUi(
    private val activity: FragmentActivity,
    private val current: () -> ContextualDatabase?,
    private val authorize: (Uri) -> Unit,
    private val merge: (Uri) -> Unit,
    private val compare: (List<Uri>) -> Unit
) {
    private val inspector: FolderInspector = LocalFolder(activity)
    private var lastReport: FolderReport? = null
    private var hasScanned = false
    private var scanning = false
    private val picker = activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            runCatching {
                require(tree.authority == "com.android.externalstorage.documents")
                val previous = activity.treeUri()
                val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
                activity.contentResolver.takePersistableUriPermission(tree, read)
                activity.ortixPrefs().edit().putString("tree", tree.toString()).apply()
                if (previous != null && previous != tree) runCatching {
                    activity.contentResolver.releasePersistableUriPermission(previous, read)
                }
                checkFolder(true)
            }.onFailure { message("Scegli una cartella della memoria locale.") }
        }
    }

    private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private fun active(db: ContextualDatabase, uri: Uri) =
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            db === current() && db.loaded && db.fileUri == uri

    /** Opens the row by row screen with the conflicts seen in the chosen folder, if any. */
    fun compareAll() {
        val db = current() ?: return
        val archive = db.fileUri ?: return
        val tree = activity.treeUri()
        activity.lifecycleScope.launch {
            val conflicts = withContext(Dispatchers.IO) {
                tree?.let { runCatching { inspector.inspect(it, archive).conflicts }.getOrNull() }
            }
            if (active(db, archive)) compare(conflicts.orEmpty())
        }
    }

    fun checkFolder(manual: Boolean = false) {
        val db = current() ?: return
        val archive = db.fileUri ?: return
        if (!db.loaded || !db.isMergeDataAllowed() || scanning) return
        val tree = activity.treeUri()
        if (tree == null && !manual && activity.ortixPrefs().getBoolean("asked", false)) return
        scanning = true
        activity.lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) {
                tree?.let {
                    runCatching {
                        val scan = inspector.inspect(it, archive)
                        val merged = db.mergedConflict
                        if (merged == null || merged.first !in scan.conflicts) scan
                        else if (merged.second.contentEquals(activity.digest(merged.first))) {
                            scan.copy(conflicts = scan.conflicts - merged.first)
                        } else {
                            db.mergedConflict = null
                            scan
                        }
                    }.getOrNull()
                }
            }
            scanning = false
            if (!active(db, archive)) return@launch
            if (!manual && hasScanned && lastReport == report) return@launch
            hasScanned = true
            activity.ortixPrefs().edit().putBoolean("asked", true).apply()
            lastReport = report
            updateConflictWidget(activity, report?.conflicts?.size ?: -1)
            val conflicts = report?.conflicts.orEmpty()
            if (!manual && report?.marker == true && conflicts.isEmpty()) return@launch
            val status = when (report?.marker) {
                true -> "Trovato .stfolder. Lo stato degli altri dispositivi è sconosciuto."
                false -> "Segnale .stfolder non visibile. Aggiungi la cartella a Syncthing e condividila con gli altri dispositivi."
                null -> "Scegli la cartella locale condivisa in Syncthing che contiene l’archivio. Serve l’accesso in lettura per cercare .stfolder e conflitti."
            }
            val dialog = AlertDialog.Builder(activity)
                .setTitle(if (conflicts.isEmpty()) "Cartella Syncthing" else "Conflitti da controllare: ${conflicts.size}")
                .setMessage(status + if (conflicts.isEmpty()) {
                    if (report == null) "" else "\n\nNessun nuovo conflitto visibile."
                } else conflicts.joinToString("", "\n\nAltre versioni dell’intero archivio:") {
                    val name = it.lastPathSegment?.substringAfterLast('/').orEmpty()
                    "\n• ${Labels.conflict(name) ?: name}"
                } + "\n\nScegli Confronta per vedere quali voci e campi cambiano.")
                .setNeutralButton("Scegli cartella") { _, _ -> picker.launch(null) }
                .setNegativeButton("Chiudi", null)
            if (conflicts.isNotEmpty()) dialog.setPositiveButton("Confronta") { _, _ ->
                if (conflicts.size > 1) compare(conflicts)
                else AlertDialog.Builder(activity).setTitle("Come vuoi confrontare?")
                    .setItems(arrayOf("Una differenza alla volta, in un nuovo file",
                        "Unione rapida nell’archivio aperto")) { _, i ->
                        if (i == 0) compare(conflicts) else authorize(conflicts.first())
                    }.show()
            }
            dialog.show()
        }
    }

    fun review(uri: Uri) {
        val db = current() ?: return
        val archive = db.fileUri ?: return
        val baseline = db.openedDigest ?: return
        if (db.isReadOnly || db.dataModifiedSinceLastLoading) {
            message("Prima salva le modifiche e apri l’archivio in scrittura.")
            return
        }
        activity.lifecycleScope.launch {
            val review = withContext(Dispatchers.IO) {
                runCatching { activity.compareConflict(db, uri) }.getOrNull()
            }
            if (!active(db, archive) || baseline !== db.openedDigest) return@launch
            if (review == null) {
                AlertDialog.Builder(activity).setTitle("Copia non verificata")
                    .setMessage("Potrebbe essere incompleta, diversa o avere un’altra password. Attendi, poi riprova. Per una password diversa usa Unisci da … e inserisci la sua password.")
                    .setPositiveButton("Chiudi", null).show()
                return@launch
            }
            if (!review.safe) {
                AlertDialog.Builder(activity).setTitle("Modifiche simultanee")
                    .setMessage(review.summary).setPositiveButton("Chiudi", null).show()
                return@launch
            }
            AlertDialog.Builder(activity).setTitle("Unire le copie?")
                .setMessage(review.summary)
                .setNegativeButton("Annulla", null)
                .setPositiveButton("Unisci e salva") { _, _ ->
                    if (active(db, archive) && baseline === db.openedDigest && !db.dataModifiedSinceLastLoading) {
                        db.confirmedConflict = review.uri to review.hash
                        merge(review.uri)
                    }
                }.show()
        }
    }
}
