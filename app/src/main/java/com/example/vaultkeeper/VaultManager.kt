package com.example.vaultkeeper

import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Holds the vault. Everything on disk is encrypted; the decrypted data and the AES key
 * exist only in memory, and only while the vault is unlocked.
 */
class VaultManager(private val file: File) {

    enum class Status { Setup, Locked, Unlocked }

    sealed interface Route {
        data object Categories : Route
        data object ChangeKey : Route
        data class Names(val categoryId: String) : Route
        data class Editor(val categoryId: String, val entryId: String?, val readOnly: Boolean = false) : Route
    }

    /** Asks for the master key instead of the fingerprint on phones with no fingerprint set up. */
    class MasterGate(val reason: String, val onOk: () -> Unit)

    /** The encrypted vault exactly as it is written to the file (and to an exported backup). */
    class StoredVault(val iter: Int, val salt: ByteArray, val nonce: ByteArray, val data: ByteArray)

    class ImportSummary(val added: Int, val skipped: Int, val newCategories: Int = 0)

    var status by mutableStateOf(if (file.exists()) Status.Locked else Status.Setup)
        private set
    var route by mutableStateOf<Route>(Route.Categories)
    var categories by mutableStateOf<List<Category>>(emptyList())
        private set
    var entries by mutableStateOf<List<Entry>>(emptyList())
        private set
    var masterGate by mutableStateOf<MasterGate?>(null)

    /** The "Backup & import" menu on the main screen. */
    var backupMenuOpen by mutableStateOf(false)

    private var stored: StoredVault? = null
    private var activeKey: ByteArray? = null

    // Master key accepted, waiting for the fingerprint.
    private var pendingKey: ByteArray? = null
    private var pendingData: VaultData? = null

    // ---- Unlocking -------------------------------------------------------------------------

    /** First run: create the vault with the default categories. The user still has to pass the fingerprint. */
    suspend fun createVault(master: CharArray) {
        val salt = Crypto.randomBytes(16)
        val key = withContext(Dispatchers.Default) { Crypto.deriveKey(master, salt, Crypto.ITERATIONS) }
        master.fill('\u0000')

        val data = VaultData(DEFAULT_CATEGORIES.map { (name, color) -> Category(newId(), name, color) }, emptyList())
        val sealed = Crypto.seal(key, VaultJson.encode(data))
        val s = StoredVault(Crypto.ITERATIONS, salt, sealed.nonce, sealed.data)
        writeFile(s)

        stored = s
        pendingKey = key
        pendingData = data
        status = Status.Locked // the vault now exists, so never offer "create" again
    }

    /** Step 1 of unlocking: is the master key right? (A wrong key fails the GCM check.) */
    suspend fun checkMaster(master: CharArray): Boolean {
        return try {
            val s = readFile()
            val key = withContext(Dispatchers.Default) { Crypto.deriveKey(master, s.salt, s.iter) }
            val data = VaultJson.decode(Crypto.open(key, s.nonce, s.data))
            stored = s
            pendingKey = key
            pendingData = data
            true
        } catch (e: Exception) {
            false
        } finally {
            master.fill('\u0000')
        }
    }

    /** Step 2: the fingerprint passed. Open the vault. */
    fun finishUnlock() {
        val key = pendingKey ?: return
        val data = pendingData ?: return
        activeKey = key
        pendingKey = null
        pendingData = null
        categories = data.categories
        entries = data.entries
        route = Route.Categories
        status = Status.Unlocked
    }

    fun discardPending() {
        pendingKey?.fill(0)
        pendingKey = null
        pendingData = null
    }

    fun lock() {
        discardPending()
        activeKey?.fill(0)
        activeKey = null
        categories = emptyList()
        entries = emptyList()
        masterGate = null
        backupMenuOpen = false
        route = Route.Categories
        status = if (file.exists()) Status.Locked else Status.Setup
    }

    /** Used instead of the fingerprint on phones that have none set up. */
    suspend fun verifyMasterAgain(master: CharArray): Boolean {
        val s = stored
        val key = activeKey
        if (s == null || key == null) return false
        val candidate = withContext(Dispatchers.Default) { Crypto.deriveKey(master, s.salt, s.iter) }
        master.fill('\u0000')
        val same = Crypto.sameKey(candidate, key)
        candidate.fill(0)
        return same
    }

    /**
     * Re-encrypts the whole vault under a new master key (new random salt, new AES-256 key).
     * The caller must already have checked the current master key, the date code and the
     * fingerprint. Returns false if the vault was locked meanwhile or the file could not be
     * written; in that case the old master key keeps working.
     */
    suspend fun changeMasterKey(newMaster: CharArray): Boolean {
        val oldKey = activeKey
        val s = stored
        if (oldKey == null || s == null) {
            newMaster.fill('\u0000')
            return false
        }
        val salt = Crypto.randomBytes(16)
        val newKey = withContext(Dispatchers.Default) { Crypto.deriveKey(newMaster, salt, Crypto.ITERATIONS) }
        newMaster.fill('\u0000')

        // The user may have locked the app while the key was being derived.
        if (activeKey !== oldKey) {
            newKey.fill(0)
            return false
        }
        return try {
            val sealed = Crypto.seal(newKey, VaultJson.encode(VaultData(categories, entries)))
            val updated = StoredVault(Crypto.ITERATIONS, salt, sealed.nonce, sealed.data)
            writeFile(updated)
            stored = updated
            activeKey = newKey
            oldKey.fill(0)
            true
        } catch (e: Exception) {
            newKey.fill(0)
            false
        }
    }

    // ---- Categories and entries ------------------------------------------------------------

