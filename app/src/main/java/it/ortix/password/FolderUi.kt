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
    private var lastReport: Pair<FolderReport?, List<String>>? = null
    /** Set when the user leaves for Ortix: show the status again on return. */
    private var reopen = false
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
        val asked = activity.ortixPrefs().getBoolean("asked", false)
        if (tree == null && !manual && !reopen && asked && activity.ortixLauncher() == null) return
        val wanted = manual || reopen
        reopen = false
        scanning = true
        activity.lifecycleScope.launch {
            val path = archivePath(archive)
            val (report, ortix) = withContext(Dispatchers.IO) {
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
                } to activity.readOrtix()
            }
            scanning = false
            if (!active(db, archive)) return@launch
            val view = SyncStatus.view(ortix, path, report?.marker)
            // The folder read through Android is authoritative; Ortix fills in when there is none.
            val seenByOrtix = if (report == null) view.conflicts else emptyList()
            val key = report to seenByOrtix
            if (!wanted && hasScanned && lastReport == key) return@launch
            hasScanned = true
            activity.ortixPrefs().edit().putBoolean("asked", true).apply()
            lastReport = key
            updateConflictWidget(activity, report?.conflicts?.size
                ?: if (view.inside) seenByOrtix.size else -1)
            val conflicts = report?.conflicts.orEmpty()
            val count = if (report == null) seenByOrtix.size else conflicts.size
            if (!wanted && count == 0 && (report?.marker == true || view.inside || (tree == null && asked)))
                return@launch
            val names = if (report == null) seenByOrtix else
                conflicts.map { it.lastPathSegment?.substringAfterLast('/').orEmpty() }
            val warning = if (count == 0) "" else
                "Attenzione: Syncthing ha lasciato altre versioni dell’intero archivio:" +
                    names.joinToString("") { "\n• ${Labels.conflict(it) ?: it}" } +
                    "\nNiente viene unito da solo. " +
                    (if (report == null) "Per confrontarle tocca «Scegli cartella» e indica quella dell’archivio."
                    else "Scegli Confronta per vedere quali voci e campi cambiano.") + "\n\n"
            val none = if (count == 0 && report != null) "\n\nNessun nuovo conflitto visibile." else ""
            lateinit var shown: AlertDialog
            // The warning and its button come first: on small screens the rest is below the fold.
            val parts = mutableListOf<Any>()
            if (count > 0) parts += warning.trim()
            if (conflicts.isNotEmpty()) parts += "Confronta" to {
                shown.dismiss()
                if (conflicts.size > 1) compare(conflicts)
                else AlertDialog.Builder(activity).setTitle("Come vuoi confrontare?")
                    .setItems(arrayOf("Una differenza alla volta, in un nuovo file",
                        "Unione rapida nell’archivio aperto")) { _, i ->
                        if (i == 0) compare(conflicts) else authorize(conflicts.first())
                    }.show()
                Unit
            }
            parts += view.text + none
            parts.addAll(activity.ortixButtons(view.actions, path) {
                reopen = true
                shown.dismiss()
            })
            parts += "Scegli cartella" to {
                shown.dismiss()
                picker.launch(null)
            }
            val dialog = AlertDialog.Builder(activity)
                .setTitle(if (count == 0) "Cartella Syncthing" else "Conflitti da controllare: $count")
                .setView(activity.syncPanel(parts))
                .setNegativeButton("Chiudi", null)
            shown = dialog.show()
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
