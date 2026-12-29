// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.kunzisoft.keepass.database.ContextualDatabase
import com.kunzisoft.keepass.database.MainCredential
import com.kunzisoft.keepass.database.action.LoadDatabaseRunnable
import com.kunzisoft.keepass.database.action.SaveDatabaseRunnable
import com.kunzisoft.keepass.database.crypto.kdf.KdfFactory
import com.kunzisoft.keepass.database.element.*
import com.kunzisoft.keepass.database.element.security.ProtectedString
import org.joda.time.Instant
import org.junit.Test
import java.io.File

/** Five synthetic copies of one archive. No real data. */
class CompareTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun file(name: String) = File(context.filesDir, "ortix-compare-$name.kdbx")
    private fun fake() = CharArray(16) { ('A'.code + it).toChar() }
    private fun other() = CharArray(12) { ('a'.code + it).toChar() }
    private fun time(n: Long) = DateInstant(Instant(1600000000000L + n * 1000000L))

    private fun save(db: ContextualDatabase, initial: Boolean = false, key: CharArray? = null) {
        val action = SaveDatabaseRunnable(context, db, true,
            if (initial) MainCredential(fake()) else key?.let { MainCredential(it) },
            { _, _ -> error("hardware") })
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

    private fun attach(db: Database, entry: Entry, name: String, body: String) {
        val binary = checkNotNull(db.buildNewBinaryAttachment())
        binary.getGzipOutputDataStream(db.binaryCache).use { it.write(body.toByteArray()) }
        entry.putAttachment(Attachment(name, binary), db.attachmentPool)
    }

    private fun entry(db: Database, title: String): Entry? {
        val all = mutableListOf<Group>()
        fun walk(group: Group) { all.add(group); group.getChildGroups().forEach(::walk) }
        walk(db.rootGroup!!)
        return all.flatMap { it.getChildEntries() }.singleOrNull { it.title == title }
    }

    private fun field(e: Entry, name: String, value: String) =
        e.putExtraField(Field(name, ProtectedString(true, value)))

    private fun value(e: Entry, name: String) =
        e.getExtraFields().singleOrNull { it.name == name }?.let { String(it.protectedValue.charArrayValue) }

    private fun body(db: Database, e: Entry, name: String) =
        e.getAttachments(db.attachmentPool).single { it.name == name }
            .binaryData.getUnGzipInputDataStream(db.binaryCache).use { String(it.readBytes()) }

    private fun edit(path: File, key: CharArray? = null, change: (ContextualDatabase) -> Unit) {
        file("base").copyTo(path, overwrite = true)
        val db = open(path)
        change(db)
        save(db, key = key)
        db.clearAndClose()
    }

    private fun groups(db: Database): List<Group> {
        val all = mutableListOf<Group>()
        fun walk(group: Group) { all.add(group); group.getChildGroups().forEach(::walk) }
        walk(db.rootGroup!!)
        return all
    }

    private fun group(db: Database, title: String) = groups(db).singleOrNull { it.title == title }

    private fun aside(db: Database) = groups(db).single { it.title.startsWith(ASIDE) }

    private fun alpha(db: Database, n: Long, change: Entry.() -> Unit) = entry(db, "Alpha")!!.apply {
        addEntryToHistory(Entry(this, false))
        change()
        lastModificationTime = time(n)
    }

    private fun fixture(v4: Boolean): List<File> {
        val base = file("base")
        base.delete()
        check(base.createNewFile())
        val db = ContextualDatabase()
        db.createData("Test", "Root", null)
        db.kdfEngine = if (v4) KdfFactory.argon2idKdf else KdfFactory.aesKdf
        db.kdfEngine!!.randomize()
        db.fileUri = Uri.fromFile(base)
        val folder = db.createGroup()!!.apply { title = "Folder" }
        db.addGroupTo(folder, db.rootGroup!!)
        fun add(title: String) = db.createEntry()!!.apply {
            this.title = title
            password = fake()
            lastModificationTime = time(1)
            db.addEntryTo(this, folder)
        }
        add("Alpha").apply {
            username = "u0"
            notes = "n0"
            field(this, "custom", "c0")
            field(this, "otp", "otpauth://totp/demo?secret=JBSWY3DPEHPK3PXP")
            field(this, "KPEX_PASSKEY_USERNAME", "p0")
            field(this, "KPEX_PASSKEY_PRIVATE_KEY_PEM", "k0")
            attach(db, this, "original.bin", "zero")
            lastModificationTime = time(1)
        }
        add("Beta")
        add("Gamma").apply { notes = "same"; attach(db, this, "gamma.bin", "g") }
        add("Delta")
        db.recycle(add("Old"), "Trash")
        save(db, true)
        db.clearAndClose()

        val copies = (0..4).map { file("copy$it") }
        base.copyTo(copies[0], overwrite = true)
        edit(copies[1]) { d ->
            alpha(d, 2) { password = "secret-one".toCharArray() }
            d.addEntryTo(d.createEntry()!!.apply { title = "Only1" }, d.rootGroup!!)
        }
        edit(copies[2]) { d ->
            alpha(d, 3) {
                notes = "n2"
                field(this, "otp", "otpauth://totp/demo?secret=KRSXG5A")
                attach(d, this, "original.bin", "two")
                attach(d, this, "new.bin", "added")
            }
        }
        edit(copies[3]) { d ->
            alpha(d, 4) {
                field(this, "KPEX_PASSKEY_USERNAME", "p3")
                field(this, "KPEX_PASSKEY_PRIVATE_KEY_PEM", "k3")
                password = "secret-three".toCharArray()
            }
            d.deleteEntry(entry(d, "Beta")!!)
        }
        edit(copies[4]) { d ->
            alpha(d, 5) { username = "u4" }
            d.recycle(entry(d, "Delta")!!, "Trash")
            d.addEntryTo(d.createEntry()!!.apply { title = "Only4" }, d.rootGroup!!)
        }
        return copies
    }

    private fun pick(item: Item, key: String, copy: Int) {
        val row = checkNotNull(item.row(key)) { key }
        row.picked = row.options.indexOfFirst { copy in it.copies }.also { check(it >= 0) }
    }

    private fun decide(comparison: Comparison) {
        fun item(title: String) = comparison.items.single { it.title == title }
        comparison.items.forEach { i -> i.rows.forEach { it.picked = null } }
        item("Alpha").let {
            pick(it, "s:Password", 1)
            pick(it, "s:Notes", 2)
            pick(it, "s:UserName", 4)
            pick(it, "otp", 2)
            pick(it, "passkey", 3)
            pick(it, "a:original.bin", 0)
            pick(it, "a:new.bin", 2)
        }
        item("Beta").row(PRESENCE)!!.picked = DROP
        pick(item("Delta"), "group", 4)
        item("Only1").row(PRESENCE)!!.picked = KEEP
        item("Only4").row(PRESENCE)!!.picked = DROP
    }

    private fun run(v4: Boolean) {
        val files = fixture(v4)
        val originals = files.map { it.readBytes() }
        fun untouched() = files.forEachIndexed { i, f -> check(f.readBytes().contentEquals(originals[i])) }
        val current = open(files[0])
        val copies = files.map { context.readCopy(current, Uri.fromFile(it), null) }
        val before = copies.map { snapshot(it.database) }
        val comparison = Comparison(copies.map { it.database })
        check(comparison.identicalEntries == 2) { "${comparison.identicalEntries}" } // Gamma and Old
        check(comparison.items.map { it.title }.toSet() == setOf("Alpha", "Beta", "Delta", "Only1", "Only4"))
        val alphaItem = comparison.items.single { it.title == "Alpha" }
        check(alphaItem.row("s:Password")!!.secret && alphaItem.row("otp")!!.secret &&
            alphaItem.row("passkey")!!.secret)
        check(alphaItem.row("s:Password")!!.options.size == 3)
        check(comparison.items.single { it.title == "Beta" }.deleted == listOf(3))

        // Nothing is written while a choice is missing, and cancelling leaves no trace.
        val out = file("out-$v4")
        out.delete()
        check(out.createNewFile())
        check(runCatching { context.writeCompared(current, copies, comparison, Uri.fromFile(out)) }.isFailure)
        check(out.length() == 0L)
        untouched()
        // A source can never be the destination.
        check(runCatching {
            context.writeCompared(current, copies, comparison, Uri.fromFile(files[1]))
        }.isFailure)
        untouched()

        decide(comparison)
        check(comparison.undecided() == 0)
        context.writeCompared(current, copies, comparison, Uri.fromFile(out))
        untouched()
        check(copies.map { snapshot(it.database) } == before)

        val db = open(out)
        check(db.version.endsWith(if (v4) "4.0" else "3.1")) { db.version }
        val alpha = entry(db, "Alpha")!!
        check(String(alpha.password) == "secret-one" && alpha.notes == "n2" && alpha.username == "u4")
        check(value(alpha, "custom") == "c0")
        check(value(alpha, "otp")!!.endsWith("KRSXG5A"))
        check(value(alpha, "KPEX_PASSKEY_USERNAME") == "p3" && value(alpha, "KPEX_PASSKEY_PRIVATE_KEY_PEM") == "k3")
        check(body(db, alpha, "original.bin") == "zero" && body(db, alpha, "new.bin") == "added")
        val history = alpha.getHistory()
        // Every rejected value is still reachable.
        check(history.any { String(it.password) == "secret-three" })
        check(history.any { String(it.password) == String(fake()) && it.notes == "n0" })
        check(history.any { e -> e.getAttachments(db.attachmentPool).any { it.name == "original.bin" } &&
            body(db, e, "original.bin") == "two" })
        check(history.any { value(it, "KPEX_PASSKEY_USERNAME") == "p0" })
        check(entry(db, "Beta") == null && entry(db, "Only4") == null && entry(db, "Only1") != null)
        check(body(db, entry(db, "Gamma")!!, "gamma.bin") == "g" && entry(db, "Gamma")!!.notes == "same")
        check(db.recycleBin!!.getChildEntries().map { it.title }.toSet() == setOf("Delta", "Old"))
        db.clearAndClose()

        // The same comparison gives the same result a second time.
        val again = file("again-$v4")
        again.delete()
        check(again.createNewFile())
        context.writeCompared(current, copies, comparison, Uri.fromFile(again))
        val first = context.readCopy(current, Uri.fromFile(out), null)
        val second = context.readCopy(current, Uri.fromFile(again), null)
        fun contents(db: Database): List<List<String>> {
            val aside = entry@{ e: Entry -> "${e.parent?.title}".startsWith(ASIDE) }
            val all = groups(db).flatMap { it.getChildEntries() }
            return listOf(
                all.filterNot(aside).map { "${it.nodeId}|${it.title}|${String(it.password)}|${it.notes}" }.sorted(),
                all.filter(aside).map { "${it.title}|${String(it.password)}|${it.notes}" }.sorted()
            )
        }
        check(contents(first.database) == contents(second.database))
        first.close()
        second.close()

        // A copy changed during the review stops the writing.
        val late = file("late")
        late.delete()
        check(late.createNewFile())
        files[2].appendText("x")
        check(runCatching { context.writeCompared(current, copies, comparison, Uri.fromFile(late)) }.isFailure)
        check(late.length() == 0L)
        files[2].writeBytes(originals[2])
        copies.forEach { it.close() }
        current.clearAndClose()
    }

    @Test fun fiveCopiesKdbx4() = run(true)
    @Test fun fiveCopiesKdbx31() = run(false)

    /**
     * Folder F is edited in one copy and deleted in another, entry H has three passwords and the
     * archive keeps [items] history versions. The files stay for a manual check of the release.
     */
    private fun restrictive(items: Int, size: Long): List<File> {
        val base = file("base")
        base.delete()
        check(base.createNewFile())
        val db = ContextualDatabase()
        db.createData("Test", "Root", null)
        db.kdfEngine = KdfFactory.aesKdf
        db.kdfEngine!!.randomize()
        db.fileUri = Uri.fromFile(base)
        db.historyMaxItems = items
        db.historyMaxSize = size
        db.addGroupTo(db.createGroup()!!.apply { title = "F"; lastModificationTime = time(1) }, db.rootGroup!!)
        db.addEntryTo(db.createEntry()!!.apply {
            title = "H"; password = "first".toCharArray(); lastModificationTime = time(1)
        }, db.rootGroup!!)
        save(db, true)
        db.clearAndClose()

        val copies = (0..2).map { file("limit$items-$it") }
        base.copyTo(copies[0], overwrite = true)
        edit(copies[1]) { d ->
            group(d, "F")!!.apply { notes = "changed"; lastModificationTime = time(2) }
            entry(d, "H")!!.apply { password = "second".toCharArray(); lastModificationTime = time(2) }
        }
        edit(copies[2]) { d ->
            val folder = group(d, "F")!!
            d.deleteGroup(folder)
            d.removeGroupFrom(folder, d.rootGroup!!)
            entry(d, "H")!!.apply { password = "third".toCharArray(); lastModificationTime = time(3) }
        }
        return copies
    }

    private fun excludedFolderAndLimits(items: Int, size: Long) {
        val files = restrictive(items, size)
        val originals = files.map { it.readBytes() }
        val current = open(files[0])
        val copies = files.map { context.readCopy(current, Uri.fromFile(it), null) }
        val comparison = Comparison(copies.map { it.database })
        val folder = comparison.items.single { it.kind == Kind.GROUP }
        folder.row(PRESENCE)!!.picked = DROP
        pick(comparison.items.single { it.title == "H" }, "s:Password", 1)
        check(comparison.undecided() == 0)
        val out = file("out-limit$items")
        out.delete()
        check(out.createNewFile())
        context.writeCompared(current, copies, comparison, Uri.fromFile(out))
        copies.forEach { it.close() }
        current.clearAndClose()

        fun rejected(db: Database) = aside(db).getChildEntries().map { String(it.password) }.toSet()
        val db = open(out)
        check(group(db, "F") == null)
        check(db.historyMaxItems == items && db.historyMaxSize == size)
        check(rejected(db) == setOf("first", "third"))
        check(!aside(db).isSearchable())
        // A later edit, trimmed to the limits as the app does it, and another save.
        val h = entry(db, "H")!!
        h.addEntryToHistory(Entry(h, false))
        h.password = "fourth".toCharArray()
        h.lastModificationTime = time(9)
        db.removeOldestEntryHistory(h, db.attachmentPool)
        save(db)
        db.clearAndClose()

        val later = open(out)
        if (items >= 0) check(entry(later, "H")!!.getHistory().size <= items)
        check(rejected(later) == setOf("first", "third"))
        check(later.historyMaxItems == items && later.historyMaxSize == size)
        later.clearAndClose()
        files.forEachIndexed { i, f -> check(f.readBytes().contentEquals(originals[i])) }
    }

    @Test fun noHistoryItems() = excludedFolderAndLimits(0, -1)
    @Test fun noHistorySize() = excludedFolderAndLimits(10, 0)
    @Test fun oneHistoryItem() = excludedFolderAndLimits(1, -1)

    /** An excluded folder that still holds an entry is kept, without the hidden choices. */
    @Test fun excludedFolderStillUsed() {
        val files = restrictive(2, -1)
        val used = file("used")
        files[1].copyTo(used, overwrite = true)
        open(used).let { d ->
            val inside = d.createEntry()!!.apply { title = "Inside"; lastModificationTime = time(2) }
            d.addEntryTo(inside, group(d, "F")!!)
            save(d)
            d.clearAndClose()
        }
        val current = open(files[0])
        val copies = listOf(files[0], used, files[2]).map { context.readCopy(current, Uri.fromFile(it), null) }
        val comparison = Comparison(copies.map { it.database })
        comparison.items.forEach { i ->
            if (i.kind == Kind.GROUP) i.row(PRESENCE)!!.picked = DROP
            else if (i.title == "H") pick(i, "s:Password", 2)
            else i.row(PRESENCE)!!.picked = KEEP
        }
        val out = file("out-used")
        out.delete()
        check(out.createNewFile())
        val notes = context.writeCompared(current, copies, comparison, Uri.fromFile(out))
        check(notes.any { "conservata" in it })
        val db = open(out)
        check(group(db, "F")!!.getChildEntries().single().title == "Inside")
        // The folder note that was not used is kept as text.
        check(aside(db).getChildEntries().any { e -> e.getExtraFields().any { f ->
            f.name.startsWith("Note cartella") && String(f.protectedValue.charArrayValue) == "changed" } })
        db.clearAndClose()
        copies.forEach { it.close() }
        current.clearAndClose()
    }

    /** Folders A and B, each one moved inside the other by a different copy; [more] edits extra copies. */
    private fun crossed(vararg more: (ContextualDatabase) -> Unit): List<File> {
        val base = file("base")
        base.delete()
        check(base.createNewFile())
        val db = ContextualDatabase()
        db.createData("Test", "Root", null)
        db.kdfEngine = KdfFactory.aesKdf
        db.kdfEngine!!.randomize()
        db.fileUri = Uri.fromFile(base)
        for (name in listOf("A", "B", "C")) {
            val folder = db.createGroup()!!.apply { title = name; lastModificationTime = time(1) }
            db.addGroupTo(folder, db.rootGroup!!)
            if (name != "C") db.addEntryTo(db.createEntry()!!.apply {
                title = "In$name"; password = fake(); lastModificationTime = time(1)
            }, folder)
        }
        save(db, true)
        db.clearAndClose()
        fun move(d: ContextualDatabase, what: String, into: String, at: Long) {
            d.moveGroupTo(group(d, what)!!, group(d, into)!!)
            group(d, what)!!.lastModificationTime = time(at)
        }
        val changes = listOf<(ContextualDatabase) -> Unit>(
            { move(it, "A", "B", 5) }, { move(it, "B", "A", 6) }) + more
        return changes.mapIndexed { i, change -> file("crossed$i").also { edit(it, null, change) } }
    }

    private fun tree(g: Group): String = g.title + "[" +
        (g.getChildEntries().map { it.title }.sorted() + g.getChildGroups().map(::tree).sorted()).joinToString() + "]"

    /** Writes with [decide], or returns the refusal. Sources must stay as they were either way. */
    private fun attempt(files: List<File>, decide: (Comparison) -> Unit): Pair<String?, String?> {
        val originals = files.map { it.readBytes() }
        val current = open(files[0])
        val copies = files.map { context.readCopy(current, Uri.fromFile(it), null) }
        val comparison = Comparison(copies.map { it.database })
        decide(comparison)
        check(comparison.undecided() == 0)
        val out = file("out-crossed")
        out.delete()
        check(out.createNewFile())
        val result = runCatching { context.writeCompared(current, copies, comparison, Uri.fromFile(out)) }
        val problem = comparison.problem()
        copies.forEach { it.close() }
        current.clearAndClose()
        files.forEachIndexed { i, f -> check(f.readBytes().contentEquals(originals[i])) }
        if (result.isFailure) {
            check(out.length() == 0L)
            check(result.exceptionOrNull()?.message == problem) { "${result.exceptionOrNull()}" }
            return null to problem
        }
        val db = open(out)
        val written = tree(db.rootGroup!!)
        db.clearAndClose()
        check(problem == null)
        return written to null
    }

    private fun position(comparison: Comparison, folder: String, copy: Int) =
        pick(comparison.items.single { it.title == "Cartella $folder" }, "parent", copy)

    private fun all(comparison: Comparison, copy: Int) = comparison.items.forEach { item ->
        item.rows.forEach { row ->
            row.picked = row.options.indexOfFirst { copy in it.copies }.coerceAtLeast(0)
        }
    }

    @Test(timeout = 60000) fun foldersInsideEachOther() {
        val files = crossed()
        val message = attempt(files) { all(it, 0); position(it, "B", 1) }.second!!
        check("Scelte incompatibili" in message && "«A» e «B»" in message) { message }
        // Each consistent composition saves a whole tree.
        check(attempt(files) { all(it, 0) }.first!!.endsWith("B[InB, A[InA]], C[]]"))
        check(attempt(files) { all(it, 1) }.first!!.endsWith("A[InA, B[InB]], C[]]"))
        check(attempt(files) { all(it, 0); position(it, "A", 1) }.first!!
            .let { "A[InA]" in it && "B[InB]" in it })
    }

    @Test(timeout = 60000) fun longerFolderCycle() {
        // A in B, B in C, C in A, each from a different copy.
        val files = crossed({ d -> d.moveGroupTo(group(d, "B")!!, group(d, "C")!!); group(d, "B")!!.lastModificationTime = time(7) },
            { d -> d.moveGroupTo(group(d, "C")!!, group(d, "A")!!); group(d, "C")!!.lastModificationTime = time(8) })
        val message = attempt(files) { all(it, 0); position(it, "B", 2); position(it, "C", 3) }.second!!
        check("«A» e «B» e «C»" in message) { message }
        check(attempt(files) { all(it, 0); position(it, "B", 2) }.first != null)
        check(attempt(files) { all(it, 0) }.first != null)
    }

    /** The hidden position of an excluded folder never blocks the visible choices. */
    @Test(timeout = 60000) fun excludedFolderInACycle() {
        val files = crossed({ d ->
            val a = group(d, "A")!!
            a.getChildEntries().forEach { d.deleteEntry(it); d.removeEntryFrom(it, a) }
            d.deleteGroup(a)
            d.removeGroupFrom(a, d.rootGroup!!)
        })
        for (choice in 0..1) for (inside in listOf(true, false)) for (entries in listOf(KEEP, DROP)) {
            val written = attempt(files) { c ->
                all(c, choice)
                val a = c.items.single { it.title == "Cartella A" }
                a.row(PRESENCE)!!.picked = DROP
                a.rows.filter { it.key != PRESENCE }.forEach { it.picked = null }
                position(c, "B", if (inside) 1 else 0)
                c.items.single { it.title == "InA" }.row(PRESENCE)!!.picked = entries
            }.first!!
            // Kept while it holds something, gone once empty; B stays where it was chosen.
            val expected = when {
                inside && entries == KEEP -> "A[InA, B[InB]]"
                inside -> "A[B[InB]]"
                entries == KEEP -> "B[InB, A[InA]]"
                else -> "B[InB]"
            }
            check(expected in written && (inside || entries == KEEP || "A[" !in written)) { written }
        }
    }

    /** Entries with the same name in different folders, three copies, one without an entry. */
    private fun homonyms(): List<File> {
        val base = file("base")
        base.delete()
        check(base.createNewFile())
        val db = ContextualDatabase()
        db.createData("Test", "Root", null)
        db.kdfEngine = KdfFactory.aesKdf
        db.kdfEngine!!.randomize()
        db.fileUri = Uri.fromFile(base)
        for (name in listOf("Lavoro", "Casa")) {
            val folder = db.createGroup()!!.apply { title = name; lastModificationTime = time(1) }
            db.addGroupTo(folder, db.rootGroup!!)
            val entry = db.createEntry()!!.apply {
                title = "Posta"; username = "utente-$name"; password = fake(); notes = ""
                lastModificationTime = time(1)
            }
            db.addEntryTo(entry, folder)
            // Otherwise the real clock puts its arrival in the same second as the deletion.
            entry.entryKDBX!!.locationChanged = time(1)
        }
        repeat(2) {
            db.addEntryTo(db.createEntry()!!.apply { title = "Doppia"; lastModificationTime = time(1) },
                db.rootGroup!!)
        }
        save(db, true)
        db.clearAndClose()
        fun posta(d: ContextualDatabase, folder: String) = group(d, folder)!!.getChildEntries().single()
        fun doubles(d: ContextualDatabase, n: Long) = d.rootGroup!!.getChildEntries()
            .filter { it.title == "Doppia" }.forEach { it.notes = "n$n"; it.lastModificationTime = time(n) }
        val copies = (0..2).map { file("same$it") }
        base.copyTo(copies[0], overwrite = true)
        edit(copies[1]) { d ->
            posta(d, "Lavoro").apply {
                addEntryToHistory(Entry(this, false))
                password = "nuova".toCharArray()
                notes = "nota"
                lastModificationTime = time(5)
            }
            doubles(d, 2)
        }
        // A second file with a change and a deletion, to try the screen with two copies.
        edit(file("pair")) { d ->
            posta(d, "Lavoro").apply {
                addEntryToHistory(Entry(this, false))
                password = "nuova".toCharArray()
                notes = "Chiamare il tecnico prima di venerdi"
                lastModificationTime = time(5)
            }
            val casa = posta(d, "Casa")
            d.deleteEntry(casa)
            d.removeEntryFrom(casa, group(d, "Casa")!!)
            doubles(d, 2)
        }
        edit(copies[2]) { d ->
            val casa = posta(d, "Casa")
            d.deleteEntry(casa)
            d.removeEntryFrom(casa, group(d, "Casa")!!)
        }
        return copies
    }

    @Test fun homonymsAreToldApart() {
        val files = homonyms()
        val current = open(files[0])
        val copies = files.map { context.readCopy(current, Uri.fromFile(it), null) }
        val items = Comparison(copies.map { it.database }).items
        val posta = items.filter { it.title == "Posta" }
        check(posta.map { it.places.keys.single() }.toSet() == setOf("Principale / Lavoro", "Principale / Casa"))
        val work = posta.single { "Principale / Lavoro" in it.places }
        val home = posta.single { "Principale / Casa" in it.places }
        check(work.detail == "Nome utente: utente-Lavoro") { work.detail }
        check(home.present == listOf(0, 1) && home.deleted == listOf(2) && home.absent.isEmpty())
        check(home.row(PRESENCE)!!.label == "Questa voce va nel nuovo archivio?")
        // The history proves which password came first; nothing is claimed the other way round.
        val password = work.row("s:Password")!!
        check(password.secret)
        check(password.options.single { 0 in it.copies }.replacedIn == listOf(1))
        check(password.options.single { 1 in it.copies }.replacedIn.isEmpty())
        check(work.row("s:Notes")!!.options.single { 0 in it.copies }.value.state == "(campo vuoto)")
        check(items.filter { it.title == "Doppia" }.map { it.detail }.toSet() ==
            setOf("omonima 1 di 2", "omonima 2 di 2"))
        // Two copies first, then the third: what was chosen stays chosen.
        val two = Comparison(copies.take(2).map { it.database })
        // Even a proven order is only recommended: nothing is chosen for the user.
        two.items.single { "Principale / Lavoro" in it.places }.rows.forEach {
            check(it.picked == null && it.suggestion!!.why == Suggest.Why.HISTORY &&
                1 in it.options[it.suggestion!!.option!!].copies) { it.label }
        }
        check(two.items.all { item -> item.rows.all { it.picked == null } })
        two.items.filter { it.title == "Doppia" }.flatMap { it.rows }.forEach {
            check(it.picked == null && it.suggestion!!.why == Suggest.Why.ENTRY_DATE && 1 in
                it.options[it.suggestion!!.option!!].copies)
        }
        val before = two.items.single { "Principale / Lavoro" in it.places }
        // Against the suggestion on one field: the hand choice must stay.
        before.row("s:Password")!!.choose(before.row("s:Password")!!.options.indexOfFirst { 1 in it.copies })
        before.row("s:Notes")!!.choose(before.row("s:Notes")!!.options.indexOfFirst { 0 in it.copies })
        val three = Comparison(copies.map { it.database })
        three.restore(two.choices())
        val after = three.items.single { "Principale / Lavoro" in it.places }
        fun chosen(key: String) = after.row(key)!!.let { it.options[it.picked!!].copies }
        check(1 in chosen("s:Password") && 0 in chosen("s:Notes"))
        // Deleted after its last change: suggested, never chosen alone.
        val gone = three.items.single { "Principale / Casa" in it.places }.row(PRESENCE)!!
        check(gone.picked == null && gone.suggestion!!.option == DROP)
        copies.forEach { it.close() }
        current.clearAndClose()
    }

    private fun change(from: File, to: File, edit: (ContextualDatabase) -> Unit) {
        from.copyTo(to, overwrite = true)
        val db = open(to)
        edit(db)
        save(db)
        db.clearAndClose()
    }

    private fun active(db: Database, title: String, user: String) = groups(db)
        .filterNot { it.title.startsWith(ASIDE) }.flatMap { it.getChildEntries() }
        .filter { it.title == title && it.username == user }

    /**
     * "Conto"/mario exists under two identities: one has a note, the other a custom field and a file,
     * and their passwords differ. The first one also differs between copies. "Conto"/luigi is another
     * account. The files stay for a manual check of the release.
     */
    private fun accounts(): List<File> {
        val base = file("base")
        base.delete()
        check(base.createNewFile())
        val db = ContextualDatabase()
        db.createData("Test", "Root", null)
        db.kdfEngine = KdfFactory.aesKdf
        db.kdfEngine!!.randomize()
        db.fileUri = Uri.fromFile(base)
        save(db, true)
        db.clearAndClose()
        fun add(d: ContextualDatabase, user: String, secret: String, at: Long, fill: Entry.() -> Unit = {}) =
            d.createEntry()!!.apply {
                title = "Conto"; username = user; password = secret.toCharArray(); notes = ""
                fill()
                lastModificationTime = time(at)
                d.addEntryTo(this, d.rootGroup!!)
            }
        val files = (0..2).map { file("join$it") }
        change(base, files[0]) { d -> add(d, "mario", "vecchia", 2) { notes = "nota-a" } }
        change(files[0], files[1]) { d ->
            entry(d, "Conto")!!.apply {
                addEntryToHistory(Entry(this, false))
                password = "nuova".toCharArray()
                lastModificationTime = time(5)
            }
            add(d, "mario", "seconda", 4) { field(this, "PIN", "1234"); attach(d, this, "carta.bin", "c") }
            add(d, "luigi", "terza", 4)
        }
        // Only the first identity: a newer note, without history.
        change(files[0], files[2]) { d ->
            entry(d, "Conto")!!.apply { notes = "nota-c"; lastModificationTime = time(7) }
        }
        return files
    }

    @Test fun possibleDuplicatesAreJoinedOnlyOnRequest() {
        val files = accounts()
        val before = files.map { it.readBytes() }
        fun untouched() = files.forEachIndexed { i, f -> check(f.readBytes().contentEquals(before[i])) }
        val current = open(files[0])
        val copies = files.map { context.readCopy(current, Uri.fromFile(it), null) }
        fun row(rows: List<Row>, key: String) = rows.single { it.key == key }
        fun take(row: Row, index: Int) = row.options.indexOfFirst { index in it.copies }.also { check(it >= 0) }

        val two = Comparison(copies.take(2).map { it.database })
        val twins = two.duplicates.single()
        check(twins.entries.size == 2 && twins.entries.all { it.user == "mario" } && twins.join == null)
        val password = two.items.flatMap { it.rows }.single { it.key == "s:Password" }
        check(password.picked == null && password.suggestion!!.why == Suggest.Why.HISTORY)
        two.items.mapNotNull { it.row(PRESENCE) }.forEach { it.choose(KEEP) }
        // The fields to join are known only after the choices between copies.
        twins.join = true
        check(two.join(twins) == null)
        password.choose(take(password, 1))
        check(two.undecided() == 1)
        val joined = two.join(twins)!!
        check(joined.rows.map { it.key } == listOf("s:Password"))
        check(joined.filled.mapValues { it.value.second } ==
            mapOf("s:Notes" to 0, "f:PIN" to 1, "a:carta.bin" to 1)) { "${joined.filled}" }
        check(joined.rows[0].picked == null && joined.rows[0].suggestion!!.why == Suggest.Why.ENTRY_DATE)

        val out = file("out-joined")
        fun write(comparison: Comparison, used: Int) = runCatching {
            out.delete()
            check(out.createNewFile())
            context.writeCompared(current, copies.take(used), comparison, Uri.fromFile(out))
        }
        // A missing choice writes nothing.
        check(write(two, 2).isFailure && out.length() == 0L)
        // Taking the confirmation back keeps the two accounts.
        twins.join = null
        write(two, 2).getOrThrow()
        open(out).let { check(active(it, "Conto", "mario").size == 2); it.clearAndClose() }

        twins.join = true
        twins.choose(row(two.join(twins)!!.rows, "s:Password"), take(two.join(twins)!!.rows[0], 1))
        check(two.undecided() == 0)
        // A third copy: what was chosen stays, what is new is asked.
        val three = Comparison(copies.map { it.database })
        three.restore(two.choices())
        val same = three.duplicates.single()
        check(same.join == true)
        check(three.undecided() == 1) { "${three.undecided()}" }
        val notes = three.items.flatMap { it.rows }.single { it.key == "s:Notes" }
        check(notes.picked == null && notes.suggestion!!.why == Suggest.Why.ENTRY_DATE)
        notes.choose(take(notes, 2))
        check(three.undecided() == 0)
        check(three.join(same)!!.rows.single().picked != null)
        write(three, 3).getOrThrow()
        untouched()

        val first = two.duplicates.single().entries[0].id
        val second = two.duplicates.single().entries[1].id
        fun verify(db: ContextualDatabase) {
            val kept = active(db, "Conto", "mario").single()
            check(kept.nodeId.id == first)
            check(String(kept.password) == "seconda" && kept.notes == "nota-c")
            check(value(kept, "PIN") == "1234" && body(db, kept, "carta.bin") == "c")
            check(kept.getHistory().any { String(it.password) == "nuova" && it.notes == "nota-c" })
            check(active(db, "Conto", "luigi").single().let { String(it.password) == "terza" })
            val rejected = aside(db).getChildEntries()
            check(rejected.any { it.title == "Conto · doppione" && String(it.password) == "seconda" })
            check(rejected.any { it.title == "Conto · prima dell’unione" && String(it.password) == "nuova" })
            check(rejected.any { String(it.password) == "vecchia" })
            check(db.databaseKDBX!!.deletedObjects.any { it.uuid == second })
        }
        // Opened again, saved again and opened once more.
        open(out).let { verify(it); save(it); it.clearAndClose() }
        open(out).let { verify(it); it.clearAndClose() }
        untouched()
        copies.forEach { it.close() }
        current.clearAndClose()
    }

    @Test fun differentPassword() {
        val files = fixture(true)
        val locked = file("locked")
        edit(locked, other()) { d -> alpha(d, 9) { notes = "locked" } }
        val bytes = locked.readBytes()
        val current = open(files[0])
        check(runCatching { context.readCopy(current, Uri.fromFile(locked), null) }.isFailure)
        check(runCatching {
            context.readCopy(current, Uri.fromFile(locked), MainCredential("wrong".toCharArray()))
        }.isFailure)
        val copies = listOf(
            context.readCopy(current, Uri.fromFile(files[0]), null),
            context.readCopy(current, Uri.fromFile(locked), MainCredential(other()))
        )
        val comparison = Comparison(copies.map { it.database })
        pick(comparison.items.single { it.title == "Alpha" }, "s:Notes", 1)
        val out = file("out-locked")
        out.delete()
        check(out.createNewFile())
        context.writeCompared(current, copies, comparison, Uri.fromFile(out))
        // The result opens with the password of the archive in use.
        check(entry(open(out), "Alpha")!!.notes == "locked")
        check(locked.readBytes().contentEquals(bytes))
        copies.forEach { it.close() }
    }
}
