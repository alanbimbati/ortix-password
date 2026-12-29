// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import com.kunzisoft.keepass.database.element.Attachment
import com.kunzisoft.keepass.database.element.DateInstant
import com.kunzisoft.keepass.database.element.Database
import com.kunzisoft.keepass.database.element.DeletedObject
import com.kunzisoft.keepass.database.element.database.DatabaseKDBX
import com.kunzisoft.keepass.database.element.entry.EntryKDBX
import com.kunzisoft.keepass.database.element.group.GroupKDBX
import com.kunzisoft.keepass.database.element.security.ProtectedString
import com.kunzisoft.keepass.database.merge.DatabaseKDBXMerger
import com.kunzisoft.keepass.utils.readAllBytes
import java.security.MessageDigest
import java.util.UUID

private const val ABSENT = "\u0000assente"
private const val EMPTY = "(campo vuoto)"
private val NONE = UUID(0L, 0L)
private val STANDARD = linkedMapOf(
    EntryKDBX.STR_TITLE to "Titolo", EntryKDBX.STR_USERNAME to "Nome utente",
    EntryKDBX.STR_PASSWORD to "Password", EntryKDBX.STR_URL to "Indirizzo", EntryKDBX.STR_NOTES to "Note"
)

// Fields that only work together are chosen together.
private fun isPasskey(name: String) = name.startsWith("KPEX_PASSKEY")
private fun isOtp(name: String) = name == "otp" || name.startsWith("TOTP ") ||
    name.startsWith("TimeOtp-") || name.startsWith("HmacOtp-")

/** [state] says that there is nothing to see, so it is never masked. */
internal class Value(val print: String, val show: String, val secret: Boolean = false, val state: String? = null)

/** [replacedIn] lists copies whose history holds this value and that have changed it since. */
internal class Option(val value: Value, val copies: List<Int>, var replacedIn: List<Int> = emptyList())

internal class Row(val key: String, val label: String, val options: List<Option>) {
    /** Only ever set by the user: a suggestion is shown, never applied. */
    var picked: Int? = null
    var suggestion: Suggest.Result? = null

    fun choose(option: Int?) {
        picked = option
    }
    val secret get() = options.any { it.value.secret }
}

internal enum class Kind { ENTRY, GROUP, ARCHIVE }

internal class Item(
    val kind: Kind, val id: UUID, val title: String,
    val present: List<Int>, val deleted: List<Int>, val absent: List<Int>, val rows: List<Row>
) {
    /** Full folder path where the item sits, with the copies that keep it there. */
    var places: Map<String, List<Int>> = emptyMap()
    /** Public fields equal everywhere, or a number, to tell apart items with the same name. */
    var detail = ""
    var trashed: List<Int> = emptyList()
    var modified: Map<Int, Long> = emptyMap()

    fun row(key: String) = rows.firstOrNull { it.key == key }
    val partial get() = present.isNotEmpty() && (deleted.isNotEmpty() || absent.isNotEmpty())
}

/** Entries with different identities that look like the same account. Joined only once confirmed. */
internal class Duplicate(val entries: List<Twin>) {
    /** True joins them into one, false keeps them apart; unanswered keeps them apart too. */
    var join: Boolean? = null
    /** The chosen value of each field in which the joined entries differ. */
    val chosen = HashMap<String, String>()
    val key get() = "DUP/" + entries.joinToString("+") { it.id.toString() }

    fun choose(row: Row, option: Int?) {
        row.picked = option
        if (option == null) chosen.remove(row.key) else chosen[row.key] = row.options[option].value.print
    }
}

/**
 * One entry made of several. In [rows] the options list entries of the duplicate, not copies.
 * [filled] holds what only some of them have: field, its label and who it is taken from.
 */
internal class Joined(val rows: List<Row>, val filled: Map<String, Pair<String, Int>>)

internal class Twin(
    val id: UUID, val title: String, val user: String, val url: String, val path: String,
    val modified: Long, val copies: List<Int>, val password: String
)

internal const val PRESENCE = "presenza"
internal const val KEEP = 0
internal const val DROP = 1

/** Folder of the new archive holding what the choices left out. History limits do not apply to it. */
internal const val ASIDE = "Valori scartati dal confronto"

