// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.material.button.MaterialButton
import com.kunzisoft.keepass.activities.legacy.DatabaseLockActivity
import com.kunzisoft.keepass.database.ContextualDatabase
import com.kunzisoft.keepass.database.MainCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class Source(val uri: Uri, val name: String) {
    var copy: Copy? = null
    var error: String? = null
}

internal enum class Screen { FILES, DIFFERENCE, SUMMARY }

/** Kept across rotation; cleared, with every decrypted copy, when the screen is closed. */
class CompareViewModel : ViewModel() {
    internal val sources = mutableListOf<Source>()
    internal var comparison: Comparison? = null
    /** Choices of a comparison dropped because the copies changed. */
    internal val kept = HashMap<String, String>()
    internal var screen = Screen.FILES
    internal var step = 0
    internal val revealed = HashSet<String>()
    internal var busy: String? = null
    internal var message: String? = null
    internal var done = false
    internal val changed = MutableLiveData(0)

    internal fun refresh() {
        changed.value = (changed.value ?: 0) + 1
    }

    /** One background task at a time; copies are closed only when nothing uses them. */
    internal fun run(label: String, work: () -> Unit, after: (Throwable?) -> Unit) {
        if (busy != null) return
        busy = label
        refresh()
        viewModelScope.launch {
            val failure = withContext(Dispatchers.Default) { runCatching(work).exceptionOrNull() }
            busy = null
            after(failure)
            refresh()
        }
    }

    internal fun forget() {
        // A choice taken back must not come back.
        comparison?.let { kept.keys.removeAll(it.keys()); kept.putAll(it.choices()) }
        screen = Screen.FILES
        step = 0
        comparison = null
        revealed.clear()
    }

    override fun onCleared() {
        // A running task still reads them; the process then drops them with the activity.
        if (busy == null) sources.forEach { it.copy?.close() }
    }
}

class CompareActivity : DatabaseLockActivity() {

