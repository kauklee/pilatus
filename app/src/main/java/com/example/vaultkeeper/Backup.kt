package com.example.vaultkeeper

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_FILE_BYTES = 20 * 1024 * 1024

private fun backupFileName(): String =
    "Pilatus-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".vkbackup"

private fun readUri(activity: MainActivity, uri: Uri): ByteArray? {
    return try {
        activity.contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            var tooBig = false
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_FILE_BYTES) {
                    tooBig = true
                    break
                }
                out.write(buffer, 0, n)
            }
            if (tooBig) null else out.toByteArray()
        }
    } catch (e: Exception) {
        null
    }
}

private fun entriesText(n: Int) = "$n ${if (n == 1) "entry" else "entries"}"

private fun summaryText(s: VaultManager.ImportSummary, skippedReason: String): String {
    val sb = StringBuilder("Imported ${entriesText(s.added)}.")
    if (s.newCategories > 0) {
        sb.append(" Created ${s.newCategories} new ${if (s.newCategories == 1) "group" else "groups"}.")
    }
    if (s.skipped > 0) sb.append(" Skipped ${s.skipped} $skippedReason.")
    return sb.toString()
}

/**
 * Backup and import. Files go through Android's own file picker, so Google Drive (and
 * Downloads, USB storage, ...) are offered automatically when the Drive app is installed.
 * No Google sign-in or API key is needed inside Pilatus.
 *
 * This stays composed at the top level so a picker result is never lost.
 */
