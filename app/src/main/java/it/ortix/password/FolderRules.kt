// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

internal object FolderRules {
    // Only the Android external storage provider exposes path-based document IDs.
    fun parents(tree: String, document: String): List<String> {
        val prefix = if (tree.endsWith(':')) tree else "$tree/"
        require(document.startsWith(prefix))
        val parts = document.removePrefix(prefix).split('/')
        require(parts.none { it.isBlank() || it == "." || it == ".." })
        return listOf(tree) + (1 until parts.size).map {
            prefix + parts.take(it).joinToString("/")
        }
    }

    fun conflict(original: String, other: String): Boolean {
        if (!original.endsWith(".kdbx", true)) return false
        val prefix = original.dropLast(5) + ".sync-conflict-"
        return other.startsWith(prefix) && other.endsWith(original.takeLast(5)) &&
            Regex("[0-9]{8}-[0-9]{6}-[A-Za-z0-9]+").matches(other.drop(prefix.length).dropLast(5))
    }
}
