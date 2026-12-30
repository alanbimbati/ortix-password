// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.net.Uri
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.kunzisoft.keepass.app.database.FileDatabaseHistoryAction
import it.ortix.centro.CentroOrtix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ortix/Password as the default place of the archive, on the start screen: a new archive is born
 * there and one that arrived from another device shows up in the list by itself.
 */
internal class OrtixHome(
    private val activity: FragmentActivity,
    /** A new empty file, ready for the main credential. */
    private val created: (Uri) -> Unit,
    /** Android's own "create document" window, as before. */
    private val pick: () -> Unit,
    private val open: (Uri) -> Unit,
    private val refresh: () -> Unit
) {
    /** Set when the person leaves for Ortix's confirmation: go on at the return. */
    private var creating = false
    private var busy = false
    private var looking = false
    private var dialog: AlertDialog? = null

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) = look()
            override fun onDestroy(owner: LifecycleOwner) {
                dialog?.dismiss()
            }
        })
    }

    private fun resumed() = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    private fun isHome(ortix: OrtixInfo) = ortix.folder?.trimEnd('/').equals(ortixHome(), true)

    private fun ask(title: String, text: String, yes: String, no: String?, then: () -> Unit, otherwise: () -> Unit = {}) {
        dialog?.dismiss()
        dialog = AlertDialog.Builder(activity).setTitle(title).setMessage(text)
            .setPositiveButton(yes) { _, _ -> then() }
            .apply { if (no != null) setNegativeButton(no) { _, _ -> otherwise() } }
            .show()
    }

    private fun useHome() {
        activity.lifecycleScope.launch {
            val asked = withContext(Dispatchers.IO) {
                runCatching { CentroOrtix(activity).richiediCartella(activity, ortixHome()) }.getOrDefault(false)
            }
            if (!asked) {
                creating = false
                activity.ortixFailed()
            }
        }
    }

    /** «Crea un archivio». */
    fun create() {
        if (busy) return
        busy = true
        activity.lifecycleScope.launch {
            val ortix = withContext(Dispatchers.IO) { activity.readOrtix() }
            busy = false
            if (!resumed()) return@launch
            when {
                // Without a usable Ortix, or with another folder already chosen, nothing changes.
                ortix.contract < 2 || (ortix.folder != null && !isHome(ortix)) -> pick()
                ortix.folder == null -> ask("Dove tenere l’archivio", SyncStatus.PROPOSAL,
                    "Usa ${SyncStatus.HOME}", "Scelgo io", {
                        creating = true
                        useHome()
                    }, pick)
                else -> ask("Dove tenere l’archivio", SyncStatus.PROPOSAL,
                    "Usa ${SyncStatus.HOME}", "Scelgo io", { born(ortix) }, pick)
            }
        }
    }

    private fun born(ortix: OrtixInfo) {
        val tree = ortix.tree?.let(Uri::parse)
        if (tree == null) {
            activity.ortixFailed()
            return
        }
        activity.lifecycleScope.launch {
            val (present, uri) = withContext(Dispatchers.IO) {
                runCatching {
                    val present = activity.ortixFiles(tree).archives().firstOrNull()
                    when {
                        present == null -> null to activity.ortixCreate(tree, "Archivio.kdbx")
                        // An empty one is a creation that was left halfway: it is taken up again.
                        present.size == 0L -> null to present.uri
                        else -> present.name to present.uri
                    }
                }.getOrDefault(null to null)
            }
            if (!resumed()) return@launch
            when {
                uri == null -> activity.ortixFailed()
                present == null -> created(uri)
                else -> ask("C’è già un archivio", "In ${SyncStatus.HOME} c’è «$present». " +
                    "La cartella ne tiene uno solo.", "Apri quello", "Scelgo io", { open(uri) }, pick)
            }
        }
    }

    /** At every return: finish a creation, list what Ortix/Password holds, notice an arrival. */
    private fun look() {
        if (looking) return
        looking = true
        activity.lifecycleScope.launch {
            val prefs = activity.ortixPrefs()
            val (ortix, fresh) = withContext(Dispatchers.IO) {
                val ortix = activity.readOrtix()
                val tree = ortix.tree?.let(Uri::parse)
                val known = prefs.getStringSet("found", emptySet()).orEmpty()
                ortix to if (tree == null || !isHome(ortix)) emptyList() else runCatching {
                    activity.ortixFiles(tree).archives().filter { it.size > 0 }.map { it.uri }
                        .filter { it.toString() !in known }
                }.getOrDefault(emptyList())
            }
            looking = false
            if (fresh.isNotEmpty()) {
                // Once per archive: one that the person removes from the list stays removed.
                val known = prefs.getStringSet("found", emptySet()).orEmpty()
                prefs.edit().putStringSet("found", known + fresh.map { it.toString() }).apply()
                val history = FileDatabaseHistoryAction.getInstance(activity.applicationContext)
                for (uri in fresh) history.addOrUpdateDatabaseUri(uri) { if (resumed()) refresh() }
            }
            if (!resumed()) return@launch
            if (creating) {
                creating = false
                if (isHome(ortix)) born(ortix)
            } else if (ortix.arrived && !prefs.getBoolean("arrived", false) && dialog?.isShowing != true) {
                prefs.edit().putBoolean("arrived", true).apply()
                ask("Cartella arrivata", SyncStatus.ARRIVED + "\n\n" + SyncStatus.KEY_FILE,
                    "Usa ${SyncStatus.HOME}", "Non ora", ::useHome)
            }
        }
    }
}