@Composable
fun BackupFlow(manager: VaultManager, activity: MainActivity) {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var pendingBackup by remember { mutableStateOf<VaultManager.StoredVault?>(null) }
    var pendingCsv by remember { mutableStateOf<CsvParseResult?>(null) }

    // Never keep decrypted CSV rows around once the vault locks.
    LaunchedEffect(manager.status) {
        if (manager.status != VaultManager.Status.Unlocked) {
            pendingBackup = null
            pendingCsv = null
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        activity.endPicker()
        if (uri != null) {
            scope.launch {
                message = try {
                    val bytes = manager.backupBytes()
                    withContext(Dispatchers.IO) {
                        val out = activity.contentResolver.openOutputStream(uri, "wt")
                            ?: throw IOException("Cannot open the file.")
                        out.use { it.write(bytes) }
                    }
                    "Backup saved. It is encrypted with AES-256 and can only be opened with your master key " +
                        "(the one you use now). Restore it with \"Import encrypted backup\"."
                } catch (e: Exception) {
                    "Could not save the backup. Please try again."
                }
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        activity.endPicker()
        if (uri != null) {
            scope.launch {
                val bytes = withContext(Dispatchers.IO) { readUri(activity, uri) }
                val parsed = if (bytes == null) null else manager.parseBackup(bytes)
                if (parsed == null) {
                    message = "That file is not a Pilatus backup (or it could not be read)."
                } else if (manager.status != VaultManager.Status.Unlocked) {
                    message = "Pilatus locked while the file picker was open. Unlock it and try again."
                } else {
                    pendingBackup = parsed
                }
            }
        }
    }

    val importCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        activity.endPicker()
        if (uri != null) {
            scope.launch {
                val bytes = withContext(Dispatchers.IO) { readUri(activity, uri) }
                if (bytes == null) {
                    message = "That file could not be read."
                } else {
                    val result = Csv.parse(String(bytes, Charsets.UTF_8))
                    if (result.rows.isEmpty()) {
                        message = "No entries found. Each line should look like:\n" +
                            "entry, login name, password, key:value, key:value, notes"
                    } else if (manager.status != VaultManager.Status.Unlocked) {
                        message = "Pilatus locked while the file picker was open. Unlock it and try again."
                    } else {
                        pendingCsv = result
                    }
                }
            }
        }
    }

    if (manager.backupMenuOpen) {
        AlertDialog(
            onDismissRequest = { manager.backupMenuOpen = false },
            title = { Text("Backup & import") },
            text = {
                Column {
                    Text(
                        "A file picker opens next. To use Google Drive, open the picker's menu (top left) and choose Drive.",
                        color = Palette.muted,
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            manager.backupMenuOpen = false
                            activity.requireAuth("Verify to export your vault") {
                                activity.beginPicker()
                                exportLauncher.launch(backupFileName())
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Export encrypted backup") }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            manager.backupMenuOpen = false
                            activity.beginPicker()
                            importBackupLauncher.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Import encrypted backup") }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            manager.backupMenuOpen = false
                            activity.beginPicker()
                            importCsvLauncher.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Import from CSV file") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { manager.backupMenuOpen = false }) { Text("Close") } },
        )
    }

    pendingBackup?.let { backup ->
        BackupKeyDialog(
            manager = manager,
            backup = backup,
            onCancel = { pendingBackup = null },
            onFinished = { text ->
                pendingBackup = null
                message = text
            },
        )
    }

    pendingCsv?.let { parsed ->
        CsvImportDialog(
            manager = manager,
            parsed = parsed,
            onCancel = { pendingCsv = null },
            onFinished = { text ->
                pendingCsv = null
                message = text
            },
        )
    }

    message?.let { msg ->
        AlertDialog(
            onDismissRequest = { message = null },
            title = { Text("Backup & import") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun BackupKeyDialog(
    manager: VaultManager,
    backup: VaultManager.StoredVault,
    onCancel: () -> Unit,
    onFinished: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text("Import backup") },
        text = {
            Column {
                Text(
                    "Enter the master key this backup was made with. It can differ from your current one. " +
                        "Entries already in this vault are kept, and nothing is overwritten.",
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Backup's master key") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (wrong) {
                    Spacer(Modifier.height(8.dp))
                    Text("Incorrect master key for this backup.", color = Palette.danger)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && text.isNotEmpty(),
                onClick = {
                    busy = true
                    wrong = false
                    scope.launch {
                        try {
                            val summary = manager.importBackup(backup, text.toCharArray())
                            busy = false
                            if (summary == null) {
                                wrong = true
                            } else {
                                onFinished(summaryText(summary, "already in this vault"))
                            }
                        } catch (e: Exception) {
                            busy = false
                            onFinished("Could not import the backup. Make sure Pilatus is unlocked and try again.")
                        }
                    }
                },
            ) { Text(if (busy) "Importing…" else "Import") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onCancel) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CsvImportDialog(
    manager: VaultManager,
    parsed: CsvParseResult,
    onCancel: () -> Unit,
    onFinished: (String) -> Unit,
) {
    var categoryId by remember { mutableStateOf<String?>(null) }
    val count = parsed.rows.size

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Import from CSV") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Found $count ${if (count == 1) "entry" else "entries"} to import.", fontWeight = FontWeight.SemiBold)
                if (parsed.skippedNoName > 0) {
                    Text(
                        "${parsed.skippedNoName} ${if (parsed.skippedNoName == 1) "line was" else "lines were"} " +
                            "ignored because there is no entry.",
                        color = Palette.muted,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "A CSV file holds your passwords as plain text. Delete it from your phone and from " +
                        "Drive once you have imported it.",
                    color = Palette.danger,
                )
                Spacer(Modifier.height(16.dp))
                Text("Import into which group?", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (c in manager.categories.sortedBy { it.name.lowercase() }) {
                        val chipColor = Color(c.color)
                        val selected = c.id == categoryId
                        Text(
                            c.name,
                            color = if (selected) Color.White else chipColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (selected) chipColor else Color.Transparent)
                                .border(2.dp, chipColor, RoundedCornerShape(18.dp))
                                .clickable { categoryId = c.id }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = categoryId != null,
                onClick = {
                    categoryId?.let { id ->
                        try {
                            val summary = manager.importCsv(parsed.rows, id)
                            onFinished(summaryText(summary, "already there (same entry and login name)"))
                        } catch (e: Exception) {
                            onFinished("Could not import the CSV file. Make sure Pilatus is unlocked and try again.")
                        }
                    }
                },
            ) { Text("Import") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
