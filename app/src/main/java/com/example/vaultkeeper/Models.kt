package com.example.vaultkeeper

import java.util.UUID

data class Category(val id: String, val name: String, val color: Int)

/** One "key: value" note, e.g. "Security question" -> "First pet". */
data class KeyValue(val id: String, val key: String, val value: String)

data class Entry(
    val id: String,
    val categoryId: String,
    val name: String,
    val loginName: String,
    val password: String,
    val notes: List<KeyValue>,
    val paragraph: String,
    val updatedAt: Long,
)

/** The whole decrypted vault. It is encrypted as a single AES-256-GCM blob. */
data class VaultData(val categories: List<Category>, val entries: List<Entry>)

fun newId(): String = UUID.randomUUID().toString()
