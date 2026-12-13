package com.example.vaultkeeper

class MergeResult(
    val categories: List<Category>,
    val entries: List<Entry>,
    val added: Int,
    val skipped: Int,
    val newCategories: Int,
)

/** Pure logic for importing, kept free of Android classes so it can be tested on its own. */
object VaultMerge {

    /**
     * Merges a decrypted backup into the current vault. Nothing existing is changed or removed.
     * - A backup category matches an existing one by name (ignoring case); otherwise it is created.
     * - A backup name whose id already exists here is the same record, so it is skipped.
     */
    fun backup(categories: List<Category>, entries: List<Entry>, incoming: VaultData): MergeResult {
        val mergedCategories = categories.toMutableList()
        val categoryIdMap = HashMap<String, String>() // backup category id -> id in this vault
        var newCategories = 0
        for (c in incoming.categories) {
            val existing = mergedCategories.firstOrNull { it.name.equals(c.name, ignoreCase = true) }
            if (existing != null) {
                categoryIdMap[c.id] = existing.id
            } else {
                val created = Category(newId(), c.name, c.color)
                mergedCategories.add(created)
                categoryIdMap[c.id] = created.id
                newCategories++
            }
        }

        val mergedEntries = entries.toMutableList()
        val knownIds = mergedEntries.map { it.id }.toHashSet()
        var added = 0
        var skipped = 0
        for (e in incoming.entries) {
            val target = categoryIdMap[e.categoryId]
            if (target == null || e.id in knownIds) {
                skipped++
                continue
            }
            mergedEntries.add(e.copy(categoryId = target))
            knownIds.add(e.id)
            added++
        }
        return MergeResult(mergedCategories, mergedEntries, added, skipped, newCategories)
    }

    /**
     * Adds CSV rows to one category. A row is skipped when the same name and login name
     * (ignoring case) is already in that category, or appears earlier in the same file.
     */
    fun csv(
        categories: List<Category>,
        entries: List<Entry>,
        rows: List<CsvRow>,
        categoryId: String,
        now: Long,
    ): MergeResult {
        require(categories.any { it.id == categoryId }) { "Unknown category." }

        fun keyOf(name: String, login: String) = name.trim().lowercase() + "\u0000" + login.trim().lowercase()
        val seen = entries.filter { it.categoryId == categoryId }.map { keyOf(it.name, it.loginName) }.toHashSet()

        val added = ArrayList<Entry>()
        var skipped = 0
        for (r in rows) {
            if (!seen.add(keyOf(r.name, r.loginName))) {
                skipped++
                continue
            }
            added.add(
                Entry(
                    id = newId(),
                    categoryId = categoryId,
                    name = r.name,
                    loginName = r.loginName,
                    password = r.password,
                    notes = r.notes.map { (k, v) -> KeyValue(newId(), k, v) },
                    paragraph = r.paragraph,
                    updatedAt = now,
                ),
            )
        }
        return MergeResult(categories, entries + added, added.size, skipped, 0)
    }
}
