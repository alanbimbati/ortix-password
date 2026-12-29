// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.content.Context
import android.net.Uri
import com.kunzisoft.keepass.database.ContextualDatabase
import com.kunzisoft.keepass.database.MainCredential
import com.kunzisoft.keepass.database.element.Database
import com.kunzisoft.keepass.utils.AppUtil.getLimits
import com.kunzisoft.keepass.utils.getBinaryDir
import com.kunzisoft.keepass.utils.getUriInputStream
import com.kunzisoft.keepass.utils.getUriOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID

/** A copy read in memory. The file behind [uri] is only ever read. */
internal class Copy(val uri: Uri, val database: Database, val bytes: ByteArray, private val work: File?) {
    val digest: ByteArray = ByteArrayInputStream(bytes).fingerprint()
    fun close() {
        database.clearAndClose()
        work?.deleteRecursively()
    }
}

private fun Context.bytes(uri: Uri): ByteArray =
    checkNotNull(contentResolver.getUriInputStream(uri)).use { it.readBytes() }

/** Without [credential] the key of the open archive is used. */
internal fun Context.readCopy(current: ContextualDatabase, uri: Uri, credential: MainCredential?): Copy {
    val bytes = bytes(uri)
    val database = Database()
    var work: File? = null
    try {
        if (credential == null) {
            current.reloadData(ByteArrayInputStream(bytes), getLimits(), null, database)
        } else {
            val dir = File(getBinaryDir(), "compare-${UUID.randomUUID()}")
            check(dir.mkdirs())
            work = dir
            database.loadData(ByteArrayInputStream(bytes), credential.toMasterCredential(contentResolver),
                { _, _ -> error("hardware") }, true, false, dir, getLimits(), false, null)
        }
        check(database.databaseKDBX != null) { "Solo archivi KDBX" }
        return Copy(uri, database, bytes, work)
    } catch (e: Throwable) {
        database.clearAndClose()
        work?.deleteRecursively()
        throw e
    }
}

/**
 * Builds the decided archive and writes it to [target], which must be a new empty document.
 * The result is read again before and after writing, and every source is checked unchanged.
 */
internal fun Context.writeCompared(
    current: ContextualDatabase, copies: List<Copy>, comparison: Comparison, target: Uri
): List<String> {
    require(copies.none { it.uri == target })
    check(checkNotNull(contentResolver.getUriInputStream(target)).use { it.read() == -1 }) {
        "Il file scelto non è vuoto"
    }
    fun unchanged() = copies.forEach {
        check(digest(it.uri).contentEquals(it.digest)) { "Una copia è cambiata: ricomincia il confronto" }
    }
    unchanged()
    val result = Database()
    val stage = File.createTempFile("compare", ".tmp", cacheDir)
    try {
        current.reloadData(ByteArrayInputStream(copies[0].bytes), getLimits(), null, result)
        val notes = comparison.build(result)
        result.checkVersion()
        result.saveData(File.createTempFile("db_", ".tmp", cacheDir), { stage.outputStream() }, null,
            { _, _ -> error("hardware") }, getLimits())
        val planned = snapshot(result)
        fun verify(bytes: ByteArray) {
            val read = Database()
            try {
                result.reloadData(ByteArrayInputStream(bytes), getLimits(), null, read)
                check(snapshot(read) == planned) { "La rilettura non corrisponde alle scelte" }
            } finally {
                read.clearAndClose()
            }
        }
        val encoded = stage.readBytes()
        verify(encoded)
        checkNotNull(contentResolver.getUriOutputStream(target)).use { it.write(encoded) }
        val written = bytes(target)
        check(written.contentEquals(encoded)) { "Il nuovo file non è completo" }
        verify(written)
        unchanged()
        return notes
    } finally {
        result.clearAndClose()
        stage.delete()
    }
}
