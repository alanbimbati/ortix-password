// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

/**
 * Which of the alternative values is the most recent, only when the metadata can tell.
 * File names, file dates and conflict dates are never used.
 */
internal object Suggest {
    enum class Why {
        /** A history holds the other values: the order is certain. The user still chooses. */
        HISTORY,
        /** The histories tell when each value was set. */
        FIELD_DATE,
        /** Only the date of the whole entry or folder is known. */
        ENTRY_DATE,
        SAME_DATE, CONTRADICTION, NO_DATA
    }

    /**
     * [exact] is when this very value was set, when a history shows it. [bound] is the last change
     * of the whole item holding it. [past] lists the other alternatives found in its history.
     */
    class Evidence(val exact: Long?, val bound: Long, val past: Set<Int> = emptySet())

    class Result(val option: Int?, val why: Why, val date: Long = 0)

    fun of(options: List<Evidence>): Result {
        val all = options.indices
        fun beats(newer: Int, older: Int) = older in options[newer].past && newer !in options[older].past
        if (all.any { a -> all.any { b -> a != b && b in options[a].past && a in options[b].past } })
            return Result(null, Why.CONTRADICTION)
        fun date(index: Int) = options[index].exact ?: options[index].bound
        all.firstOrNull { winner -> all.all { it == winner || beats(winner, it) } }
            ?.let { return Result(it, Why.HISTORY, date(it)) }
        // A value that a history shows as replaced cannot be the most recent one.
        val left = all.filter { old -> all.none { it != old && beats(it, old) } }
        if (left.isEmpty()) return Result(null, Why.CONTRADICTION)
        if (all.any { date(it) <= 0 }) return Result(null, Why.NO_DATA)
        val top = left.maxBy { date(it) }
        val rest = left.filter { it != top }
        if (rest.any { date(it) == date(top) }) return Result(null, Why.SAME_DATE)
        if (options[top].exact != null) return Result(top, Why.FIELD_DATE, date(top))
        // A date of the whole item says nothing against a value whose own date is known.
        if (rest.any { options[it].exact != null }) return Result(null, Why.NO_DATA)
        return Result(top, Why.ENTRY_DATE, date(top))
    }

    /**
     * When the current value of a field was set: [versions] go from oldest to current, each with its
     * date and the value it holds. Null when no earlier, different value shows the change.
     */
    fun since(versions: List<Pair<Long, String>>): Long? {
        val value = versions.lastOrNull()?.second ?: return null
        val changed = versions.indexOfLast { it.second != value }
        return if (changed < 0) null else versions[changed + 1].first.takeIf { it > 0 }
    }

    /** Between keeping an entry ([edited]) and deleting it ([deleted]): 0 keeps, 1 deletes. */
    fun deletion(edited: Long, deleted: Long): Result = when {
        edited <= 0 || deleted <= 0 -> Result(null, Why.NO_DATA)
        edited == deleted -> Result(null, Why.SAME_DATE)
        edited > deleted -> Result(0, Why.ENTRY_DATE, edited)
        else -> Result(1, Why.ENTRY_DATE, deleted)
    }
}
