// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.kunzisoft.keepass.database.ContextualDatabase
import com.kunzisoft.keepass.database.MainCredential
import com.kunzisoft.keepass.database.action.LoadDatabaseRunnable
import com.kunzisoft.keepass.database.action.MergeDatabaseRunnable
import com.kunzisoft.keepass.database.action.SaveDatabaseRunnable
import com.kunzisoft.keepass.database.crypto.kdf.KdfFactory
import com.kunzisoft.keepass.database.element.*
import com.kunzisoft.keepass.database.element.security.ProtectedString
import org.joda.time.Instant
import org.junit.Test
import java.io.File
import java.io.IOException

class ArchiveTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun file(name: String) = File(context.filesDir, "ortix-test-$name.kdbx")
    private fun fake() = CharArray(16) { ('A'.code + it).toChar() }
    private fun save(db: ContextualDatabase, dest: File? = null, initial: Boolean = false) {
        if (dest != null) {
            dest.delete()
            check(dest.createNewFile())
            db.fileUri = Uri.fromFile(dest)
            db.openedDigest = null
        }
        val action = SaveDatabaseRunnable(context, db, true,
            if (initial) MainCredential(fake()) else null, { _, _ -> error("hardware") })
        action.run()
        check(action.result.isSuccess)
    }

    private fun open(path: File): ContextualDatabase {
        val db = ContextualDatabase()
        val load = LoadDatabaseRunnable(context, db, Uri.fromFile(path), MainCredential(fake()),
            { _, _ -> error("hardware") }, false, false, false, null)
        load.run()
        check(load.result.isSuccess)
        return db
    }

    private fun attach(db: Database, entry: Entry, name: String) {
        val binary = checkNotNull(db.buildNewBinaryAttachment())
        binary.getGzipOutputDataStream(db.binaryCache).use { it.write(name.toByteArray()) }
        entry.putAttachment(Attachment(name, binary), db.attachmentPool)
    }

    private val fields = mapOf(
        "custom" to "àè字", "otp" to "otpauth://totp/demo?secret=JBSWY3DPEHPK3PXP",
        "KPEX_PASSKEY_USERNAME" to "demo", "KPEX_PASSKEY_PRIVATE_KEY_PEM" to "synthetic",
        "KPEX_PASSKEY_CREDENTIAL_ID" to "AQID", "KPEX_PASSKEY_USER_HANDLE" to "BAUG",
        "KPEX_PASSKEY_RELYING_PARTY" to "example.invalid"
    )

    private fun fixture(path: File, v4: Boolean) {
        val db = ContextualDatabase()
        db.createData("Test", "Root", null)
        db.kdfEngine = if (v4) KdfFactory.argon2idKdf else KdfFactory.aesKdf
        db.kdfEngine!!.randomize()
        db.checkVersion()
        val folder = db.createGroup()!!.apply { title = "Folder" }
        db.addGroupTo(folder, db.rootGroup!!)
        val entry = db.createEntry()!!.apply {
            title = "Record"
            username = "demo"
            password = fake()
            url = "https://example.invalid"
            notes = "previous"
            lastModificationTime = DateInstant(Instant(1600000000000L))
            addEntryToHistory(Entry(this, false))
            notes = "current"
            lastModificationTime = DateInstant(Instant(1610000000000L))
        }
        fields.forEach { (k, v) -> entry.putExtraField(Field(k, ProtectedString(true, v))) }
        attach(db, entry, "original.bin")
        db.addEntryTo(entry, folder)
        val bin = db.createEntry()!!.apply { title = "Discarded" }
        db.addEntryTo(bin, folder)
        db.recycle(bin, "Trash")
        // Older than the deletion: the format keeps whole seconds.
        db.addEntryTo(db.createEntry()!!.apply {
            title = "Remove"
            lastModificationTime = DateInstant(Instant(1600000000000L))
        }, folder)
        save(db, path, true)
        db.clearAndClose()
    }

    private fun folder(db: Database) = db.rootGroup!!.getChildGroups().single { it.title == "Folder" }
    private fun record(db: Database) = folder(db).getChildEntries().single { it.title == "Record" }
    private fun verify(db: Database, v4: Boolean) {
        check(db.version.endsWith(if (v4) "4.0" else "3.1"))
        check(db.recycleBin!!.getChildEntries().single().title == "Discarded")
        val entry = record(db)
        check(entry.username == "demo" && entry.password.contentEquals(fake()))
        check(entry.url == "https://example.invalid" && entry.notes == "current")
        check(entry.getHistory().single().notes == "previous")
        check(entry.getExtraFields().associate { it.name to String(it.protectedValue.charArrayValue) } == fields)
        check(entry.getOtpElement() != null && entry.getPasskey() != null)
        verifyAttachments(db, entry, setOf("original.bin"))
    }

    private fun verifyAttachments(db: Database, entry: Entry, names: Set<String>) {
        val attachments = entry.getAttachments(db.attachmentPool)
        check(attachments.map { it.name }.toSet() == names)
        for (attachment in attachments) {
            attachment.binaryData.getUnGzipInputDataStream(db.binaryCache).use {
                check(it.readBytes().contentEquals(attachment.name.toByteArray()))
            }
        }
    }

    private fun roundTrip(v4: Boolean) {
        val start = file("start-$v4")
        fixture(start, v4)
        val db = open(start)
        verify(db, v4)
        val id = record(db).nodeId
        val out = file("out-$v4")
        save(db, out)
        val reopened = open(out)
        verify(reopened, v4)
        check(record(reopened).nodeId == id)
    }

    @Test fun v31() = roundTrip(false)
    @Test fun v4() = roundTrip(true)

    @Test fun concurrentAndInterrupted() {
        val path = file("safety")
        fixture(path, false)
        val db = open(path)
        val bytes = path.readBytes()
        path.writeBytes(bytes.copyOf(20))
        check(runCatching { save(db) }.isFailure)
        check(path.length() == 20L && runCatching { open(path) }.isFailure)
        path.writeBytes(bytes)
        val previous = context.recoveryDir().listFiles().orEmpty().toSet()
        val guard = ArchiveSafety(context, db) { input, out ->
            out.write(input.read())
            throw IOException("test interruption")
        }
        check(runCatching { guard.save(null, false) { it.writeBytes(bytes) } }.isFailure)
        check(path.length() == 1L)
        val backup = (context.recoveryDir().listFiles().orEmpty().toSet() - previous).single()
        check(backup.readBytes().contentEquals(bytes))
        verify(open(backup), false)
    }

    @Test fun sameTimeOrDifferentCredential() {
        val path = file("ties")
        val other = file("also")
        fixture(path, false)
        val local = open(path)
        val remote = open(path)
        record(remote).notes = "different"
        save(remote, other)
        val uri = Uri.fromFile(other)
        val before = path.readBytes()
        check(!context.compareConflict(local, uri).safe)
        val different = MainCredential(CharArray(12) { ('a'.code + it).toChar() })
        val change = SaveDatabaseRunnable(context, remote, true, different, { _, _ -> error("hardware") })
        change.run()
        check(change.result.isSuccess)
        check(runCatching { context.compareConflict(local, uri) }.isFailure)
        check(path.readBytes().contentEquals(before))
        check(record(local).notes == "current")
    }

    @Test fun divergentCopies() {
        val original = file("local")
        val other = file("remote")
        fixture(original, true)
        original.copyTo(other, overwrite = true)
        val db = open(original)
        val remote = open(other)
        record(db).apply {
            notes = "local"
            lastModificationTime = DateInstant(Instant(1620000000000L))
        }
        save(db)
        record(remote).apply {
            notes = "remote"
            lastModificationTime = DateInstant(Instant(1630000000000L))
            attach(remote, this, "new.bin")
        }
        remote.deleteEntry(folder(remote).getChildEntries().single { it.title == "Remove" })
        save(remote)
        val uri = Uri.fromFile(other)
        val review = context.compareConflict(db, uri)
        check(review.safe)
        db.confirmedConflict = uri to review.hash
        val action = MergeDatabaseRunnable(context, uri, null, { _, _ -> error("hardware") },
            db, true, { _, _ -> error("hardware") }, null)
        action.run()
        check(action.result.isSuccess)
        check(db.mergedConflict?.first == uri)
        check(context.digest(uri).contentEquals(review.hash))
        val merged = open(original)
        val result = record(merged)
        check(result.notes == "remote")
        check(result.getHistory().any { it.notes == "local" })
        check(folder(merged).getChildEntries().size == 1)
        verifyAttachments(merged, result, setOf("original.bin", "new.bin"))
    }
}
