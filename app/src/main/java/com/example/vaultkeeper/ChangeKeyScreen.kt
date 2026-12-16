package com.example.vaultkeeper

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Change the master key. Three checks must pass:
 *   1. the current master key,
 *   2. the six-digit code for this month (YYYYMM, e.g. 202612),
 *   3. the fingerprint.
 * Then the whole vault is re-encrypted under the new master key.
 */
@Composable
internal fun ChangeKeyScreen(manager: VaultManager, auth: (String, () -> Unit) -> Unit) {
    var current by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var newKey by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var done by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun leave() {
        manager.route = VaultManager.Route.Categories
    }

    BackHandler(enabled = !busy) { leave() }

    fun submit() {
        error = ""
        val today = LocalDate.now()
        val expected = KeyChange.codeFor(today.year, today.monthValue)
        val problem = KeyChange.check(code, expected, current, newKey, confirm, MIN_MASTER_LENGTH)
        if (problem != null) {
            error = problem
            return
        }
        busy = true
        scope.launch {
            // 1. Current master key.
            val keyOk = try {
                manager.verifyMasterAgain(current.toCharArray())
            } catch (e: Exception) {
                false
            }
            if (!keyOk) {
                busy = false
                error = "The current master key is not correct."
                return@launch
            }
            busy = false

            // 3. Fingerprint (or the master key again on a phone with no fingerprint set up).
            auth("Verify to change your master key") {
                busy = true
                scope.launch {
                    val changed = try {
                        manager.changeMasterKey(newKey.toCharArray())
                    } catch (e: Exception) {
                        false
                    }
                    busy = false
                    if (changed) {
                        current = ""
                        code = ""
                        newKey = ""
                        confirm = ""
                        done = true
                    } else {
                        error = "The master key could not be changed. Your old master key still works."
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.bg)) {
        HeaderBar("Change master key", Palette.primary, onBack = if (busy) null else ({ leave() }))

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text(
                "Enter your current master key and this month's six-digit code (the year and month as " +
                    "numbers, YYYYMM), then choose a new master key. You will be asked for your fingerprint " +
                    "before it is changed.",
                color = Palette.muted,
            )
            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = current,
                onValueChange = { current = it },
                label = { Text("Current master key") },
                singleLine = true,
                enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { v -> if (v.length <= 6 && v.all { it in '0'..'9' }) code = v },
                label = { Text("Six-digit code (YYYYMM)") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = newKey,
                onValueChange = { newKey = it },
                label = { Text("New master key") },
                supportingText = { Text("At least $MIN_MASTER_LENGTH characters") },
                singleLine = true,
                enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = confirm,
                onValueChange = { confirm = it },
                label = { Text("Confirm new master key") },
                singleLine = true,
                enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )

            if (error.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(error, color = Palette.danger)
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { submit() },
                enabled = !busy && current.isNotEmpty() && code.isNotEmpty() && newKey.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Text("Verify and change", fontSize = 16.sp)
                }
            }
        }
    }

    if (done) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Master key changed") },
            text = {
                Text(
                    "Use your new master key from now on. Backups you exported earlier still need the " +
                        "master key they were made with; export a new backup to use the new one.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    done = false
                    leave()
                }) { Text("OK") }
            },
        )
    }
}
