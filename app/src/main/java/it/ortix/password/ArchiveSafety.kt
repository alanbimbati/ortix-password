// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.content.Context
import android.net.Uri
import com.kunzisoft.keepass.database.ContextualDatabase
import com.kunzisoft.keepass.database.element.Database
import com.kunzisoft.keepass.utils.AppUtil.getLimits
import com.kunzisoft.keepass.utils.getUriInputStream
import com.kunzisoft.keepass.utils.getUriOutputStream
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest

internal fun InputStream.fingerprint(): ByteArray = use {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(65536)
    DigestInputStream(it, digest).use { stream ->
        while (stream.read(buffer) != -1) Unit
    }
    digest.digest()
}

internal fun Context.digest(uri: Uri?) =
    checkNotNull(contentResolver.getUriInputStream(uri)).fingerprint()

internal fun Context.recoveryDir() = getDir("recovery", Context.MODE_PRIVATE)

internal fun Context.backup(uri: Uri, expected: ByteArray, merge: Boolean): File {
    val dir = recoveryDir()
    val temp = File.createTempFile("pending", ".part", dir)
    try {
        temp.outputStream().use { out ->
            checkNotNull(contentResolver.getUriInputStream(uri)).use { it.copyTo(out) }
            out.fd.sync()
        }
        check(temp.length() > 0 && temp.inputStream().fingerprint().contentEquals(expected))
        val tag = if (merge) "unione" else "salvataggio"
        val file = File(dir, "$tag-${temp.nameWithoutExtension}.kdbx")
        check(temp.renameTo(file))
        return file
    } finally {
        temp.delete()
    }
}

// A documents provider cannot promise an atomic rename. Never truncate before
// checking the old version and retaining an independently readable copy.
internal class ArchiveSafety(
    private val context: Context,
    private val database: ContextualDatabase,
    private val transfer: (InputStream, java.io.OutputStream) -> Unit = { input, out -> input.copyTo(out) }
) {
    private val resolver = context.contentResolver

    fun save(copy: Uri?, verifyMerge: Boolean, encode: (File) -> Unit) {
        val uri = checkNotNull(copy ?: database.fileUri)
        val expected = if (copy == null) database.openedDigest else null
        val stage = File.createTempFile("encoded", ".tmp", context.cacheDir)
        try {
            encode(stage)
            check(stage.length() > 0)
            val encoded = stage.inputStream().fingerprint()
            if (verifyMerge) verify(stage.inputStream())
            val restore = if (expected != null) context.backup(uri, expected, false) else null
            if (expected == null) {
                // A new document must be empty, including "save a copy".
                check(checkNotNull(resolver.getUriInputStream(uri)).use { it.read() == -1 })
            } else {
                check(context.digest(uri).contentEquals(expected))
            }
            checkNotNull(resolver.getUriOutputStream(uri)).use { out ->
                stage.inputStream().use { transfer(it, out) }
            }
            check(context.digest(uri).contentEquals(encoded))
            if (verifyMerge) verify(checkNotNull(resolver.getUriInputStream(uri)))
            if (copy == null) database.openedDigest = encoded
            // Interrupted saves and pre-merge snapshots remain available.
            restore?.delete()
        } finally {
            stage.delete()
        }
    }

    private fun verify(input: InputStream) {
        val checkDb = Database()
        try {
            database.reloadData(input, context.getLimits(), null, checkDb)
            check(checkDb.rootGroup?.nodeId == database.rootGroup?.nodeId)
        } finally {
            checkDb.clearAndClose()
        }
    }
}