    private val model: CompareViewModel by viewModels()
    private lateinit var root: LinearLayout
    private lateinit var head: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var bar: LinearLayout
    private var database: ContextualDatabase? = null
    private var shown = ""

    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        // Leaving the picker empty-handed keeps the choices already made.
        val before = model.sources.size
        uris.forEach(::add)
        if (model.sources.size > before) {
            model.forget()
            load()
        }
    }

    private val create = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) save(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun linear(vertical: Boolean, side: Int) = LinearLayout(this).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(dp(side), dp(4), dp(side), dp(4))
        }
        head = linear(true, 16)
        body = linear(true, 16)
        bar = linear(false, 12)
        scroll = ScrollView(this).apply { addView(body) }
        root = linear(true, 0).apply {
            addView(head)
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(bar)
        }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        model.changed.observe(this) { redraw() }
    }

    override fun viewToInvalidateTimeout(): View = root

    override fun onDatabaseBackPressed() {
        val steps = steps()
        when {
            model.done -> finish()
            model.screen == Screen.SUMMARY && steps.isNotEmpty() -> go(steps.lastIndex)
            model.screen == Screen.DIFFERENCE && model.step > 0 -> go(model.step - 1)
            model.screen != Screen.FILES -> open(Screen.FILES)
            else -> leave()
        }
    }

    private fun leave() {
        val chosen = model.comparison?.choices().orEmpty().isNotEmpty() || model.kept.isNotEmpty()
        if (model.done || !chosen) finish()
        else AlertDialog.Builder(this).setMessage("Uscire senza salvare? Le scelte fatte vanno perse.")
            .setPositiveButton("Esci") { _, _ -> finish() }
            .setNegativeButton("Resta", null).show()
    }

    private sealed class Step {
        class Field(val item: Item, val row: Row) : Step()
        class Twins(val duplicate: Duplicate) : Step()
        class Joint(val duplicate: Duplicate, val row: Row) : Step()

        val open get() = when (this) {
            is Field -> row.picked == null
            is Twins -> duplicate.join == null
            is Joint -> row.picked == null
        }
    }

    /**
     * One step per difference, then each possible duplicate with the fields to choose once joined.
     * An excluded entry asks nothing else.
     */
    private fun steps(): List<Step> {
        val comparison = model.comparison ?: return emptyList()
        return comparison.items.flatMap { item ->
            val presence = item.row(PRESENCE)
            if (presence?.picked == DROP) listOf(Step.Field(item, presence))
            else item.rows.map { Step.Field(item, it) }
        } + comparison.duplicates.filter { comparison.alive(it).size > 1 }.flatMap { duplicate ->
            val rows = if (comparison.joins(duplicate)) comparison.join(duplicate)?.rows else null
            listOf(Step.Twins(duplicate)) + rows.orEmpty().map { Step.Joint(duplicate, it) }
        }
    }

    private fun open(screen: Screen) {
        model.screen = screen
        model.revealed.clear()
        model.refresh()
    }

    private fun go(step: Int) {
        model.step = step
        open(Screen.DIFFERENCE)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN && database != null) resetAppTimeout()
        return super.dispatchTouchEvent(event)
    }

    override fun onDatabaseRetrieved(database: ContextualDatabase) {
        super.onDatabaseRetrieved(database)
        if (!database.loaded) return
        this.database = database
        val uri = database.fileUri ?: return finish()
        if (database.dataModifiedSinceLastLoading) return finish()
        if (model.sources.isEmpty()) {
            add(uri)
            intent.getStringArrayExtra(CONFLICTS)?.forEach { add(Uri.parse(it)) }
        }
        // Also reads files picked while the screen was being recreated.
        if (model.sources.any { it.copy == null && it.error == null }) load()
    }

    private fun fileName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

    private fun add(uri: Uri) {
        if (model.sources.none { it.uri == uri }) model.sources.add(Source(uri, fileName(uri)))
    }

    private fun load(retry: Source? = null, credential: MainCredential? = null) {
        val current = database ?: return
        val context = applicationContext
        val pending = retry?.let(::listOf) ?: model.sources.filter { it.copy == null && it.error == null }
        model.message = null
        model.run("Lettura delle copie…", {
            for (source in pending) {
                runCatching { context.readCopy(current, source.uri, credential) }
                    .onSuccess { source.copy = it; source.error = null }
                    .onFailure {
                        source.error = "Non letta: password diversa, file incompleto o non KDBX."
                    }
            }
        }) { }
    }

    private fun compare() {
        val copies = model.sources.mapNotNull { it.copy?.database }
        var comparison: Comparison? = null
        model.message = null
        model.run("Confronto…", { comparison = Comparison(copies) }) { failure ->
            comparison?.restore(model.kept)
            model.comparison = comparison
            if (comparison != null) {
                val steps = steps()
                val next = steps.indexOfFirst { it.open }
                model.step = next.coerceAtLeast(0)
                model.screen = if (next < 0) Screen.SUMMARY else Screen.DIFFERENCE
            }
            if (failure != null) model.message =
                "Confronto non riuscito. Le copie devono venire dallo stesso archivio."
        }
    }

    private fun save(target: Uri) {
        val current = database ?: return
        val comparison = model.comparison ?: return
        val copies = model.sources.mapNotNull { it.copy }
        val context = applicationContext
        var notes = emptyList<String>()
        model.message = null
        model.run("Scrittura e controllo del nuovo archivio…",
            { notes = context.writeCompared(current, copies, comparison, target) }) { failure ->
            if (failure == null) {
                model.done = true
                model.message = "Nuovo archivio creato e riletto: ${fileName(target)}.\n" +
                    "Gli originali non sono stati toccati. Ha la password di quello aperto. " +
                    "Aprilo e controllalo prima di usarlo al posto del vecchio." +
                    notes.joinToString("") { "\n$it" }
                // The outcome is written on top of the summary.
                scroll.scrollTo(0, 0)
            } else {
                model.message = "Archivio non creato o non verificato: ${failure.message}. " +
                    "Gli originali non sono stati toccati. Non usare il file nuovo."
            }
        }
    }

    private fun redraw() {
        // Scrolls back up only when the page itself changes.
        val page = "${model.screen}/${model.step}"
        if (page != shown) scroll.scrollTo(0, 0)
        shown = page
        head.removeAllViews()
        body.removeAllViews()
        bar.removeAllViews()
        when (if (model.comparison == null) Screen.FILES else model.screen) {
            Screen.FILES -> files()
            Screen.DIFFERENCE -> difference()
            Screen.SUMMARY -> summary()
        }
        bar.visibility = if (bar.childCount == 0) View.GONE else View.VISIBLE
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun color(attribute: Int) = TypedValue().also { theme.resolveAttribute(attribute, it, true) }.data

    private fun LinearLayout.text(value: CharSequence, size: Float = 15f, bold: Boolean = false) =
        TextView(context).also {
            it.text = value
            it.textSize = size
            it.setPadding(0, dp(3), 0, dp(1))
            if (bold) it.setTypeface(null, Typeface.BOLD)
            addView(it)
        }

    private fun LinearLayout.button(
        value: String, enabled: Boolean = true, filled: Boolean = true, action: () -> Unit
    ) = (if (filled) MaterialButton(context)
    else MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)).also {
        it.text = value
        it.isAllCaps = false
        it.isEnabled = enabled && model.busy == null
        it.setOnClickListener { action() }
        addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun side(copy: Int) = Labels.side(copy, model.sources.size)

    private fun sides(copies: List<Int>) = copies.mapIndexed { index, copy ->
        side(copy).let { if (index == 0) it else it.replaceFirstChar(Char::lowercase) }
    }.joinToString(" e ")

    private fun date(millis: Long) =
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY).format(Date(millis))

    private fun status() {
        model.busy?.let { body.text(it, 16f, true) }
        model.message?.let { body.text(it, 16f, true) }
    }

    private fun files() {
        body.text("Confronta due copie", 22f, true)
        body.text("Scegli che cosa tenere, una differenza alla volta. Salvi in un file nuovo: " +
            "i file di partenza non cambiano.")
        // Above the files, so that a refusal is never below the edge of the screen.
        status()
        model.sources.forEachIndexed { index, source ->
            val folder = source.uri.lastPathSegment?.substringAfter(':')?.substringBeforeLast('/', "").orEmpty()
            body.text(side(index) + if (index == 0) " (aperta ora)" else "", 17f, true)
                .setPadding(0, dp(16), 0, 0)
            Labels.conflict(source.name)?.let { body.text(it.replaceFirstChar(Char::uppercase)) }
            body.text(source.name + (if (folder.isEmpty()) "" else "\nin $folder"), 13f)
            source.error?.let { body.text(it, 15f, true) }
            if (source.error != null) {
                val password = EditText(this).apply {
                    hint = "Password di questa copia"
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                }
                body.addView(password)
                body.button("Riprova con questa password", filled = false) {
                    val chars = CharArray(password.length()).also {
                        password.text.getChars(0, password.length(), it, 0)
                    }
                    password.text.clear()
                    load(source, MainCredential(chars))
                }
            }
            if (index > 0) body.button("Togli questo file", filled = false) {
                model.forget()
                source.copy?.close()
                model.sources.remove(source)
                model.refresh()
            }
        }
        if (model.sources.size < 2) body.text("L’altra copia: non ancora scelta.", 17f, true)
            .setPadding(0, dp(16), 0, 0)
        body.button(if (model.sources.size < 2) "Scegli l’altro file" else "Aggiungi un altro file",
            filled = model.sources.size < 2) { pick.launch(arrayOf("*/*")) }
        val ready = model.sources.size > 1 && model.sources.all { it.copy != null }
        bar.button(if (model.comparison != null) "Continua" else "Confronta", ready) {
            if (model.comparison == null) compare()
            else if (steps().isEmpty()) open(Screen.SUMMARY)
            else go(model.step.coerceAtMost(steps().lastIndex))
        }
    }

    /** The two files, named once above the differences. */
    private fun names() {
        // With more than two files the long form would push the values off a small screen.
        val several = model.sources.size > 2
        model.sources.forEachIndexed { index, source ->
            val file = if (several) Labels.short(source.name) else Labels.file(source.name)
            head.text("${side(index)}: $file", 12f)
                .setPadding(0, 0, 0, 0)
        }
    }

    private fun title(item: Item) = when (item.kind) {
        Kind.ENTRY -> "Voce: ${item.title}"
        else -> item.title
    }

    /** Only what helps to know which item this is. */
    private fun place(item: Item): String {
        if (item.kind == Kind.ARCHIVE) return ""
        val twins = model.comparison?.items.orEmpty().count { it.kind == item.kind && it.title == item.title } > 1
        val path = item.places.keys.singleOrNull()?.takeIf { it != "Principale" || twins }
        return listOfNotNull(path, item.detail.takeIf { it.isNotEmpty() }).joinToString(" · ")
    }

    private fun label(row: Row) = if (row.key == PRESENCE) "Tenere o no?" else row.label

    private fun difference() {
        val comparison = model.comparison ?: return
        val steps = steps()
        if (steps.isEmpty()) return summary()
        model.step = model.step.coerceIn(0, steps.lastIndex)
        val missing = comparison.undecided()
        names()
        head.text("Differenza ${model.step + 1} di ${steps.size} · " +
            if (missing == 0) "scelte tutte fatte" else "ancora da scegliere: $missing", 14f, true)
        when (val step = steps[model.step]) {
            is Step.Field -> {
                field(comparison, step.item, step.row)
                navigation(step.row.picked != null)
            }
            is Step.Twins -> {
                twins(comparison, step.duplicate)
                navigation(step.duplicate.join != null)
            }
            is Step.Joint -> {
                joint(comparison, step.duplicate, step.row)
                navigation(step.row.picked != null)
            }
        }
    }

    private fun navigation(chosen: Boolean) {
        fun nav(text: String, filled: Boolean, action: () -> Unit) {
            val cell = LinearLayout(this).apply { setPadding(dp(3), 0, dp(3), 0) }
            // Three in a row: no side padding, so that the words stay whole on a narrow screen.
            cell.button(text, filled = filled, action = action).apply {
                setPadding(0, paddingTop, 0, paddingBottom)
                maxLines = 1
                textSize = 13f
            }
            bar.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        nav("Indietro", false) { onDatabaseBackPressed() }
        nav("Riepilogo", false) { open(Screen.SUMMARY) }
        nav("Avanti", chosen) {
            if (model.step < steps().lastIndex) go(model.step + 1) else open(Screen.SUMMARY)
        }
    }

    private fun twins(comparison: Comparison, duplicate: Duplicate) {
        val alive = comparison.alive(duplicate)
        body.text("Possibile doppione: ${duplicate.entries[alive.first()].title}", 18f, true)
        body.text("Stesso titolo, nome utente e indirizzo, ma sono voci diverse. " +
            "Si uniscono solo se lo confermi.", 13f)
        status()
        // The answers come first, so that they are never below the edge of a small screen.
        for ((join, plain, taken) in listOf(
            Triple(true, "Uniscile in una sola", "✓ Le unisco in una sola"),
            Triple(false, "Tienile separate", "✓ Restano separate")
        )) {
            val selected = duplicate.join == join
            body.choice(if (selected) taken else plain, selected) {
                duplicate.join = join.takeIf { !selected }
                model.refresh()
            }
        }
        if (duplicate.join == true) {
            val joined = comparison.join(duplicate)
            if (joined == null) body.text("Prima scegli le differenze di queste voci: " +
                "poi vedrai i campi da unire.", 14f, true)
            else {
                if (joined.filled.isNotEmpty()) body.text("Li ha solo una voce, si aggiungono: " +
                    joined.filled.values.joinToString { "${it.first} (voce ${alive.indexOf(it.second) + 1})" }, 14f)
                body.text(if (joined.rows.isEmpty()) "Nessun campo in conflitto."
                else "Campi diversi, da scegliere nelle schermate seguenti: ${joined.rows.size}.", 14f, true)
                body.text("Le versioni di prima vanno nella cartella dei valori scartati.", 12f)
            }
        }
        alive.forEachIndexed { number, index ->
            val twin = duplicate.entries[index]
            val card = box(false)
            card.text("Voce ${number + 1} · ${twin.path}", 14f, true)
            listOf(twin.user, twin.url).filter { it.isNotEmpty() }.forEach { card.text(it, 15f) }
            val same = alive.count { duplicate.entries[it].password == twin.password } == alive.size
            card.text((if (same) "Password uguale" else "Password diversa") + " · presente in: ${sides(twin.copies)
                .replaceFirstChar(Char::lowercase)}", 12f)
            card.text("Voce modificata il ${date(twin.modified)}", 12f)
            body.addView(card, margins())
        }
    }

    /** A field in which the entries being joined differ. */
    private fun joint(comparison: Comparison, duplicate: Duplicate, row: Row) {
        val alive = comparison.alive(duplicate)
        body.text("Unione: ${duplicate.entries[alive.first()].title}", 18f, true)
        val show = fieldName("${duplicate.key}/${row.key}", row)
        val (wide, cards) = sideBySide(row)
        row.options.forEachIndexed { index, option ->
            val selected = row.picked == index
            val names = option.copies.map { "voce ${alive.indexOf(it) + 1}" }.joinToString(" e ")
            card(cards, wide, names.replaceFirstChar(Char::uppercase),
                if (selected) "✓ Tengo questo" else "Tieni questo", selected,
                { duplicate.choose(row, index.takeIf { !selected }); model.refresh() }) {
                text(if (show) option.value.show else "•••••• (nascosto)", 17f)
                if (row.suggestion?.option == index) text(reason(false, row), 12f, true)
                else text("Voce modificata il " + date(option.copies.maxOf { duplicate.entries[it].modified }), 12f)
            }
        }
        status()
    }

    private fun box(selected: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(2), dp(12), 0)
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setStroke(dp(if (selected) 4 else 1), if (selected) color(android.R.attr.colorPrimary) else Color.GRAY)
        }
    }

    private fun margins() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(3), 0, dp(3)) }

    private fun LinearLayout.choice(text: String, selected: Boolean, pick: () -> Unit) =
        button(text, !model.done, selected, pick).apply {
            isSelected = selected
            insetTop = dp(3)
            insetBottom = dp(3)
            minimumHeight = dp(46)
            minHeight = dp(46)
        }

    /** What is known about which value is newer, when nothing can be recommended. */
    private fun advice(row: Row): String? {
        val suggestion = row.suggestion ?: return null
        return when (suggestion.why) {
            Suggest.Why.HISTORY, Suggest.Why.FIELD_DATE, Suggest.Why.ENTRY_DATE -> null
            Suggest.Why.SAME_DATE -> "Non si distingue il più recente: stessa data."
            Suggest.Why.CONTRADICTION -> "Non si distingue il più recente: le cronologie si contraddicono."
            Suggest.Why.NO_DATA -> "Non si distingue il più recente: mancano dati sulle date."
        }
    }

    /** Why a value is recommended: a proof from the history reads differently from a mere date. */
    private fun reason(folder: Boolean, row: Row): String {
        val suggestion = checkNotNull(row.suggestion)
        val date = date(suggestion.date)
        return "★ Consigliato · " + when {
            suggestion.why == Suggest.Why.HISTORY -> "certo dalla cronologia: è il più recente, $date"
            row.key == PRESENCE && suggestion.option == KEEP -> "solo dalle date: modificata dopo, $date"
            row.key == PRESENCE -> "solo dalle date: eliminata dopo, $date"
            suggestion.why == Suggest.Why.FIELD_DATE -> "solo dalle date: cambiato dopo, $date"
            else -> "solo dalle date: ${if (folder) "cartella" else "voce"} più recente, $date"
        }
    }

    /** The field name with its button to reveal it; returns whether the values may be shown. */
    private fun fieldName(id: String, row: Row): Boolean {
        val show = !row.secret || id in model.revealed
        // Beside the field name, so that it never falls below the two values.
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        body.addView(line)
        LinearLayout(this).also {
            it.orientation = LinearLayout.VERTICAL
            line.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }.text(label(row), 17f, true)
        if (row.secret) line.addView(MaterialButton(this, null,
            com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = if (show) "Nascondi" else "Mostra"
            isAllCaps = false
            insetTop = 0
            insetBottom = 0
            minimumHeight = dp(36)
            minHeight = dp(36)
            setOnClickListener {
                if (!model.revealed.remove(id)) model.revealed.add(id)
                model.refresh()
            }
        })
        return show
    }

    /** The place of the value cards, side by side on a wide screen. */
    private fun sideBySide(row: Row): Pair<Boolean, LinearLayout> {
        val wide = resources.configuration.screenWidthDp >= 600
        advice(row)?.let { body.text(it, 13f) }
        val cards = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            isBaselineAligned = false
        }
        body.addView(cards)
        return wide to cards
    }

    private fun field(comparison: Comparison, item: Item, row: Row) {
        body.text(title(item), 18f, true)
        place(item).takeIf { it.isNotEmpty() }?.let { body.text(it, 13f).alpha = 0.7f }
        val show = fieldName("${item.kind}/${item.id}/${row.key}", row)
        val (wide, cards) = sideBySide(row)
        if (row.key == PRESENCE) presence(cards, wide, item, row) else values(cards, wide, item, row, show)
        val fresh = comparison.newEntries().size
        if (row.key == PRESENCE && item.deleted.isEmpty() && fresh > 1)
            body.button("Tieni tutte le $fresh voci che mancano altrove e non sono state eliminate", filled = false) {
                comparison.keepNewEntries()
                model.refresh()
            }
        status()
    }

    /** A side of the comparison: whose it is, what it holds and the button that takes it. */
    private fun card(
        cards: LinearLayout, wide: Boolean, heading: String, take: String,
        selected: Boolean, pick: () -> Unit, content: LinearLayout.() -> Unit
    ) {
        val card = box(selected)
        card.text(heading, 14f, true)
        card.content()
        card.choice(take, selected, pick)
        cards.addView(card, LinearLayout.LayoutParams(
            if (wide) 0 else ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            if (wide) 1f else 0f
        ).apply { setMargins(0, dp(3), 0, dp(3)) })
    }

    private fun take(copies: List<Int>, several: Boolean, selected: Boolean): String {
        val which = when {
            0 in copies -> "il mio"
            several -> "questo"
            else -> "l’altro"
        }
        return if (selected) "✓ Tengo $which" else "Tieni $which"
    }

    private fun choose(row: Row, option: Int) {
        // Tapping the chosen side again takes the choice back.
        row.choose(option.takeIf { row.picked != it })
        model.refresh()
    }

    private fun values(cards: LinearLayout, wide: Boolean, item: Item, row: Row, show: Boolean) {
        val others = row.options.count { 0 !in it.copies }
        val several = others > 1 || others == row.options.size
        row.options.forEachIndexed { index, option ->
            card(cards, wide, sides(option.copies), take(option.copies, several, row.picked == index),
                row.picked == index, { choose(row, index) }) {
                val state = option.value.state
                val shown = state ?: if (show) option.value.show else "•••••• (nascosto)"
                text(shown, 17f).apply { if (state != null) setTypeface(null, Typeface.ITALIC) }
                if (row.suggestion?.option == index) text(reason(item.kind == Kind.GROUP, row), 12f, true)
                else {
                    val notes = mutableListOf<String>()
                    option.copies.mapNotNull { item.modified[it] }.maxOrNull()
                        ?.let { notes.add("Voce modificata il ${date(it)}") }
                    if (option.replacedIn.isNotEmpty())
                        notes.add("È il valore di prima, poi cambiato")
                    if (notes.isNotEmpty()) text(notes.joinToString("\n"), 12f)
                }
            }
        }
    }

    private fun presence(cards: LinearLayout, wide: Boolean, item: Item, row: Row) {
        val what = if (item.kind == Kind.GROUP) "cartella" else "voce"
        val gone = (item.deleted + item.absent).sorted()
        // The open archive first.
        listOf(item.present to KEEP, gone to DROP).sortedBy { if (0 in it.first) 0 else 1 }
            .forEach { (copies, outcome) ->
                card(cards, wide, sides(copies), take(copies, false, row.picked == outcome),
                    row.picked == outcome, { choose(row, outcome) }) {
                    if (outcome == KEEP) {
                        val trashed = item.present.any { it in item.trashed }
                        text("La $what c’è" + if (trashed) ", nel Cestino" else "", 18f)
                        if (row.suggestion?.option == outcome) text(reason(item.kind == Kind.GROUP, row), 12f, true)
                        else item.present.mapNotNull { item.modified[it] }.maxOrNull()
                            ?.let { text("Modificata il ${date(it)}", 12f) }
                        text("→ va nel nuovo archivio", 14f, true)
                    } else {
                        if (item.absent.isEmpty()) text("La $what è stata eliminata", 18f)
                        else if (item.deleted.isEmpty()) {
                            text("La $what non c’è", 18f)
                            text("Nessuna traccia di eliminazione: può essere nuova altrove.", 12f)
                        } else {
                            text("La $what non c’è", 18f)
                            text("Eliminata in: ${sides(item.deleted)}. Mai vista o tolta senza traccia in: " +
                                "${sides(item.absent)}.", 12f)
                        }
                        if (row.suggestion?.option == outcome) text(reason(item.kind == Kind.GROUP, row), 12f, true)
                        text("→ NON va nel nuovo archivio" +
                            if (item.kind == Kind.GROUP) ", se resta vuota" else "", 14f, true)
                    }
                }
            }
    }

    private fun choice(item: Item, row: Row): String {
        val picked = row.picked ?: return "Da scegliere"
        if (row.key == PRESENCE) {
            val mine = if (0 in item.present) KEEP else DROP
            val whose = if (picked == mine) "Tengo il mio" else "Tengo l’altro"
            return whose + if (picked == KEEP) ": va nel nuovo archivio" else ": NON va nel nuovo archivio"
        }
        val copies = row.options[picked].copies
        return when {
            0 in copies -> "Tengo il mio"
            model.sources.size == 2 -> "Tengo l’altro"
            else -> "Tengo quello di ${sides(copies).lowercase()}"
        }
    }

    private fun summary() {
        val comparison = model.comparison ?: return
        val steps = steps()
        val missing = comparison.undecided()
        val problem = if (missing == 0) comparison.problem() else null
        names()
        head.text(if (model.done) "Salvato" else "Riepilogo · " +
            if (missing == 0) "scelte tutte fatte" else "ancora da scegliere: $missing", 14f, true)
        status()
        if (steps.isEmpty()) body.text("Nessuna differenza fra le copie.", 17f, true)
        // Taken only on request, and only for what is still open.
        val pending = steps.filter { step ->
            when (step) {
                is Step.Field -> step.open && step.row.key != PRESENCE && step.row.suggestion?.option != null
                is Step.Joint -> step.open && step.row.suggestion?.option != null
                is Step.Twins -> false
            }
        }
        if (pending.isNotEmpty() && !model.done)
            body.button("Usa i consigliati rimasti (${pending.size})", filled = false) {
                for (step in pending) when (step) {
                    is Step.Field -> step.row.choose(step.row.suggestion?.option)
                    is Step.Joint -> step.duplicate.choose(step.row, step.row.suggestion?.option)
                    is Step.Twins -> Unit
                }
                model.refresh()
            }
        var last: Item? = null
        steps.forEachIndexed { index, step ->
            when (step) {
                is Step.Field -> {
                    if (step.item !== last) {
                        body.text(title(step.item), 17f, true).setPadding(0, dp(12), 0, 0)
                        place(step.item).takeIf { it.isNotEmpty() }?.let { body.text(it, 12f).alpha = 0.7f }
                        last = step.item
                    }
                    body.button("${label(step.row)}: ${choice(step.item, step.row)}", !model.done,
                        step.open) { go(index) }
                }
                is Step.Twins -> {
                    val duplicate = step.duplicate
                    body.text("Possibile doppione: ${duplicate.entries.first().title}", 17f, true)
                        .setPadding(0, dp(12), 0, 0)
                    body.button(when (duplicate.join) {
                        true -> "Le unisco in una sola"
                        false -> "Restano separate"
                        null -> "Unirle? Senza conferma restano separate"
                    }, !model.done, false) { go(index) }
                }
                is Step.Joint -> {
                    val alive = comparison.alive(step.duplicate)
                    val picked = step.row.picked?.let { step.row.options[it].copies.first() }
                    body.button("${step.row.label}: " +
                        (picked?.let { "Tengo quello di voce ${alive.indexOf(it) + 1}" } ?: "Da scegliere"),
                        !model.done, step.open) { go(index) }
                }
            }
        }
        body.text("Voci uguali, conservate da sole: ${comparison.identicalEntries}. I valori che non tieni " +
            "vengono salvati nella cartella «$ASIDE» del nuovo archivio: contiene anche vecchie password, " +
            "cancellala quando non serve. Le voci che non includi non vengono copiate.", 13f)
            .setPadding(0, dp(16), 0, 0)
        problem?.let { body.text(it, 16f, true) }
        if (model.done) bar.button("Chiudi") { finish() }
        else {
            body.button("Annulla senza salvare", filled = false) { leave() }
            bar.button("Salva in un nuovo file…", missing == 0 && problem == null) {
                create.launch("Archivio-riunito.kdbx")
            }
        }
    }

    companion object {
        private const val CONFLICTS = "conflicts"

        internal fun launch(context: Context, conflicts: List<Uri>) {
            context.startActivity(Intent(context, CompareActivity::class.java)
                .putExtra(CONFLICTS, conflicts.map { it.toString() }.toTypedArray()))
        }
    }
}
