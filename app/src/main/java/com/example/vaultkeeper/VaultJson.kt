package com.example.vaultkeeper

import org.json.JSONArray
import org.json.JSONObject

object VaultJson {
    fun encode(vault: VaultData): ByteArray {
        val cats = JSONArray()
        for (c in vault.categories) {
            cats.put(JSONObject().put("id", c.id).put("name", c.name).put("color", c.color))
        }
        val ents = JSONArray()
        for (e in vault.entries) {
            val notes = JSONArray()
            for (n in e.notes) {
                notes.put(JSONObject().put("id", n.id).put("key", n.key).put("value", n.value))
            }
            ents.put(
                JSONObject()
                    .put("id", e.id)
                    .put("categoryId", e.categoryId)
                    .put("name", e.name)
                    .put("loginName", e.loginName)
                    .put("password", e.password)
                    .put("notes", notes)
                    .put("paragraph", e.paragraph)
                    .put("updatedAt", e.updatedAt),
            )
        }
        val root = JSONObject().put("categories", cats).put("entries", ents)
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): VaultData {
        val root = JSONObject(String(bytes, Charsets.UTF_8))

        val catArr = root.getJSONArray("categories")
        val categories = (0 until catArr.length()).map { i ->
            val o = catArr.getJSONObject(i)
            Category(o.getString("id"), o.getString("name"), o.getInt("color"))
        }

        val entArr = root.getJSONArray("entries")
        val entries = (0 until entArr.length()).map { i ->
            val o = entArr.getJSONObject(i)
            val noteArr = o.getJSONArray("notes")
            val notes = (0 until noteArr.length()).map { j ->
                val n = noteArr.getJSONObject(j)
                KeyValue(n.optString("id", newId()), n.optString("key", ""), n.optString("value", ""))
            }
            Entry(
                id = o.getString("id"),
                categoryId = o.getString("categoryId"),
                name = o.getString("name"),
                // Vaults saved before this field existed simply have no login name.
                loginName = o.optString("loginName", ""),
                password = o.optString("password", ""),
                notes = notes,
                paragraph = o.optString("paragraph", ""),
                updatedAt = o.optLong("updatedAt", 0L),
            )
        }
        return VaultData(categories, entries)
    }
}
