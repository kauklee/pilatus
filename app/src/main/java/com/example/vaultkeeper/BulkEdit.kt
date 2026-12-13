package com.example.vaultkeeper

/** Changes to several names at once. Pure logic with no Android code, so it can be tested on its own. */
object BulkEdit {

    fun delete(entries: List<Entry>, ids: Set<String>): List<Entry> =
        entries.filterNot { it.id in ids }

    /** Moves the chosen names to [categoryId]. Everything else, including the order, is left alone. */
    fun move(entries: List<Entry>, ids: Set<String>, categoryId: String, now: Long): List<Entry> =
        entries.map { e ->
            if (e.id in ids && e.categoryId != categoryId) e.copy(categoryId = categoryId, updatedAt = now) else e
        }
}
