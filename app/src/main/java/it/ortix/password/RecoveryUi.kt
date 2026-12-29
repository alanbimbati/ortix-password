// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

internal class RecoveryUi(private val activity: FragmentActivity) {
    private var selected: File? = null
    private val export = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val source = selected
        selected = null
        if (uri != null && source != null) activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = activity.contentResolver
                    check(checkNotNull(resolver.openInputStream(uri)).use { it.read() == -1 })
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { out ->
                        source.inputStream().use { it.copyTo(out) }
                    }
                    check(activity.digest(uri).contentEquals(source.inputStream().fingerprint()))
                }
            }
            Toast.makeText(activity, if (result.isSuccess) "Copia esportata" else "Esportazione non verificata", Toast.LENGTH_LONG).show()
        }
    }

    fun show() {
        val files = activity.recoveryDir().listFiles().orEmpty().filter { it.extension == "kdbx" }
            .sortedByDescending { it.lastModified() }
        val dates = DateFormat.getDateTimeInstance()
        val dialog = AlertDialog.Builder(activity).setTitle("Copie cifrate di recupero")
            .setNegativeButton("Chiudi", null)
        if (files.isEmpty()) dialog.setMessage("Nessuna copia da recuperare.")
        else dialog.setItems(files.map { file ->
            val kind = if (file.name.startsWith("unione")) "Prima di unire" else "Salvataggio interrotto"
            "$kind · ${dates.format(Date(file.lastModified()))}"
        }.toTypedArray()) { _, i ->
            selected = files[i]
            export.launch("Recupero-${files[i].lastModified()}.kdbx")
        }
        dialog.show()
    }
}
