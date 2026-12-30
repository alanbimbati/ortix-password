// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.kunzisoft.keepass.database.ContextualDatabase
import it.ortix.centro.CentroOrtix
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
    private val compare: (List<Uri>) -> Unit,
    private val close: () -> Unit
) {
    private val inspector: FolderInspector = LocalFolder(activity)
    private var lastReport: Pair<FolderReport?, List<String>>? = null
    /** Set when the user leaves for Ortix: show the status again on return. */
    private var reopen = false
    /** Set when the person leaves for Ortix to get Ortix/Password: copy the archive at the return. */
    private var moving = false
    /** The status dialog and what it shows, so that it can follow Ortix while open. */
    private var panel: AlertDialog? = null
    private var panelKey: Any? = null
    private var stale = false
    private var observer: Any? = null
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

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                val centro = CentroOrtix(activity)
                centro.smetti(observer)
                observer = centro.osserva { if (panel?.isShowing == true) checkFolder() }
            }

            override fun onPause(owner: LifecycleOwner) {
                CentroOrtix(activity).smetti(observer)
                observer = null
            }

            override fun onDestroy(owner: LifecycleOwner) {
                panel?.dismiss()
            }
        })
    }

    private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private fun active(db: ContextualDatabase, uri: Uri) =
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            db === current() && db.loaded && db.fileUri == uri

    /** Opens the row by row screen with the conflicts seen in the chosen folder, if any. */
    /** In Ortix's own folder there is nothing to choose: the access comes with the archive. */
    private fun tree(archive: Uri) =
        if (archive.authority == ORTIX_FILES) activity.ortixTree() else activity.treeUri()

    fun compareAll() {
        val db = current() ?: return
        val archive = db.fileUri ?: return
        val tree = tree(archive)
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
        if (!db.loaded || !db.isMergeDataAllowed()) return
        if (scanning) {
            stale = true
            return
        }
        val tree = tree(archive)
        val asked = activity.ortixPrefs().getBoolean("asked", false)
        val open = panel?.isShowing == true
        if (tree == null && !manual && !reopen && !open && asked && activity.ortixLauncher() == null) return
        val wanted = manual || reopen
        reopen = false
        scanning = true
        activity.lifecycleScope.launch {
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
            val path = archivePath(archive, ortix.folder)
            val home = ortixHome()
            if (moving) {
                moving = false
                if (ortix.folder?.trimEnd('/').equals(home, true)) {
                    move(db, archive, ortix)
                    return@launch
                }
            }
            show(db, archive, tree, path, report, SyncStatus.view(ortix, path, home), wanted, asked, ortix)
            if (stale) {
                stale = false
                if (panel?.isShowing == true) checkFolder()
            }
        }
    }

    private fun show(
        db: ContextualDatabase, archive: Uri, tree: Uri?, path: String?,
        report: FolderReport?, view: SyncView, wanted: Boolean, asked: Boolean, ortix: OrtixInfo
    ) {
        val open = panel?.isShowing == true
        val conflicts = report?.conflicts.orEmpty()
        // The folder read through Android is authoritative; Ortix fills in when there is none.
        val copies = if (report == null) view.copies
            else conflicts.map { it.lastPathSegment?.substringAfterLast('/').orEmpty() }
        val key = Triple(report, view, path)
        if (open && key == panelKey) return
        if (!wanted && !open && hasScanned && lastReport == (report to copies)) return
        hasScanned = true
        activity.ortixPrefs().edit().putBoolean("asked", true).apply()
        lastReport = report to copies
        updateConflictWidget(activity, report?.conflicts?.size ?: if (view.inside) copies.size else -1)
        // Unasked, the dialog opens only for a conflict or for what concerns the folder itself.
        val full = wanted || open || copies.isNotEmpty()
        if (!full && !((tree == null && !asked) || (report?.marker == false && !view.inside))) return

        val name = path?.substringAfterLast('/') ?: "l’archivio"
        val listed = copies.map { "• ${Labels.conflict(it) ?: it} – $name" } + view.conflicts
            .filter { it.copy.substringAfterLast('/') !in view.copies }
            .map { "• ${it.copy} – ${it.original}" }
        val folder = when (report?.marker) {
            true -> "Trovato .stfolder. Lo stato degli altri dispositivi è sconosciuto."
            false -> "Segnale .stfolder non visibile. Aggiungi la cartella a Syncthing e condividila con gli altri dispositivi."
            null -> "Scegli la cartella locale condivisa in Syncthing che contiene l’archivio. Serve l’accesso in lettura per cercare .stfolder e conflitti."
        }
        lateinit var shown: AlertDialog
        // The warning and its button come first: on small screens the rest is below the fold.
        val parts = mutableListOf<Any>()
        if (listed.isNotEmpty()) parts += SyncStatus.conflictTitle(listed.size) + "\n" +
            listed.joinToString("\n") + "\n" + (if (copies.isEmpty()) "Niente viene cancellato da solo."
            else "Sono altre versioni dell’archivio: niente viene unito o cancellato da solo." +
                if (report == null) " Per confrontarle tocca «Scegli cartella»." else "")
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
        // Ortix is only mentioned when the person asked or there is something to warn about.
        if (full) {
            parts += view.text
            if (view.inside) SyncStatus.strangers(report?.names.orEmpty()
                .filter { it != name && !FolderRules.conflict(name, it) })?.let { parts += it }
            for (action in view.actions) parts += action.label to {
                shown.dismiss()
                if (action == OrtixAction.MOVE && db.dataModifiedSinceLastLoading) {
                    message("Prima salva le modifiche.")
                } else if (action == OrtixAction.MOVE && ortix.folder != null) {
                    move(db, archive, ortix)
                } else {
                    reopen = true
                    moving = action == OrtixAction.MOVE
                    activity.lifecycleScope.launch {
                        if (!withContext(Dispatchers.IO) { activity.askOrtix(action, path) }) {
                            reopen = false
                            moving = false
                            activity.ortixFailed()
                        }
                    }
                }
                Unit
            }
        }
        if (!view.inside) parts += folder
        if (archive.authority != ORTIX_FILES) parts += "Scegli cartella" to {
            shown.dismiss()
            picker.launch(null)
        }
        panel?.dismiss()
        shown = AlertDialog.Builder(activity)
            .setTitle("Sincronizzazione")
            .setView(activity.syncPanel(parts))
            .setNegativeButton("Chiudi", null)
            .show()
        panel = shown
        panelKey = key
    }

    /** Copies the archive to Ortix/Password and checks the copy. The original is never touched. */
    private fun move(db: ContextualDatabase, archive: Uri, ortix: OrtixInfo) {
        val tree = ortix.tree?.let(Uri::parse)
        if (tree == null) {
            activity.ortixFailed()
            return
        }
        if (db.dataModifiedSinceLastLoading) {
            message("Prima salva le modifiche.")
            return
        }
        val name = archivePath(archive)?.substringAfterLast('/')?.takeIf { it.endsWith(".kdbx", true) }
            ?: "Archivio.kdbx"
        activity.lifecycleScope.launch {
            // Null: copied. Otherwise what to say; nothing has changed.
            val problem = withContext(Dispatchers.IO) {
                runCatching {
                    val present = activity.ortixFiles(tree).archives().firstOrNull()
                    if (present != null && present.size > 0) return@runCatching "In ${SyncStatus.HOME} c’è già " +
                        "«${present.name}». La cartella tiene un archivio solo: niente è stato copiato."
                    // An empty one is a creation that was left halfway: the copy takes its place.
                    val copy = present?.uri ?: checkNotNull(activity.ortixCreate(tree, name))
                    val same = runCatching {
                        val resolver = activity.contentResolver
                        checkNotNull(resolver.openOutputStream(copy, "wt")).use { out ->
                            checkNotNull(resolver.openInputStream(archive)).use { it.copyTo(out) }
                        }
                        val original = activity.digest(archive)
                        activity.digest(copy).contentEquals(original) && activity.digest(archive).contentEquals(original)
                    }.getOrDefault(false)
                    if (!same) {
                        runCatching { android.provider.DocumentsContract.deleteDocument(activity.contentResolver, copy) }
                        return@runCatching "Copia non verificata: l’ho tolta. Non è cambiato niente."
                    }
                    val history = com.kunzisoft.keepass.app.database.FileDatabaseHistoryAction
                        .getInstance(activity.applicationContext)
                    history.addOrUpdateDatabaseUri(copy)
                    history.deleteDatabaseFile(com.kunzisoft.keepass.model.DatabaseFile(archive)) {}
                    activity.ortixPrefs().edit().putStringSet("found",
                        activity.ortixPrefs().getStringSet("found", emptySet()).orEmpty() + copy.toString()).apply()
                    null
                }.getOrDefault("Non sono riuscito a copiare l’archivio. Non è cambiato niente.")
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (problem != null) {
                AlertDialog.Builder(activity).setMessage(problem).setPositiveButton("Chiudi", null).show()
                return@launch
            }
            AlertDialog.Builder(activity).setTitle("Copia verificata")
                .setMessage("L’archivio ora è in ${SyncStatus.HOME}, uguale all’originale. Da lì lo condividi " +
                    "con «Sincronizzazione» → «Condividi».\n\nL’originale è rimasto dov’era: l’ho solo tolto " +
                    "dalla lista. Quando sei sicuro eliminalo tu, così non ne hai due.\n\n${SyncStatus.KEY_FILE} " +
                    "All’apertura sceglilo di nuovo.\n\nOra chiudo l’archivio: riaprilo dalla lista.")
                .setCancelable(false)
                .setPositiveButton("Chiudi l’archivio") { _, _ -> close() }
                .show()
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
