package com.prism.music.ui.screens

import com.prism.music.R
import com.prism.music.tr
import com.prism.music.ui.components.PrismButton
import com.prism.music.ui.components.PrismOutlinedButton
import com.prism.music.ui.components.PrismSwitch
import com.prism.music.ui.components.PrismTextButton
import com.prism.music.ui.theme.PrismIcons
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.prism.music.custom.AiSecretCipher
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.obsidian.ObsidianTextField
import kotlinx.coroutines.launch
import java.io.File

private fun backupName() = tr(R.string.prism_backup) + java.text.SimpleDateFormat(tr(R.string.yyyy_mm_dd), java.util.Locale.US).format(java.util.Date()) + ".zip"

private fun sizeText(bytes: Long) = when {
    bytes >= 1_073_741_824L -> tr(R.string.t_1f_gb).format(bytes / 1_073_741_824.0)
    else -> tr(R.string.t_0f_mb).format(maxOf(bytes, 1_048_576L) / 1_048_576.0)
}

/**
 * Backing up: asks whether the downloaded audio goes in too, then where to save the file.
 * [onDone] gets whether the backup was written.
 */
@Composable
fun rememberBackupFlow(onDone: (Boolean) -> Unit = {}): () -> Unit {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // What goes in (#149): everything but the downloaded audio, as before; any part can stay out (to share your settings
    // without your listening or your sign-in).
    var parts by remember { mutableStateOf(com.prism.music.data.BackupPart.entries.toSet() - com.prism.music.data.BackupPart.DOWNLOADS) }
    var includeAiApiKeys by remember { mutableStateOf(false) }
    var aiKeysPassphrase by remember { mutableStateOf("") }
    var showBackupPassphrase by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val passphraseToUse = aiKeysPassphrase.takeIf { includeAiApiKeys && it.length >= AiSecretCipher.MIN_PASSPHRASE_LENGTH }
        aiKeysPassphrase = ""
        showBackupPassphrase = false
        if (uri == null) { onDone(false); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = runCatching { c.backup.export(uri, parts, includeAiApiKeys = includeAiApiKeys, aiKeysPassphrase = passphraseToUse) }
            busy = false
            com.prism.music.ui.components.NoctToast.show(context, r.exceptionOrNull()?.let { tr(R.string.backup_failed, it.message) } ?: tr(R.string.backed_up))
            onDone(r.isSuccess)
        }
    }
    if (asking) {
        var size by remember { mutableLongStateOf(0L) }
        LaunchedEffect(parts, includeAiApiKeys) {
            size = c.backup.estimate(parts, includeAiApiKeys = includeAiApiKeys)
        }
        com.prism.music.ui.components.NoctAlertDialog(
            onDismissRequest = { asking = false; aiKeysPassphrase = ""; showBackupPassphrase = false },
            title = { Text(tr(R.string.back_up_prism)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(tr(R.string.pick_what_goes_into_the_file), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(6.dp))
                    com.prism.music.data.BackupPart.entries.forEach { part ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                        ) {
                            PrismCheck(part in parts, label = part.label) { on -> parts = if (on) parts + part else parts - part }
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                Text(part.label, style = MaterialTheme.typography.bodyLarge)
                                Text(part.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider(thickness = 0.75.dp, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.05f))
                    Spacer(Modifier.height(6.dp))

                    // AI API 키 포함 옵션 (기본값 OFF · 보안 안내 문구)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(role = Role.Checkbox) { includeAiApiKeys = !includeAiApiKeys }
                            .padding(vertical = 4.dp)
                            .testTag("backup_include_ai_keys_checkbox"),
                    ) {
                        PrismCheck(
                            checked = includeAiApiKeys,
                            label = com.prism.music.trBi("AI API 키 포함", "Include AI API keys"),
                        ) { on -> includeAiApiKeys = on }
                        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                            Text(
                                text = com.prism.music.trBi("AI API 키 포함", "Include AI API keys"),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = if (includeAiApiKeys) {
                                    com.prism.music.trBi(
                                        "다른 기기나 재설치 후에도 복원할 수 있도록 아래 비밀번호로 API 키를 암호화해 백업에 포함합니다.",
                                        "Encrypts your API keys with the passphrase below so they can be restored on another device or after reinstall.",
                                    )
                                } else {
                                    com.prism.music.trBi(
                                        "기본 꺼짐 · 보안을 위해 API 키는 제외됩니다. 키가 없는 백업을 복원해도 현재 기기의 기존 API 키는 안전하게 유지됩니다.",
                                        "Off by default · API keys are excluded for safety. Restoring a backup without keys preserves existing keys on this device.",
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (includeAiApiKeys) {
                        Spacer(Modifier.height(6.dp))
                        ObsidianTextField(
                            value = aiKeysPassphrase,
                            onValueChange = { aiKeysPassphrase = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("backup_ai_keys_passphrase_input"),
                            placeholder = com.prism.music.trBi(
                                "백업 암호화 비밀번호 (최소 ${AiSecretCipher.MIN_PASSPHRASE_LENGTH}자)",
                                "Backup encryption passphrase (min ${AiSecretCipher.MIN_PASSPHRASE_LENGTH} chars)",
                            ),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            visualTransformation = if (showBackupPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                            trailing = {
                                Text(
                                    text = if (showBackupPassphrase) com.prism.music.trBi("숨기기", "Hide") else com.prism.music.trBi("보기", "Show"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .clickable { showBackupPassphrase = !showBackupPassphrase }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                )
                            },
                        )
                        if (aiKeysPassphrase.isNotEmpty() && aiKeysPassphrase.length < AiSecretCipher.MIN_PASSPHRASE_LENGTH) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = com.prism.music.trBi(
                                    "비밀번호는 최소 ${AiSecretCipher.MIN_PASSPHRASE_LENGTH}자 이상 입력해 주세요.",
                                    "Enter at least ${AiSecretCipher.MIN_PASSPHRASE_LENGTH} characters.",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Text(
                        tr(R.string.about_2, sizeText(size)) +
                            (if (com.prism.music.data.BackupPart.ACCOUNTS in parts) tr(R.string.keep_it_private_it_can_sign) else "") +
                            (if (includeAiApiKeys) com.prism.music.trBi(" AI API 키는 설정한 비밀번호로 암호화되며, 복원 시 이 비밀번호가 필요합니다.", " Your AI API keys are encrypted with this passphrase; you'll need it when restoring.") else ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                val passphraseValid = !includeAiApiKeys || aiKeysPassphrase.length >= AiSecretCipher.MIN_PASSPHRASE_LENGTH
                PrismTextButton(
                    onClick = { asking = false; save.launch(backupName()) },
                    enabled = (parts.isNotEmpty() || includeAiApiKeys) && passphraseValid,
                ) { Text(tr(R.string.choose_where)) }
            },
            dismissButton = { PrismTextButton(onClick = { asking = false; aiKeysPassphrase = ""; showBackupPassphrase = false }) { Text(tr(R.string.cancel)) } },
        )
    }
    if (busy) WorkingDialog(tr(R.string.backing_up))
    return { asking = true }
}

/** Restoring: pick a backup, confirm, and Prism restarts with it. */
@Composable
fun rememberRestoreFlow(): () -> Unit {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<android.net.Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked = it }
    picked?.let { uri ->
        // What the file holds: only those parts are replaced (#149); the rest stays as it is here.
        val parts by androidx.compose.runtime.produceState<Set<com.prism.music.data.BackupPart>?>(null, uri) { value = c.backup.partsOf(uri) }
        val hasPortableSecrets by androidx.compose.runtime.produceState(false, uri) { value = c.backup.hasPortableAiSecrets(uri) }
        var restorePassphrase by remember(uri) { mutableStateOf("") }
        var showRestorePassphrase by remember(uri) { mutableStateOf(false) }
        com.prism.music.ui.components.NoctAlertDialog(
            onDismissRequest = { picked = null; restorePassphrase = "" },
            title = { Text(tr(R.string.restore_this_backup)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        parts?.let { p ->
                            tr(R.string.it_holds_parts, com.prism.music.data.looks.LookLabels.listed(com.prism.music.data.BackupPart.entries.filter { it in p }.map { it.label }))
                        } ?: tr(R.string.prism_s_library_history_and_settings),
                    )
                    if (hasPortableSecrets) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = com.prism.music.trBi(
                                "암호화된 AI API 키가 포함되어 있습니다. 백업 시 설정한 비밀번호를 입력하거나, 비워 두면 API 키를 제외하고 복원합니다.",
                                "Includes encrypted AI API keys. Enter the backup passphrase to restore them, or leave blank to skip API keys.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        ObsidianTextField(
                            value = restorePassphrase,
                            onValueChange = { restorePassphrase = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("restore_ai_keys_passphrase_input"),
                            placeholder = com.prism.music.trBi("백업 비밀번호 (선택)", "Backup passphrase (optional)"),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            visualTransformation = if (showRestorePassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                            trailing = {
                                Text(
                                    text = if (showRestorePassphrase) com.prism.music.trBi("숨기기", "Hide") else com.prism.music.trBi("보기", "Show"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .clickable { showRestorePassphrase = !showRestorePassphrase }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                )
                            },
                        )
                    }
                }
            },
            confirmButton = {
                PrismTextButton(onClick = {
                    val passphraseToUse = restorePassphrase.takeIf { hasPortableSecrets && it.isNotEmpty() }
                    restorePassphrase = ""
                    picked = null
                    busy = true
                    scope.launch {
                        // Only comes back if it failed; on success Prism restarts.
                        runCatching { c.backup.restore(uri, aiKeysPassphrase = passphraseToUse) }.onFailure {
                            busy = false
                            com.prism.music.ui.components.NoctToast.show(context, tr(R.string.couldn_t_restore, it.message), longDuration = true)
                        }
                    }
                }) { Text(tr(R.string.restore)) }
            },
            dismissButton = { PrismTextButton(onClick = { picked = null; restorePassphrase = "" }) { Text(tr(R.string.cancel)) } },
        )
    }
    if (busy) WorkingDialog(tr(R.string.restoring))
    return { open.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
}

@Composable
private fun WorkingDialog(text: String) {
    com.prism.music.ui.components.NoctAlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.prism.music.ui.components.PrismSpinner(Modifier.size(24.dp), stroke = 2.5.dp)
                Spacer(Modifier.width(16.dp))
                Text(text)
            }
        },
    )
}

/** On the welcome screen, for a fresh install coming from a backup. */
@Composable
fun WelcomeRestoreButton() {
    val restore = rememberRestoreFlow()
    PrismTextButton(onClick = restore, Modifier.fillMaxWidth()) { Text(tr(R.string.restore_from_a_backup), color = Color.White.copy(alpha = 0.8f)) }
}

/**
 * The new Prism is signed with a new key, so Android can't install it over this one. Three steps:
 * back up, keep the new Prism somewhere safe, uninstall this one; then open the saved file and restore.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewSignatureSheet(version: String, apk: File, onDismiss: () -> Unit) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backedUp by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val backup = rememberBackupFlow { if (it) backedUp = true }
    val saveApk = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        if (uri != null) scope.launch {
            runCatching { c.updates.saveApk(apk, uri) }
                .onSuccess { saved = true }
                .onFailure { Toast.makeText(context, tr(R.string.couldn_t_save_it, it.message), Toast.LENGTH_LONG).show() }
        }
    }
    com.prism.music.ui.components.PrismSheet(onDismiss = onDismiss) { _ ->
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(tr(R.string.moving_to_prism, version), style = MaterialTheme.typography.titleLarge)
            Text(
                tr(R.string.from_prism_is_signed_with_its_all, version),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Step(1, tr(R.string.back_up), tr(R.string.save_a_backup_downloads_is_a), backedUp) { backup() }
            Step(2, tr(R.string.save_the_new_prism), tr(R.string.keep_prism_apk_next_to_it, version), saved) { saveApk.launch(tr(R.string.prism_apk, version)) }
            Step(3, tr(R.string.uninstall_this_prism), tr(R.string.then_open_prism_apk_from_your, version), false, enabled = backedUp && saved) {
                runCatching { context.startActivity(c.updates.uninstallIntent()) }.onFailure {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}")))
                }
            }
            Text(
                tr(R.string.when_the_new_prism_opens_tap),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Step(n: Int, title: String, detail: String, done: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("$n. $title", style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        if (done) Icon(PrismIcons.Check, tr(R.string.done), tint = MaterialTheme.colorScheme.primary)
        else if (n == 3) PrismButton(onClick = onClick, enabled = enabled) { Text(tr(R.string.uninstall)) }
        else PrismOutlinedButton(onClick = onClick, enabled = enabled) { Text(if (n == 1) tr(R.string.back_up) else tr(R.string.save)) }
    }
}