    /** Returns an error message, or null on success. */
    fun addCategory(name: String, color: Int): String? {
        val n = name.trim()
        if (n.isEmpty()) return "Enter a group name."
        if (categories.any { it.name.equals(n, ignoreCase = true) }) return "That group already exists."
        commit(categories + Category(newId(), n, color), entries)
        return null
    }

    /** A category can only be deleted when no names belong to it. */
    fun deleteCategory(id: String): String? {
        if (entries.any { it.categoryId == id }) return "This group still has entries. Delete or move them first."
        commit(categories.filterNot { it.id == id }, entries)
        return null
    }

    fun saveEntry(entry: Entry) {
        val exists = entries.any { it.id == entry.id }
        val next = if (exists) entries.map { if (it.id == entry.id) entry else it } else entries + entry
        commit(categories, next)
    }

    fun deleteEntry(id: String) {
        commit(categories, entries.filterNot { it.id == id })
    }

    /** Deletes several names with a single save. */
    fun deleteEntries(ids: Set<String>) {
        if (ids.isEmpty()) return
        commit(categories, BulkEdit.delete(entries, ids))
    }

    /** Moves several names to another category with a single save. */
    fun moveEntries(ids: Set<String>, categoryId: String) {
        if (ids.isEmpty()) return
        require(categories.any { it.id == categoryId }) { "Unknown group." }
        commit(categories, BulkEdit.move(entries, ids, categoryId, System.currentTimeMillis()))
    }

    // ---- Backup export / import ------------------------------------------------------------

    /**
     * The encrypted vault file, byte for byte. Nothing here is readable without the master key,
     * so it is safe to hand to Google Drive or any other storage.
     */
    fun backupBytes(): ByteArray = file.readBytes()

    /** Returns null if [bytes] is not a Pilatus vault file. */
    fun parseBackup(bytes: ByteArray): StoredVault? =
        try {
            parseStored(String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }

    /**
     * Opens a backup with the master key it was made with (which can differ from the current
     * one) and merges it into the open vault. Nothing existing is overwritten or removed.
     * Returns null if the master key is wrong.
     */
    suspend fun importBackup(backup: StoredVault, master: CharArray): ImportSummary? {
        val incoming: VaultData = try {
            val key = withContext(Dispatchers.Default) { Crypto.deriveKey(master, backup.salt, backup.iter) }
            try {
                VaultJson.decode(Crypto.open(key, backup.nonce, backup.data))
            } finally {
                key.fill(0)
            }
        } catch (e: Exception) {
            return null
        } finally {
            master.fill('\u0000')
        }
        return merge(incoming)
    }

    private fun merge(incoming: VaultData): ImportSummary {
        val r = VaultMerge.backup(categories, entries, incoming)
        commit(r.categories, r.entries)
        return ImportSummary(r.added, r.skipped, r.newCategories)
    }

    /** Adds the CSV rows to [categoryId]. Rows with the same name and login name already there are skipped. */
    fun importCsv(rows: List<CsvRow>, categoryId: String): ImportSummary {
        val r = VaultMerge.csv(categories, entries, rows, categoryId, System.currentTimeMillis())
        if (r.added > 0) commit(r.categories, r.entries)
        return ImportSummary(r.added, r.skipped)
    }

    // ---- Storage ---------------------------------------------------------------------------

    /** Re-encrypts everything with a fresh nonce, writes it, then updates what the UI shows. */
    private fun commit(newCategories: List<Category>, newEntries: List<Entry>) {
        val key = activeKey ?: throw IllegalStateException("The vault is locked.")
        val s = stored ?: throw IllegalStateException("The vault is not loaded.")
        val sealed = Crypto.seal(key, VaultJson.encode(VaultData(newCategories, newEntries)))
        val updated = StoredVault(s.iter, s.salt, sealed.nonce, sealed.data)
        writeFile(updated)
        stored = updated
        categories = newCategories
        entries = newEntries
    }

    private fun readFile(): StoredVault = parseStored(file.readText(Charsets.UTF_8))

    /** Reads the file format; also used on imported backups, so it checks the values are sane. */
    private fun parseStored(text: String): StoredVault {
        val o = JSONObject(text)
        require(o.getInt("v") == 1) { "Unsupported vault version." }
        val iter = o.getInt("iter")
        require(iter in 1_000..10_000_000) { "Unreasonable iteration count." }
        val salt = Base64.decode(o.getString("salt"), Base64.NO_WRAP)
        val nonce = Base64.decode(o.getString("nonce"), Base64.NO_WRAP)
        val data = Base64.decode(o.getString("data"), Base64.NO_WRAP)
        require(salt.size >= 8 && nonce.size == 12 && data.size >= 16) { "Malformed vault." }
        return StoredVault(iter, salt, nonce, data)
    }

    /** Writes to a temporary file first so a crash can never leave a half-written vault. */
    private fun writeFile(s: StoredVault) {
        val json = JSONObject()
            .put("v", 1)
            .put("kdf", "PBKDF2WithHmacSHA256")
            .put("iter", s.iter)
            .put("salt", Base64.encodeToString(s.salt, Base64.NO_WRAP))
            .put("nonce", Base64.encodeToString(s.nonce, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(s.data, Base64.NO_WRAP))
            .toString()
            .toByteArray(Charsets.UTF_8)

        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(json)
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw IOException("Could not save the vault.")
        }
    }

    companion object {
        /** Created on first run. Colors are ARGB. */
        val DEFAULT_CATEGORIES: List<Pair<String, Int>> = listOf(
            "Shopping" to 0xFFD35400.toInt(),
            "School" to 0xFF2E86C1.toInt(),
            "Mail" to 0xFFC0392B.toInt(),
            "Finance" to 0xFF1E8449.toInt(),
        )
    }
}
