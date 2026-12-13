package com.example.vaultkeeper

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private const val MIN_MASTER_LENGTH = 8

// ======================================================================================
// Root: decides which screen to show
// ======================================================================================

@Composable
fun VaultApp(manager: VaultManager, activity: MainActivity) {
    val auth: (String, () -> Unit) -> Unit = { reason, onOk -> activity.requireAuth(reason, onOk) }

    Box(Modifier.fillMaxSize()) {
        if (manager.status == VaultManager.Status.Unlocked) {
            when (val r = manager.route) {
                is VaultManager.Route.Categories -> CategoriesScreen(manager)
                is VaultManager.Route.Names -> NamesScreen(manager, r.categoryId, auth)
                is VaultManager.Route.Editor -> EntryScreen(manager, r.categoryId, r.entryId)
            }
        } else {
            UnlockScreen(manager, activity)
        }

        BackupFlow(manager, activity)

        val gate = manager.masterGate
        if (gate != null) MasterGateDialog(manager, gate)
    }
}

// ======================================================================================
// Shared pieces
// ======================================================================================

@Composable
private fun HeaderBar(
    title: String,
    color: Color,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(color)
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) HeaderAction("‹ Back", onBack) else Spacer(Modifier.width(8.dp))
        Text(
            title,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}

@Composable
private fun HeaderAction(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

private fun byName(a: String) = a.lowercase()

// ======================================================================================
// Unlock: master key, then fingerprint
// ======================================================================================

@Composable
private fun UnlockScreen(manager: VaultManager, activity: MainActivity) {
    val creating = manager.status == VaultManager.Status.Setup
    var master by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var noBiometricNotice by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        error = ""
        if (creating) {
            if (master.length < MIN_MASTER_LENGTH) {
                error = "Use at least $MIN_MASTER_LENGTH characters."
                return
            }
            if (master != confirm) {
                error = "The two master keys do not match."
                return
            }
        }
        busy = true
        val chars = master.toCharArray()
        scope.launch {
            try {
                val keyOk = if (creating) {
                    manager.createVault(chars)
                    true
                } else {
                    manager.checkMaster(chars)
                }
                if (!keyOk) {
                    busy = false
                    error = "Incorrect master key."
                    return@launch
                }
                if (Biometrics.isAvailable(activity)) {
                    Biometrics.prompt(activity, "Verify your fingerprint", "Open Pilatus") { passed ->
                        busy = false
                        master = ""
                        confirm = ""
                        if (passed) {
                            manager.finishUnlock()
                        } else {
                            manager.discardPending()
                            error = "Fingerprint not verified. Enter your master key to try again."
                        }
                    }
                } else {
                    busy = false
                    noBiometricNotice = true
                }
            } catch (e: Exception) {
                busy = false
                error = "Something went wrong. Please try again."
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.bg)) {
        HeaderBar("Pilatus", Palette.primary)

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("🔐", fontSize = 56.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (creating) {
                        "Create a master key. It protects everything you store, and it cannot be recovered if you forget it."
                    } else {
                        "Enter your master key, then confirm with your fingerprint."
                    },
                    textAlign = TextAlign.Center,
                    color = Palette.muted,
                )
                Spacer(Modifier.height(20.dp))

                OutlinedTextField(
                    value = master,
                    onValueChange = { master = it },
                    label = { Text(if (creating) "New master key" else "Master key") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = if (creating) ImeAction.Next else ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (!busy && master.isNotEmpty()) submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (creating) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        label = { Text("Confirm master key") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { if (!busy && master.isNotEmpty()) submit() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (error.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(error, color = Palette.danger, textAlign = TextAlign.Center)
                }

                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { submit() },
                    enabled = !busy && master.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                    } else {
                        Text(if (creating) "Create vault" else "Unlock", fontSize = 16.sp)
                    }
                }
            }
        }
    }

    if (noBiometricNotice) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("No fingerprint set up") },
            text = {
                Text(
                    "This phone has no fingerprint enrolled, so only the master key was checked. " +
                        "Add a fingerprint in your phone's Settings for two-step protection.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    noBiometricNotice = false
                    master = ""
                    confirm = ""
                    manager.finishUnlock()
                }) { Text("Continue") }
            },
        )
    }
}