private fun sha(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

// Length prefixes keep different lists of strings from printing the same.
private fun join(parts: Iterable<String>) = parts.joinToString("") { "${it.length}:$it" }

private fun Database.kdbx(): DatabaseKDBX = checkNotNull(databaseKDBX)

// KDBX keeps whole seconds.
private fun DateInstant.seconds() = toMilliseconds() / 1000 * 1000

private fun DatabaseKDBX.entries() = getEntryIndexes().associateBy { it.nodeId.id }
private fun DatabaseKDBX.groups() = getGroupIndexes().associateBy { it.nodeId.id }

private fun DatabaseKDBX.path(group: GroupKDBX?): String {
    val names = mutableListOf<String>()
    var node = group
    while (node != null && node.parent != null) {
        names.add(0, if (node.nodeId.id == recycleBinUUID) "Cestino" else node.title)
        node = node.parent
    }
    return (listOf("Principale") + names).joinToString(" / ")
}

private fun attachments(db: Database, entry: EntryKDBX): Map<String, Value> =
    entry.getAttachments(db.kdbx().attachmentPool).associate { attachment ->
        val print = attachment.binaryData.getUnGzipInputDataStream(db.binaryCache).fingerprint()
            .joinToString("") { "%02x".format(it) }
        val size = attachment.binaryData.getSize()
        attachment.name to Value(print, "File di $size byte (memorizzati) · impronta ${print.take(8)}")
    }

private fun custom(data: com.kunzisoft.keepass.database.element.CustomData): Value {
    val items = mutableListOf<Pair<String, String>>()
    data.doForEachItems { items.add(it.key to it.value) }
    items.sortBy { it.first }
    return Value(
        join(items.flatMap { listOf(it.first, it.second) }),
        if (items.isEmpty()) "Nessuno" else items.joinToString { it.first } + " · impronta " +
            sha(join(items.map { it.second }).toByteArray()).take(8)
    )
}

private fun icon(standard: Int, customId: UUID) =
    if (customId != NONE) Value("c$customId", "Icona personalizzata ${customId.toString().take(8)}")
    else Value("s$standard", "Icona standard $standard")

private fun expiry(expires: Boolean, time: DateInstant) =
    if (expires) Value(time.toMilliseconds().toString(), "Scade il $time") else Value("mai", "Non scade")

private fun text(value: String, secret: Boolean = false) =
    if (value.isEmpty()) Value(value, EMPTY, secret, EMPTY) else Value(value, value, secret)

/** Everything of one entry version that can differ, without timestamps and location. */
private fun content(db: Database, entry: EntryKDBX): LinkedHashMap<String, Pair<String, Value>> {
    val out = LinkedHashMap<String, Pair<String, Value>>()
    val fields = entry.getFields().associate { it.name to it.protectedValue }
    for ((name, label) in STANDARD) {
        out["s:$name"] = label to text(
            fields[name]?.let { String(it.charArrayValue) }.orEmpty(),
            name == EntryKDBX.STR_PASSWORD || fields[name]?.isProtected == true
        )
    }
    fun together(key: String, label: String, match: (String) -> Boolean) {
        val names = fields.keys.filter(match).sorted()
        if (names.isEmpty()) return
        val values = names.map { String(fields.getValue(it).charArrayValue) }
        out[key] = label to Value(
            join(names.zip(values).flatMap { listOf(it.first, it.second) }),
            names.indices.joinToString("\n") { "${names[it]}: ${values[it]}" }, true
        )
    }
    together("passkey", "Passkey", ::isPasskey)
    together("otp", "Codice temporaneo (OTP)", ::isOtp)
    for ((name, value) in fields.toSortedMap()) {
        if (name in STANDARD || isPasskey(name) || isOtp(name)) continue
        out["f:$name"] = "Campo $name" to text(String(value.charArrayValue), value.isProtected)
    }
    for ((name, value) in attachments(db, entry).toSortedMap()) out["a:$name"] = "Allegato $name" to value
    val tags = entry.tags.toString().split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.sorted()
    out["tags"] = "Etichette" to Value(join(tags), tags.joinToString().ifEmpty { "Nessuna" })
    out["icon"] = "Icona" to icon(entry.icon.standard.id, entry.icon.custom.uuid)
    out["expiry"] = "Scadenza" to expiry(entry.expires, entry.expiryTime)
    out["colors"] = "Colori" to Value(
        join(listOf(entry.foregroundColor, entry.backgroundColor)),
        "Testo ${entry.foregroundColor.ifEmpty { "predefinito" }}, sfondo ${entry.backgroundColor.ifEmpty { "predefinito" }}"
    )
    out["url"] = "Indirizzo alternativo" to text(entry.overrideURL)
    val pairs = mutableListOf<String>()
    entry.autoType.doForEachAutoTypeItem { window, sequence -> pairs.add("$window → $sequence") }
    pairs.sort()
    out["autotype"] = "Digitazione automatica" to Value(
        join(listOf(entry.autoType.enabled.toString(), entry.autoType.obfuscationOptions.toString(),
            entry.autoType.defaultSequence) + pairs),
        (if (entry.autoType.enabled) "Attiva" else "Spenta") +
            (" " + entry.autoType.defaultSequence + " " + pairs.joinToString()).trimEnd() +
            " · opzioni ${entry.autoType.obfuscationOptions}"
    )
    out["custom"] = "Dati di altre app" to custom(entry.customData)
    out["quality"] = "Controllo qualità password" to
        Value(entry.qualityCheck.toString(), if (entry.qualityCheck) "Attivo" else "Spento")
    out["extra"] = "Testo aggiuntivo" to text(entry.additional)
    return out
}

private fun contentPrint(db: Database, entry: EntryKDBX) =
    join(content(db, entry).flatMap { listOf(it.key, it.value.second.print) })

private fun group(db: Database, group: GroupKDBX): LinkedHashMap<String, Pair<String, Value>> {
    val data = db.kdbx()
    val tags = group.tags.toString()
    return linkedMapOf(
        "title" to ("Nome cartella" to text(group.title)),
        "notes" to ("Note cartella" to text(group.notes)),
        "icon" to ("Icona" to icon(group.icon.standard.id, group.icon.custom.uuid)),
        "expiry" to ("Scadenza" to expiry(group.expires, group.expiryTime)),
        "tags" to ("Etichette" to text(tags)),
        "search" to ("Ricerca e digitazione" to Value(
            join(listOf("${group.enableSearching}", "${group.enableAutoType}", group.defaultAutoTypeSequence)),
            "Ricerca ${yes(group.enableSearching)}, digitazione ${yes(group.enableAutoType)} ${group.defaultAutoTypeSequence}"
        )),
        "custom" to ("Dati di altre app" to custom(group.customData)),
        "parent" to ("Posizione" to Value("${group.parent?.nodeId?.id}", data.path(group.parent)))
    )
}

private fun yes(value: Boolean?) = when (value) { true -> "sì"; false -> "no"; null -> "ereditata" }

private fun rows(versions: Map<Int, Map<String, Pair<String, Value>>>): List<Row> {
    val keys = LinkedHashSet<String>()
    versions.values.forEach { keys.addAll(it.keys) }
    return keys.mapNotNull { key ->
        val label = versions.values.firstNotNullOf { it[key]?.first }
        val values = versions.map { (copy, map) ->
            val missing = if (key.startsWith("a:")) "(allegato non presente)" else "(campo non presente)"
            copy to (map[key]?.second ?: Value(ABSENT, missing, state = missing))
        }
        val options = values.groupBy { it.second.print }.values.map { same ->
            val first = same.first().second
            Option(Value(first.print, first.show, same.any { it.second.secret }, first.state), same.map { it.first })
        }
        if (options.size > 1) Row(key, label, options) else null
    }
}

private fun presence(what: String) = Row(PRESENCE, "$what va nel nuovo archivio?", listOf(
    Option(Value("tieni", "Conserva"), emptyList()),
    Option(Value("togli", "Non includere"), emptyList())
))

/**
 * Read only comparison of copies of the same archive. Index 0 is the archive in use.
 * Sources are never written; [build] fills a separate, freshly read database.
 */
internal class Comparison(private val sources: List<Database>) {

    val items: List<Item>
    val duplicates: List<Duplicate>
    private val entries = sources.map { it.kdbx().entries() }
    /** Everything comparable of each entry, by copy. */
    private val contents = HashMap<UUID, Map<Int, Map<String, Pair<String, Value>>>>()
    var identicalEntries = 0
        private set

    init {
        require(sources.size > 1)
        val root = checkNotNull(sources[0].kdbx().rootGroup).nodeId
        require(sources.all { it.kdbx().rootGroup?.nodeId == root }) { "Archivi di origine diversa" }
        val groups = sources.map { it.kdbx().groups() }
        val deleted = sources.map { db -> db.kdbx().deletedObjects.map { it.uuid }.toSet() }
        val found = mutableListOf<Item>()

        val archive = sources.indices.associateWith { i ->
            val db = sources[i].kdbx()
            linkedMapOf(
                "name" to ("Nome archivio" to text(db.name)),
                "description" to ("Descrizione" to text(db.description)),
                "user" to ("Utente predefinito" to text(db.defaultUserName))
            )
        }
        rows(archive).takeIf { it.isNotEmpty() }?.let {
            found.add(Item(Kind.ARCHIVE, NONE, "Impostazioni dell’archivio", sources.indices.toList(),
                emptyList(), emptyList(), it))
            for (row in it) suggest(row) { copy ->
                val db = sources[copy].kdbx()
                val date = when (row.key) {
                    "name" -> db.nameChanged
                    "description" -> db.descriptionChanged
                    else -> db.defaultUserNameChanged
                }.seconds()
                Suggest.Evidence(date, date)
            }
        }

        for (id in groups.flatMap { it.keys }.distinct()) {
            val present = sources.indices.filter { id in groups[it] }
            val gone = sources.indices.filter { it !in present && id in deleted[it] }
            val absent = sources.indices.filter { it !in present && it !in gone }
            val changes = rows(present.associateWith { group(sources[it], groups[it].getValue(id)) })
            val all = if (gone.isEmpty()) changes else listOf(presence("Questa cartella")) + changes
            if (all.isNotEmpty()) found.add(Item(Kind.GROUP, id,
                "Cartella " + groups[present[0]].getValue(id).title, present, gone, absent, all).also { item ->
                item.places = present.groupBy { sources[it].kdbx().path(groups[it].getValue(id).parent) }
                item.trashed = present.filter { trashed(it, groups[it].getValue(id).parent) }
                for (row in item.rows) if (row.key != PRESENCE) suggest(row) { copy ->
                    val node = groups[copy].getValue(id)
                    val moved = node.locationChanged.seconds().takeIf { row.key == "parent" }
                    Suggest.Evidence(moved, moved ?: node.lastModificationTime.seconds())
                }
                presenceSuggestion(item, id, present.maxOf { groups[it].getValue(id).lastModificationTime.seconds() })
            })
        }

        for (id in entries.flatMap { it.keys }.distinct()) {
            val present = sources.indices.filter { id in entries[it] }
            val gone = sources.indices.filter { it !in present && id in deleted[it] }
            val absent = sources.indices.filter { it !in present && it !in gone }
            val versions = present.associateWith { i ->
                val entry = entries[i].getValue(id)
                content(sources[i], entry).apply {
                    put("group", "Cartella in cui sta" to Value("${entry.parent?.nodeId?.id}",
                        sources[i].kdbx().path(entry.parent)))
                }
            }
            contents[id] = versions
            val changes = rows(versions)
            val all = if (present.size == sources.size) changes else listOf(presence("Questa voce")) + changes
            if (all.isEmpty()) identicalEntries++
            else found.add(Item(Kind.ENTRY, id, entries[present[0]].getValue(id).title.ifEmpty { "(senza titolo)" },
                present, gone, absent, all).also { item ->
                val current = present.associateWith { entries[it].getValue(id) }
                item.places = present.groupBy { sources[it].kdbx().path(current.getValue(it).parent) }
                item.trashed = present.filter { trashed(it, current.getValue(it).parent) }
                item.modified = current.mapValues { it.value.lastModificationTime.toMilliseconds() }
                item.detail = detail(current.values)
                replaced(item, current)
                presenceSuggestion(item, id, current.values.maxOf {
                    maxOf(it.lastModificationTime.seconds(), it.locationChanged.seconds())
                })
            })
        }
        // Still the same heading: number them, so that no two look alike.
        found.groupBy { listOf(it.kind.name, it.title, it.detail) + it.places.keys }.values
            .filter { it.size > 1 }.forEach { same ->
                same.forEachIndexed { index, item ->
                    val number = "omonima ${index + 1} di ${same.size}"
                    item.detail = if (item.detail.isEmpty()) number else "${item.detail} · $number"
                }
            }
        items = found
        duplicates = duplicates()
    }

    private fun suggest(row: Row, evidence: (Int) -> Suggest.Evidence) {
        row.suggestion = Suggest.of(row.options.map { option ->
            val held = option.copies.map(evidence)
            val exact = held.mapNotNull { it.exact }.maxOrNull()
            Suggest.Evidence(exact, held.maxOf { it.bound }, held.flatMap { it.past }.toSet())
        })
    }

    /** A deletion against a later or earlier edit. Highlighted only, never chosen for the user. */
    private fun presenceSuggestion(item: Item, id: UUID, edited: Long) {
        val row = item.row(PRESENCE) ?: return
        val removed = item.deleted.maxOfOrNull { copy ->
            sources[copy].kdbx().deletedObjects.filter { it.uuid == id }.maxOf { it.deletionTime.seconds() }
        }
        // Without a trace there is nothing to compare.
        row.suggestion = if (removed == null || item.absent.isNotEmpty()) Suggest.Result(null, Suggest.Why.NO_DATA)
        else Suggest.deletion(edited, removed)
    }

    /**
     * Same title and same user name and address, with at least one of the two filled in.
     * A title alone proves nothing. The recycle bin and earlier rejected values are left out.
     */
    private fun duplicates(): List<Duplicate> {
        val twins = entries.flatMap { it.keys }.distinct().mapNotNull { id ->
            val copies = sources.indices.filter { id in entries[it] }
            val newest = copies.maxBy { entries[it].getValue(id).lastModificationTime.seconds() }
            val entry = entries[newest].getValue(id)
            if (copies.any { trashed(it, entries[it].getValue(id).parent) || rejectedBefore(entries[it].getValue(id)) })
                return@mapNotNull null
            fun field(name: String) = entry.getFields().firstOrNull { it.name == name }?.protectedValue
            fun plain(name: String) = field(name)?.let { String(it.charArrayValue) }.orEmpty()
            fun visible(name: String) =
                if (field(name)?.isProtected == true) "" else plain(name)
            val key = listOf(EntryKDBX.STR_TITLE, EntryKDBX.STR_USERNAME, EntryKDBX.STR_URL)
                .map { plain(it).trim().lowercase() }
            if (key[0].isEmpty() || (key[1].isEmpty() && key[2].isEmpty())) return@mapNotNull null
            key to Twin(id, plain(EntryKDBX.STR_TITLE), visible(EntryKDBX.STR_USERNAME),
                visible(EntryKDBX.STR_URL), sources[newest].kdbx().path(entry.parent),
                entry.lastModificationTime.seconds(), copies, plain(EntryKDBX.STR_PASSWORD))
        }
        return twins.groupBy({ it.first }, { it.second }).values.filter { it.size > 1 }.map(::Duplicate)
    }

    private fun rejectedBefore(entry: EntryKDBX): Boolean {
        var node = entry.parent
        while (node != null) {
            if (node.title.startsWith(ASIDE)) return true
            node = node.parent
        }
        return false
    }

    /** Entries of a possible duplicate that the presence choices leave in the result. */
    fun alive(duplicate: Duplicate): List<Int> = duplicate.entries.indices.filter { index ->
        val id = duplicate.entries[index].id
        items.none { it.kind == Kind.ENTRY && it.id == id && it.row(PRESENCE)?.picked == DROP }
    }

    /** True when the user asked to join them and more than one is still to be written. */
    fun joins(duplicate: Duplicate) = duplicate.join == true && alive(duplicate).size > 1

    /** The version the other choices start from. */
    private fun newest(id: UUID): Int = sources.indices.filter { id in entries[it] }
        .maxBy { entries[it].getValue(id).lastModificationTime.toMilliseconds() }

    /** The entry as the choices between copies leave it; null while one of them is missing. */
    private fun resolved(id: UUID): Map<String, Pair<String, Value>>? {
        val versions = contents.getValue(id)
        val item = items.firstOrNull { it.kind == Kind.ENTRY && it.id == id }
        val out = LinkedHashMap(versions.getValue(newest(id)))
        for (row in item?.rows.orEmpty()) {
            val picked = row.picked ?: return null
            if (row.key == PRESENCE) continue
            val value = versions.getValue(row.options[picked].copies.first())[row.key]
            if (value == null) out.remove(row.key) else out[row.key] = value
        }
        return out
    }

    /** What joining gives: null until the choices between copies of these entries are all made. */
    fun join(duplicate: Duplicate): Joined? {
        val alive = alive(duplicate)
        val versions = alive.associateWith { resolved(duplicate.entries[it].id) ?: return null }
        // A field as a new entry has it holds nothing to lose.
        val blank = content(sources[0], EntryKDBX())
        val rows = mutableListOf<Row>()
        val filled = LinkedHashMap<String, Pair<String, Int>>()
        for (key in versions.values.flatMap { it.keys }.distinct()) {
            val held = alive.mapNotNull { index ->
                versions.getValue(index)[key]
                    ?.takeUnless { it.second.state != null || it.second.print == blank[key]?.second?.print }
                    ?.let { index to it }
            }
            if (held.isEmpty()) continue
            val label = held.first().second.first
            val options = held.groupBy { it.second.second.print }.values.map { same ->
                val first = same.first().second.second
                Option(Value(first.print, first.show, same.any { it.second.second.secret }), same.map { it.first })
            }
            if (options.size == 1) {
                if (held.size < alive.size) filled[key] = label to held.first().first
                continue
            }
            val row = Row(key, label, options)
            row.picked = options.indexOfFirst { it.value.print == duplicate.chosen[key] }.takeIf { it >= 0 }
            // Separate identities share no history: only the dates of the entries holding the value.
            row.suggestion = Suggest.of(options.map { option ->
                Suggest.Evidence(null, option.copies.maxOf { index ->
                    val id = duplicate.entries[index].id
                    contents.getValue(id).filterValues { it[key]?.second?.print == option.value.print }.keys
                        .maxOf { entries[it].getValue(id).lastModificationTime.seconds() }
                })
            })
            rows.add(row)
        }
        return Joined(rows, filled)
    }

    private fun trashed(copy: Int, from: GroupKDBX?): Boolean {
        val bin = sources[copy].kdbx().recycleBinUUID
        var node = from
        while (node != null) {
            if (node.nodeId.id == bin) return true
            node = node.parent
        }
        return false
    }

    /** User name and address, only when not protected and equal in every copy that has the entry. */
    private fun detail(versions: Collection<EntryKDBX>): String =
        listOf(EntryKDBX.STR_USERNAME, EntryKDBX.STR_URL).mapNotNull { name ->
            val values = versions.map { entry ->
                entry.getFields().firstOrNull { it.name == name }?.protectedValue
                    ?.takeUnless { it.isProtected }?.let { String(it.charArrayValue) }.orEmpty()
            }.distinct()
            values.singleOrNull()?.takeIf { it.isNotEmpty() }
                ?.let { "${STANDARD[name]}: ${if (it.length > 60) it.take(60) + "…" else it}" }
        }.joinToString(" · ")

    /** Marks a value as the earlier one only when a history proves it, and only in one direction. */
    private fun replaced(item: Item, current: Map<Int, EntryKDBX>) {
        val past = current.mapValues { (copy, entry) ->
            entry.getHistory().map { content(sources[copy], it) }
        }
        for (row in item.rows) {
            if (row.key == PRESENCE) continue
            if (row.key == "group") {
                // A move has its own date.
                suggest(row) { copy ->
                    val moved = current.getValue(copy).locationChanged.seconds()
                    Suggest.Evidence(moved, moved)
                }
                continue
            }
            fun print(version: Map<String, Pair<String, Value>>) = version[row.key]?.second?.print ?: ABSENT
            fun held(copy: Int, option: Option) = past.getValue(copy).any { print(it) == option.value.print }
            for (option in row.options) {
                option.replacedIn = row.options.filter { it !== option }.flatMap { other ->
                    other.copies.filter { held(it, option) && option.copies.none { mine -> held(mine, other) } }
                }.sorted()
            }
            suggest(row) { copy ->
                val entry = current.getValue(copy)
                val own = row.options.indexOfFirst { copy in it.copies }
                val versions = (entry.getHistory().indices.map {
                    entry.getHistory()[it].lastModificationTime.seconds() to print(past.getValue(copy)[it])
                }.sortedBy { it.first } + (entry.lastModificationTime.seconds() to row.options[own].value.print))
                Suggest.Evidence(Suggest.since(versions), entry.lastModificationTime.seconds(),
                    row.options.indices.filter { it != own && held(copy, row.options[it]) }.toSet())
            }
        }
    }

    fun undecided() = items.sumOf { item ->
        if (item.row(PRESENCE)?.picked == DROP) 0 else item.rows.count { it.picked == null }
    } + duplicates.filter(::joins).sumOf { duplicate ->
        join(duplicate)?.rows?.count { it.picked == null } ?: 0
    }

    /** Explicit bulk choice for entries that some copies never had. Deleted ones are excluded. */
    fun keepNewEntries() {
        newEntries().forEach { it.choose(KEEP) }
    }

    /** Undecided presence of entries that no copy deleted. */
    fun newEntries(): List<Row> = items.filter { it.kind == Kind.ENTRY && it.deleted.isEmpty() }
        .mapNotNull { it.row(PRESENCE)?.takeIf { row -> row.picked == null } }

    /** The choices made so far, by what was chosen, so that they survive a change of copies. */
    fun choices(): Map<String, String> = items.flatMap { item ->
        item.rows.mapNotNull { row ->
            row.picked?.let { "${item.kind}/${item.id}/${row.key}" to row.options[it].value.print }
        }
    }.toMap() + duplicates.flatMap { duplicate ->
        listOfNotNull(duplicate.join?.let { duplicate.key to "$it" }) +
            duplicate.chosen.map { "${duplicate.key}/${it.key}" to it.value }
    }

    /** Every choice this comparison can hold, made or not. */
    fun keys(): Set<String> = items.flatMap { item -> item.rows.map { "${item.kind}/${item.id}/${it.key}" } }
        .toSet() + duplicates.flatMap { duplicate ->
        val fields = duplicate.entries.flatMap { contents.getValue(it.id).values.flatMap { map -> map.keys } }
        listOf(duplicate.key) + fields.distinct().map { "${duplicate.key}/$it" }
    }

    /** Rows whose chosen value is no longer offered, and new rows, stay undecided. */
    fun restore(choices: Map<String, String>) {
        for (item in items) for (row in item.rows) {
            val print = choices["${item.kind}/${item.id}/${row.key}"] ?: continue
            row.options.indexOfFirst { it.value.print == print }.takeIf { it >= 0 }?.let(row::choose)
        }
        for (duplicate in duplicates) {
            choices[duplicate.key]?.let { duplicate.join = it.toBoolean() }
            val prefix = duplicate.key + "/"
            choices.filterKeys { it.startsWith(prefix) }.forEach { duplicate.chosen[it.key.removePrefix(prefix)] = it.value }
        }
    }

    private fun side(copy: Int) = Labels.side(copy, sources.size).replaceFirstChar { it.lowercase() }

    // Rows of an excluded folder are hidden and may have no choice: the first copy then applies.
    private fun chosenCopy(item: Item, key: String): Int? =
        item.row(key)?.let { row -> row.picked?.let { row.options[it].copies.first() } }

    /**
     * Writes the decisions into [target], a fresh reading of copy 0.
     * Returns notes about saved alternatives and folders that had to be kept.
     */
    fun build(target: Database): List<String> {
        check(undecided() == 0) { "Mancano delle scelte" }
        problem()?.let { error(it) }
        val result = target.kdbx()
        val tombstones = HashMap<UUID, DeletedObject>()
        for (source in sources) for (gone in source.kdbx().deletedObjects) {
            val old = tombstones[gone.uuid]
            if (old == null || old.deletionTime.isBefore(gone.deletionTime)) tombstones[gone.uuid] = gone
        }
        union(result)
        val notes = mutableListOf<String>()
        val byId = items.associateBy { it.kind to it.id }
        buildGroups(result, byId)
        var folder: GroupKDBX? = null
        var saved = 0
        fun aside(entry: EntryKDBX) {
            val into = folder ?: result.createGroup().also {
                it.nodeId = result.newGroupId()
                it.title = "$ASIDE · ${DateInstant()}"
                it.notes = "Versioni non scelte nel confronto. Contengono anche vecchie password: " +
                    "controllale e cancella la cartella quando non serve più."
                // Keeps these out of search and autofill.
                it.enableSearching = false
                it.enableAutoType = false
                result.addGroupTo(it, result.rootGroup)
                folder = it
            }
            entry.nodeId = result.newEntryId()
            result.addEntryTo(entry, into)
            saved++
        }
        buildEntries(target, result, byId, tombstones, ::aside)

        for (duplicate in duplicates.filter(::joins)) joinEntries(target, result, duplicate, ::aside)
            .forEach { tombstones[it] = DeletedObject(it) }

        byId[Kind.ARCHIVE to NONE]?.let { item ->
            chosenCopy(item, "name")?.let { result.name = sources[it].kdbx().name; result.nameChanged = DateInstant() }
            chosenCopy(item, "description")?.let {
                result.description = sources[it].kdbx().description; result.descriptionChanged = DateInstant()
            }
            chosenCopy(item, "user")?.let {
                result.defaultUserName = sources[it].kdbx().defaultUserName
                result.defaultUserNameChanged = DateInstant()
            }
        }

        // Folders are removed only when nothing is left inside, deepest first.
        val drop = items.filter { it.kind == Kind.GROUP && it.row(PRESENCE)?.picked == DROP }.toMutableList()
        var removed = true
        while (removed) {
            removed = false
            for (item in drop.toList()) {
                val node = result.getGroupById(item.id) ?: continue
                if (node.getChildEntries().isEmpty() && node.getChildGroups().isEmpty()) {
                    result.removeGroupFrom(node, node.parent)
                    tombstones[item.id] = DeletedObject(item.id)
                    drop.remove(item)
                    removed = true
                }
            }
        }
        drop.forEach {
            notes.add("${it.title}: conservata in «${result.path(result.getGroupById(it.id)?.parent)}» " +
                "perché contiene ancora qualcosa. Dove non avevi scelto vale ${side(it.present.first())}.")
        }
        // Folder and archive values have no history at all.
        for (item in items) {
            if (item.kind == Kind.ENTRY || (item.kind == Kind.GROUP && result.getGroupById(item.id) == null)) continue
            rejected(result, item)?.let(::aside)
        }
        if (saved > 0) notes.add("Versioni scartate salvate nella cartella «${folder?.title}»: $saved.")

        val alive = HashSet<UUID>()
        alive.addAll(result.entries().keys)
        alive.addAll(result.groups().keys)
        result.iconsManager.doForEachCustomIcon { icon, _ -> alive.add(icon.uuid) }
        result.deletedObjects.clear()
        result.deletedObjects.addAll(tombstones.values.filter { it.uuid !in alive })
        result.removeUnlinkedAttachments(true)
        return notes
    }

    /** A second object with the current values of an entry of [result], without its history. */
    private fun own(result: DatabaseKDBX, entry: EntryKDBX) = EntryKDBX().also { new ->
        new.updateWith(entry, copyHistory = false, updateParents = false)
        new.removeAttachments()
        entry.getAttachments(result.attachmentPool).forEach { new.putAttachment(it, result.attachmentPool) }
    }

    /**
     * Makes the first entry of the duplicate hold the chosen and the complementary values. The
     * others, and the first as it was, go with the rejected values. Returns the identities removed.
     */
    private fun joinEntries(target: Database, result: DatabaseKDBX, duplicate: Duplicate, aside: (EntryKDBX) -> Unit): List<UUID> {
        val joined = checkNotNull(join(duplicate))
        val alive = alive(duplicate)
        val found = alive.associateWith { checkNotNull(result.getEntryById(duplicate.entries[it].id)) }
        val first = found.getValue(alive.first())
        val before = own(result, first)
        val from = joined.filled.mapValues { it.value.second } +
            joined.rows.associate { it.key to it.options[checkNotNull(it.picked)].copies.first() }
        var folder = first.parent
        for ((key, index) in from) {
            if (index == alive.first()) continue
            val chosen = found.getValue(index)
            if (key == "group") folder = chosen.parent
            else apply(key, first, chosen, chosen.getAttachments(result.attachmentPool), result) { it }
        }
        if (contentPrint(target, first) != contentPrint(target, before)) {
            aside(own(result, before).also { it.title = "${it.title} · prima dell’unione" })
            first.addEntryToHistory(before)
        }
        first.lastModificationTime = DateInstant()
        if (folder !== first.parent) {
            result.removeEntryFrom(first, first.parent)
            result.addEntryTo(first, checkNotNull(folder))
        }
        return found.values.drop(1).map { entry ->
            val id = entry.nodeId.id
            result.removeEntryFrom(entry, entry.parent)
            entry.title = "${entry.title} · doppione"
            aside(entry)
            id
        }
    }

    /** One readable entry with the folder or archive values that were not used. */
    private fun rejected(result: DatabaseKDBX, item: Item): EntryKDBX? {
        val fields = LinkedHashMap<String, String>()
        for (row in item.rows) {
            // A position is not a value to recover.
            if (row.key == PRESENCE || row.key == "parent") continue
            val used = row.picked ?: row.options.indexOfFirst { item.present.first() in it.copies }
            row.options.forEachIndexed { index, option ->
                if (index == used) return@forEachIndexed
                var value = option.value.show
                if (row.key == "custom" && item.kind == Kind.GROUP) {
                    val lines = mutableListOf<String>()
                    sources[option.copies.first()].kdbx().groups().getValue(item.id).customData
                        .doForEachItems { lines.add("${it.key} = ${it.value}") }
                    value = lines.sorted().joinToString("\n").ifEmpty { value }
                }
                fields["${row.label} (${option.copies.joinToString { side(it) }})"] = value
            }
        }
        if (fields.isEmpty()) return null
        return result.createEntry().also { entry ->
            entry.title = "${item.title} · valori scartati"
            fields.forEach { (name, value) -> entry.putField(name, ProtectedString(false, value)) }
        }
    }

    /** Upstream merger for folders, icons and data, with deletions and settings held back. */
    private fun union(result: DatabaseKDBX) {
        result.deletedObjects.clear()
        for (source in sources.drop(1)) {
            val other = source.kdbx()
            val saved = other.deletedObjects.toList()
            val times = listOf(other.nameChanged, other.descriptionChanged, other.defaultUserNameChanged,
                other.keyLastChanged, other.settingsChanged, other.entryTemplatesGroupChanged)
            // Equal times make the merger leave these values as they are in copy 0.
            other.nameChanged = result.nameChanged
            other.descriptionChanged = result.descriptionChanged
            other.defaultUserNameChanged = result.defaultUserNameChanged
            other.keyLastChanged = result.keyLastChanged
            other.settingsChanged = result.settingsChanged
            other.deletedObjects.clear()
            try {
                DatabaseKDBXMerger(result).merge(other)
            } finally {
                other.deletedObjects.addAll(saved)
                other.nameChanged = times[0]
                other.descriptionChanged = times[1]
                other.defaultUserNameChanged = times[2]
                other.keyLastChanged = times[3]
                other.settingsChanged = times[4]
            }
        }
    }

    /** Where every folder goes with the current choices, or why they cannot all hold. */
    private class Positions(val parents: Map<UUID, UUID>, val problem: String?)

    private fun positions(): Positions {
        val groups = sources.map { it.kdbx().groups() }
        val root = checkNotNull(sources[0].kdbx().rootGroup).nodeId.id
        val byId = items.filter { it.kind == Kind.GROUP }.associateBy { it.id }
        val versions = groups.flatMap { it.keys }.distinct().filter { it != root }
            .associateWith { id -> groups.mapNotNull { it[id] } }
        fun parentOf(group: GroupKDBX) = checkNotNull(group.parent).nodeId.id
        fun picked(id: UUID) = byId[id]?.let { chosenCopy(it, "parent") }?.let { parentOf(groups[it].getValue(id)) }
        val excluded = versions.keys.filter { byId[it]?.row(PRESENCE)?.picked == DROP }.toSet()
        val parents = HashMap<UUID, UUID>()
        for (id in versions.keys - excluded) {
            parents[id] = picked(id) ?: parentOf(versions.getValue(id).first())
        }
        // The position of an excluded folder is hidden: it must never contradict the visible choices.
        for (id in excluded) {
            val candidates = listOfNotNull(picked(id)) + versions.getValue(id).map(::parentOf) + root
            parents[id] = candidates.first { candidate ->
                val seen = HashSet<UUID>()
                var node: UUID? = candidate
                while (node != null && node != id && seen.add(node)) node = parents[node]
                node != id
            }
        }
        for (start in parents.keys) {
            val walked = mutableListOf<UUID>()
            var node: UUID? = start
            while (node != null && node !in walked) {
                walked.add(node)
                node = parents[node]
            }
            if (node != null) {
                val names = walked.drop(walked.indexOf(node))
                    .map { "«${versions.getValue(it).first().title}»" }.sorted()
                return Positions(parents, "Scelte incompatibili: le cartelle ${names.joinToString(" e ")} " +
                    "finirebbero una dentro l’altra. Cambia la «Posizione» di una di loro.")
            }
        }
        return Positions(parents, null)
    }

    /** Null when the choices can be saved together. Meaningful once nothing is undecided. */
    fun problem(): String? = positions().problem

    private fun buildGroups(result: DatabaseKDBX, byId: Map<Pair<Kind, UUID>, Item>) {
        val groups = sources.map { it.kdbx().groups() }
        for ((id, node) in result.groups()) {
            val item = byId[Kind.GROUP to id]
            val versions = groups.mapNotNull { it[id] }
            // Without a difference every copy that has the folder agrees.
            fun from(key: String) = item?.let { chosenCopy(it, key) }?.let { groups[it].getValue(id) }
                ?: versions.first()
            node.title = from("title").title
            node.notes = from("notes").notes
            from("icon").let { node.icon = it.icon }
            from("expiry").let { node.expires = it.expires; node.expiryTime = DateInstant(it.expiryTime) }
            node.tags = from("tags").tags
            from("search").let {
                node.enableSearching = it.enableSearching
                node.enableAutoType = it.enableAutoType
                node.defaultAutoTypeSequence = it.defaultAutoTypeSequence
            }
            node.customData = com.kunzisoft.keepass.database.element.CustomData(from("custom").customData)
            if (item?.rows?.any { it.picked != null } == true) node.lastModificationTime = DateInstant()
        }
        // The merger can leave folders inside each other: place them all from the checked map,
        // taking every folder out before putting any of them back.
        val moves = positions().parents.mapNotNull { (id, parent) ->
            val node = checkNotNull(result.getGroupById(id))
            if (node.parent?.nodeId?.id == parent) null
            else node to checkNotNull(result.getGroupById(parent))
        }
        moves.forEach { (node, _) -> result.removeGroupFrom(node, node.parent) }
        moves.forEach { (node, parent) -> result.addGroupTo(node, parent) }
    }

    private fun buildEntries(
        target: Database, result: DatabaseKDBX,
        byId: Map<Pair<Kind, UUID>, Item>, tombstones: HashMap<UUID, DeletedObject>,
        aside: (EntryKDBX) -> Unit
    ) {
        val binaries = HashMap<String, com.kunzisoft.keepass.database.element.binary.BinaryData>()
        fun copy(from: Int, attachment: Attachment): Attachment {
            val source = sources[from]
            val data = attachment.binaryData
            val print = data.getUnGzipInputDataStream(source.binaryCache).fingerprint()
                .joinToString("") { "%02x".format(it) } + data.isCompressed + data.isProtected
            val binary = binaries.getOrPut(print) {
                result.buildNewBinaryAttachment(false, data.isCompressed, data.isProtected).also { new ->
                    data.getInputDataStream(source.binaryCache).use { input ->
                        new.getOutputDataStream(target.binaryCache).use { output ->
                            input.readAllBytes { output.write(it) }
                        }
                    }
                }
            }
            return Attachment(attachment.name, binary)
        }
        fun clone(from: Int, entry: EntryKDBX) = EntryKDBX().also { new ->
            new.updateWith(entry, copyHistory = false, updateParents = false)
            new.removeAttachments()
            entry.getAttachments(sources[from].kdbx().attachmentPool).forEach {
                new.putAttachment(copy(from, it), result.attachmentPool)
            }
        }

        for (id in entries.flatMap { it.keys }.distinct()) {
            val item = byId[Kind.ENTRY to id]
            val current = checkNotNull(result.getEntryById(id))
            if (item?.row(PRESENCE)?.picked == DROP) {
                result.removeEntryFrom(current, current.parent)
                tombstones[id] = DeletedObject(id)
                continue
            }
            val versions = sources.indices.filter { id in entries[it] }
                .associateWith { entries[it].getValue(id) }
            val base = newest(id)
            val merged = clone(base, versions.getValue(base))
            var parent = versions.getValue(base).parent?.nodeId?.id
            var decided = item?.row(PRESENCE) != null
            for (row in item?.rows.orEmpty()) {
                if (row.key == PRESENCE) continue
                decided = true
                val from = row.options[checkNotNull(row.picked)].copies.first()
                val chosen = versions.getValue(from)
                if (row.key == "group") parent = chosen.parent?.nodeId?.id
                else apply(row.key, merged, chosen, chosen.getAttachments(sources[from].kdbx().attachmentPool),
                    result) { copy(from, it) }
            }
            // A newer time makes later merges on other devices respect the decision.
            if (decided) merged.lastModificationTime = DateInstant()

            val final = contentPrint(target, merged)
            val history = LinkedHashMap<String, Pair<Int, EntryKDBX>>()
            for ((i, version) in versions) {
                for (old in version.getHistory() + version) {
                    val print = contentPrint(sources[i], old)
                    if (old === version && print == final) continue
                    history.getOrPut(print + "@" + old.lastModificationTime.toMilliseconds()) { i to old }
                }
            }
            // Later edits trim the history to the archive limits: every rejected version of the
            // copies is also kept as an entry of its own.
            versions.entries.groupBy { contentPrint(sources[it.key], it.value) }
                .filterKeys { it != final }.values.forEach { same ->
                    val kept = clone(same.first().key, same.first().value)
                    kept.title = "${kept.title.ifEmpty { "(senza titolo)" }} · scartata (" +
                        same.joinToString { side(it.key) } + ")"
                    aside(kept)
                }
            for ((i, old) in history.values.sortedBy { it.second.lastModificationTime.toMilliseconds() }) {
                merged.addEntryToHistory(clone(i, old))
            }
            val folder = checkNotNull(parent?.let { result.getGroupById(it) })
            result.removeEntryFrom(current, current.parent)
            result.addEntryTo(merged, folder)
        }
    }

    private fun apply(
        key: String, merged: EntryKDBX, chosen: EntryKDBX, files: List<Attachment>, result: DatabaseKDBX,
        copy: (Attachment) -> Attachment
    ) {
        fun fields(match: (String) -> Boolean) {
            merged.getFields().map { it.name }.filter(match).forEach { merged.removeField(it) }
            chosen.getFields().filter { match(it.name) }
                .forEach { merged.putField(it.name, ProtectedString(it.protectedValue)) }
        }
        when {
            key.startsWith("s:") -> fields { it == key.substring(2) }
            key.startsWith("f:") -> fields { it == key.substring(2) }
            key == "passkey" -> fields(::isPasskey)
            key == "otp" -> fields(::isOtp)
            key.startsWith("a:") -> {
                val name = key.substring(2)
                merged.getAttachments(result.attachmentPool).filter { it.name == name }
                    .forEach { merged.removeAttachment(it) }
                files.filter { it.name == name }.forEach { merged.putAttachment(copy(it), result.attachmentPool) }
            }
            key == "tags" -> merged.tags = chosen.tags
            key == "icon" -> merged.icon = chosen.icon
            key == "expiry" -> {
                merged.expires = chosen.expires
                merged.expiryTime = DateInstant(chosen.expiryTime)
            }
            key == "colors" -> {
                merged.foregroundColor = chosen.foregroundColor
                merged.backgroundColor = chosen.backgroundColor
            }
            key == "url" -> merged.overrideURL = chosen.overrideURL
            key == "autotype" -> merged.autoType = com.kunzisoft.keepass.database.element.entry.AutoType(chosen.autoType)
            key == "custom" -> merged.customData =
                com.kunzisoft.keepass.database.element.CustomData(chosen.customData)
            key == "quality" -> merged.qualityCheck = chosen.qualityCheck
            key == "extra" -> merged.additional = chosen.additional
            else -> error(key)
        }
    }
}

/** What must survive writing and reading again. */
internal fun snapshot(db: Database): Map<String, String> {
    val data = db.kdbx()
    val out = HashMap<String, String>()
    for ((id, entry) in data.entries()) {
        out["e$id"] = join(listOf(contentPrint(db, entry), "${entry.parent?.nodeId?.id}") +
            entry.getHistory().map { contentPrint(db, it) }.sorted())
    }
    for ((id, node) in data.groups()) {
        if (node.parent != null) out["g$id"] = join(group(db, node).map { it.value.second.print })
    }
    out["archive"] = join(listOf(data.name, data.description, data.defaultUserName))
    out["deleted"] = data.deletedObjects.map { it.uuid.toString() }.sorted().joinToString()
    return out
}