@Composable
private fun MasterGateDialog(manager: VaultManager, gate: VaultManager.MasterGate) {
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!busy) manager.masterGate = null },
        title = { Text("Verify master key") },
        text = {
            Column {
                Text("${gate.reason}. No fingerprint is set up on this phone, so enter your master key instead.")
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Master key") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (wrong) {
                    Spacer(Modifier.height(8.dp))
                    Text("Incorrect master key.", color = Palette.danger)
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
                        val ok = manager.verifyMasterAgain(text.toCharArray())
                        busy = false
                        if (ok) {
                            manager.masterGate = null
                            gate.onOk()
                        } else {
                            wrong = true
                        }
                    }
                },
            ) { Text(if (busy) "Checking…" else "Verify") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { manager.masterGate = null }) { Text("Cancel") }
        },
    )
}

// ======================================================================================
// Main screen: categories, alphabetical, in colour
// ======================================================================================

@Composable
private fun CategoriesScreen(manager: VaultManager) {
    var manage by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<Category?>(null) }

    val sorted = manager.categories.sortedBy { byName(it.name) }
    val counts = manager.entries.groupingBy { it.categoryId }.eachCount()

    Column(Modifier.fillMaxSize().background(Palette.bg)) {
        HeaderBar("Categories", Palette.primary, actions = {
            HeaderAction(if (manage) "Done" else "Manage") { manage = !manage }
            HeaderAction("Lock") { manager.lock() }
        })

        LazyColumn(
            modifier = Modifier.weight(1f).navigationBarsPadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(sorted, key = { it.id }) { category ->
                val n = counts[category.id] ?: 0
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(category.color))
                        .clickable {
                            if (!manage) {
                                manager.route = VaultManager.Route.Names(category.id)
                            } else if (n > 0) {
                                info = "\"${category.name}\" still has $n ${if (n == 1) "name" else "names"}. " +
                                    "Delete or move them first."
                            } else {
                                toDelete = category
                            }
                        }
                        .padding(horizontal = 18.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(category.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "$n ${if (n == 1) "name" else "names"}",
                            color = Color.White.copy(alpha = 0.85f),
                        )
                    }
                    if (manage) {
                        Text(
                            if (n > 0) "In use" else "Delete",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black.copy(alpha = 0.25f))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    } else {
                        Text("›", color = Color.White, fontSize = 28.sp)
                    }
                }
            }
            item {
                OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().height(54.dp)) {
                    Text("+ Add category", fontWeight = FontWeight.Bold)
                }
            }
            item {
                OutlinedButton(
                    onClick = { manager.backupMenuOpen = true },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) {
                    Text("Backup & import", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (adding) {
        AddCategoryDialog(
            onDismiss = { adding = false },
            onAdd = { name, color ->
                val err = manager.addCategory(name, color)
                if (err == null) adding = false
                err
            },
        )
    }

    toDelete?.let { category ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete category") },
            text = { Text("Delete \"${category.name}\"?") },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    info = manager.deleteCategory(category.id)
                }) { Text("Delete", color = Palette.danger) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } },
        )
    }

    info?.let { message ->
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text("Cannot delete") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { info = null }) { Text("OK") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddCategoryDialog(onDismiss: () -> Unit, onAdd: (String, Int) -> String?) {
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(Palette.categoryColors[0]) }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New category") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 30) name = it },
                    label = { Text("Category name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (c in Palette.categoryColors) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .border(3.dp, if (c == color) Color.Black else Color.Transparent, CircleShape)
                                .clickable { color = c },
                        )
                    }
                }
                if (error.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(error, color = Palette.danger)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { error = onAdd(name, color) ?: "" }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ======================================================================================
// Names in one category, alphabetical. Opening a name needs the fingerprint again.
// ======================================================================================

@Composable
private fun NamesScreen(manager: VaultManager, categoryId: String, auth: (String, () -> Unit) -> Unit) {
    val category = manager.categories.find { it.id == categoryId }
    val color = category?.let { Color(it.color) } ?: Palette.primary
    val names = manager.entries.filter { it.categoryId == categoryId }.sortedBy { byName(it.name) }

    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var choosingCategory by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    // Only names that are still in this list count as selected.
    val chosen = selected.intersect(names.map { it.id }.toSet())
    val selecting = chosen.isNotEmpty()

    fun toggle(id: String) {
        selected = if (id in chosen) chosen - id else chosen + id
    }
    fun back() {
        manager.route = VaultManager.Route.Categories
    }
    BackHandler { if (selecting) selected = emptySet() else back() }

    Box(Modifier.fillMaxSize().background(Palette.bg)) {
        Column(Modifier.fillMaxSize()) {
            HeaderBar(
                title = if (selecting) "${chosen.size} selected" else category?.name ?: "Names",
                color = color,
                onBack = { if (selecting) selected = emptySet() else back() },
                actions = {
                    if (names.isNotEmpty()) {
                        if (chosen.size == names.size) {
                            HeaderAction("Clear") { selected = emptySet() }
                        } else {
                            HeaderAction("Select all") { selected = names.map { it.id }.toSet() }
                        }
                    }
                },
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (names.isEmpty()) {
                    item {
                        Text(
                            "Nothing saved in this category yet.",
                            color = Palette.muted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                        )
                    }
                }
                items(names, key = { it.id }) { entry ->
                    val isChosen = entry.id in chosen
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isChosen) color.copy(alpha = 0.12f).compositeOver(Color.White) else Color.White)
                            .border(1.dp, if (isChosen) color else Palette.border, RoundedCornerShape(12.dp))
                            .clickable {
                                // Once something is ticked, tapping a name ticks it too.
                                // Otherwise it opens the name, after the fingerprint check.
                                if (selecting) {
                                    toggle(entry.id)
                                } else {
                                    auth("Verify to view \"${entry.name}\"") {
                                        manager.route = VaultManager.Route.Editor(categoryId, entry.id)
                                    }
                                }
                            }
                            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = isChosen,
                            onCheckedChange = { toggle(entry.id) },
                            colors = CheckboxDefaults.colors(checkedColor = color),
                        )
                        Text(
                            entry.name,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        Text("🔒", fontSize = 14.sp)
                    }
                }
            }
        }

        if (selecting) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.White)
                    .navigationBarsPadding()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = { choosingCategory = true },
                    modifier = Modifier.weight(1f).height(50.dp),
                ) { Text("Change category", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = { confirmDelete = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.danger),
                    modifier = Modifier.weight(1f).height(50.dp),
                ) { Text("Delete ${chosen.size}", fontWeight = FontWeight.Bold) }
            }
        } else {
            ExtendedFloatingActionButton(
                onClick = { manager.route = VaultManager.Route.Editor(categoryId, null) },
                containerColor = color,
                contentColor = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp),
            ) {
                Text("+ Add name", fontWeight = FontWeight.Bold)
            }
        }
    }

    if (confirmDelete) {
        val n = chosen.size
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (n == 1) "Delete 1 name?" else "Delete $n names?") },
            text = { Text("They will be removed for good, with everything stored in them. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    try {
                        manager.deleteEntries(chosen)
                        selected = emptySet()
                    } catch (e: Exception) {
                        problem = "Could not delete. Nothing was changed. Please try again."
                    }
                }) { Text("Delete", color = Palette.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }

    if (choosingCategory) {
        val others = manager.categories.filter { it.id != categoryId }.sortedBy { byName(it.name) }
        val n = chosen.size
        AlertDialog(
            onDismissRequest = { choosingCategory = false },
            title = { Text(if (n == 1) "Move 1 name to…" else "Move $n names to…") },
            text = {
                if (others.isEmpty()) {
                    Text("There is no other category yet. Add one on the main screen first.")
                } else {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (c in others) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(c.color))
                                    .clickable {
                                        choosingCategory = false
                                        try {
                                            manager.moveEntries(chosen, c.id)
                                            selected = emptySet()
                                        } catch (e: Exception) {
                                            problem = "Could not move. Nothing was changed. Please try again."
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                            ) {
                                Text(c.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { choosingCategory = false }) { Text("Cancel") } },
        )
    }

    problem?.let { message ->
        AlertDialog(
            onDismissRequest = { problem = null },
            title = { Text("Something went wrong") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { problem = null }) { Text("OK") } },
        )
    }
}

// ======================================================================================
// One name: view, edit, save, delete
// ======================================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryScreen(manager: VaultManager, categoryId: String, entryId: String?) {
    val existing = remember(entryId) { manager.entries.find { it.id == entryId } }

    var name by remember { mutableStateOf(existing?.name ?: "") }
    var loginName by remember { mutableStateOf(existing?.loginName ?: "") }
    var password by remember { mutableStateOf(existing?.password ?: "") }
    val notes = remember { mutableStateListOf<KeyValue>().also { list -> existing?.let { list.addAll(it.notes) } } }
    var paragraph by remember { mutableStateOf(existing?.paragraph ?: "") }
    var catId by remember { mutableStateOf(existing?.categoryId ?: categoryId) }
    var showPassword by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun signature(): String = listOf(name, loginName, password, notes.toList(), paragraph, catId).toString()
    val initial = remember { signature() }
    val dirty = signature() != initial

    val color = manager.categories.find { it.id == catId }?.let { Color(it.color) } ?: Palette.primary

    fun leave() {
        manager.route = VaultManager.Route.Names(categoryId)
    }
    fun back() {
        if (dirty) confirmDiscard = true else leave()
    }
    BackHandler { back() }

    fun save() {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            error = "Enter a name for this login."
            return
        }
        try {
            manager.saveEntry(
                Entry(
                    id = existing?.id ?: newId(),
                    categoryId = catId,
                    name = trimmed,
                    loginName = loginName.trim(),
                    password = password,
                    notes = notes.filter { it.key.isNotBlank() || it.value.isNotBlank() },
                    paragraph = paragraph,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            manager.route = VaultManager.Route.Names(catId)
        } catch (e: Exception) {
            error = "Could not save. Please try again."
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.bg)) {
        HeaderBar(if (existing != null) "Edit name" else "New name", color, onBack = { back() })

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(16.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; error = "" },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = loginName,
                onValueChange = { loginName = it },
                label = { Text("Login name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    TextButton(onClick = { showPassword = !showPassword }) { Text(if (showPassword) "Hide" else "Show") }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            SectionLabel("Category")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (c in manager.categories.sortedBy { byName(it.name) }) {
                    val chipColor = Color(c.color)
                    val selected = c.id == catId
                    Text(
                        c.name,
                        color = if (selected) Color.White else chipColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (selected) chipColor else Color.Transparent)
                            .border(2.dp, chipColor, RoundedCornerShape(18.dp))
                            .clickable { catId = c.id }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }

            SectionLabel("Notes (key / value)")
            for (i in notes.indices) {
                val note = notes[i]
                key(note.id) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = note.key,
                            onValueChange = { notes[i] = note.copy(key = it) },
                            label = { Text("Key") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = note.value,
                            onValueChange = { notes[i] = note.copy(value = it) },
                            label = { Text("Value") },
                            singleLine = true,
                            modifier = Modifier.weight(1.3f),
                        )
                        TextButton(onClick = { notes.removeAt(i) }) { Text("✕", color = Palette.danger) }
                    }
                }
            }
            TextButton(onClick = { notes.add(KeyValue(newId(), "", "")) }) {
                Text("+ Add note", color = color, fontWeight = FontWeight.Bold)
            }

            SectionLabel("Paragraph notes")
            OutlinedTextField(
                value = paragraph,
                onValueChange = { paragraph = it },
                label = { Text("Anything else worth remembering") },
                minLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )

            if (error.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(error, color = Palette.danger)
            }

            Spacer(Modifier.height(24.dp))
            Button(
                onClick = { save() },
                colors = ButtonDefaults.buttonColors(containerColor = color),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Save", fontSize = 16.sp, fontWeight = FontWeight.Bold) }

            if (existing != null) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Delete", color = Palette.danger, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("You have unsaved changes.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    leave()
                }) { Text("Discard", color = Palette.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } },
        )
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this name?") },
            text = { Text("\"${existing.name}\" and everything stored with it will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    manager.deleteEntry(existing.id)
                    manager.route = VaultManager.Route.Names(existing.categoryId)
                }) { Text("Delete", color = Palette.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        color = Palette.muted,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
    )
}
