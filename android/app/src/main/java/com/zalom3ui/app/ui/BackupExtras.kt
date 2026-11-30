package com.zalom3ui.app.ui

import android.net.Uri
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.backup.BackupCategory
import com.zalom3ui.app.backup.BackupException
import com.zalom3ui.app.backup.BackupFormat
import com.zalom3ui.app.backup.BackupJobs
import com.zalom3ui.app.backup.BackupManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings → Extras → Backup: an encrypted copy of the login, messages and settings in one file, and restoring it.
 * Nothing happens until the user taps a row. [onResumeCore] restarts the on-phone core and the screen's connection
 * after a backup, which stops the core for a moment to copy its files.
 */
fun backupExtrasItems(onResumeCore: () -> Unit = {}): List<@Composable () -> Unit> = listOf(
    { BackupNowRow(onResumeCore) },
    { RestoreRow() },
)

// The two rows are separate composables in one list; what they share lives here.
private object BackupUi {
    var flow by mutableStateOf<BackupFlow>(BackupFlow.Idle)
    var pickRestore by mutableStateOf(false)
}

private sealed interface BackupFlow {
    data object Idle : BackupFlow

    /** Password and what to include; [Uri] is not chosen yet. */
    data object BackupOptions : BackupFlow

    class Running(val title: String, val done: Long, val total: Long) : BackupFlow

    class Message(val title: String, val text: String) : BackupFlow

    class RestorePassword(val uri: Uri, val error: String? = null) : BackupFlow

    class RestoreConfirm(val uri: Uri, val password: String, val manifest: BackupManifest) : BackupFlow
}

@Composable
private fun BackupNowRow(onResumeCore: () -> Unit) {
    val context = LocalContext.current
    val last = remember(BackupUi.flow) { BackupJobs.lastBackupMs(context) }
    ListItem(
        modifier = Modifier.clickable { BackupUi.flow = BackupFlow.BackupOptions },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Backup, null) },
        headlineContent = { Text("Back up now") },
        supportingContent = {
            Text(
                "Login, messages and settings in one password-protected file" +
                    if (last > 0) "\nLast backup: ${formatWhen(context, last)}" else "",
            )
        },
    )
    BackupHost(onResumeCore)
}

@Composable
private fun RestoreRow() {
    ListItem(
        modifier = Modifier.clickable { BackupUi.pickRestore = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Restore, null) },
        headlineContent = { Text("Restore from backup") },
        supportingContent = { Text("Replaces what is on this phone with a backup file") },
    )
}

/** Holds the file pickers, the running job and every dialog of the flow. Composed once, by the first row. */
@Composable
private fun BackupHost(onResumeCore: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    // Kept out of the dialog state objects so a rotation does not matter more than it must; cleared after use.
    var backupPassword by remember { mutableStateOf("") }
    var backupOptional by remember { mutableStateOf(emptySet<BackupCategory>()) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) {
            BackupUi.flow = BackupFlow.Idle
            return@rememberLauncherForActivityResult
        }
        val pw = backupPassword.toCharArray()
        BackupUi.flow = BackupFlow.Running("Backing up", 0, 0)
        job = scope.launch {
            try {
                BackupJobs.backup(context, uri, pw, backupOptional) { d, t -> BackupUi.flow = BackupFlow.Running("Backing up", d, t) }
                BackupUi.flow = BackupFlow.Message("Backup saved", "Keep the file and the password somewhere safe. Without the password it cannot be opened.")
            } catch (e: CancellationException) {
                BackupUi.flow = BackupFlow.Message("Backup cancelled", "No file was kept.")
            } catch (e: Exception) {
                BackupUi.flow = BackupFlow.Message("Backup failed", e.message ?: "Something went wrong.")
            } finally {
                pw.fill(' ')
                backupPassword = ""
                withContext(NonCancellable + Dispatchers.Main) { onResumeCore() }
            }
        }
    }

    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        BackupUi.flow = if (uri == null) BackupFlow.Idle else BackupFlow.RestorePassword(uri)
    }
    LaunchedEffect(BackupUi.pickRestore) {
        if (BackupUi.pickRestore) {
            BackupUi.pickRestore = false
            opener.launch(arrayOf("*/*"))
        }
    }

    when (val f = BackupUi.flow) {
        BackupFlow.Idle -> Unit
        BackupFlow.BackupOptions -> BackupOptionsDialog(
            onDismiss = { BackupUi.flow = BackupFlow.Idle },
            onChoose = { pw, optional ->
                backupPassword = pw
                backupOptional = optional
                saver.launch("zaloo-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + "." + BackupFormat.EXTENSION)
            },
        )
        is BackupFlow.Running -> AlertDialog(
            onDismissRequest = {},
            title = { Text(f.title) },
            text = {
                Column {
                    if (f.total > 0) {
                        LinearProgressIndicator(progress = { (f.done.toFloat() / f.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text("${Formatter.formatShortFileSize(context, f.done)} of ${Formatter.formatShortFileSize(context, f.total)}")
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = { TextButton(onClick = { job?.cancel() }) { Text("Cancel") } },
        )
        is BackupFlow.Message -> AlertDialog(
            onDismissRequest = { BackupUi.flow = BackupFlow.Idle },
            title = { Text(f.title) },
            text = { Text(f.text) },
            confirmButton = { TextButton(onClick = { BackupUi.flow = BackupFlow.Idle }) { Text("OK") } },
        )
        is BackupFlow.RestorePassword -> RestorePasswordDialog(
            error = f.error,
            onDismiss = { BackupUi.flow = BackupFlow.Idle },
            onContinue = { pw ->
                BackupUi.flow = BackupFlow.Running("Checking the backup", 0, 0)
                scope.launch {
                    BackupUi.flow = try {
                        val chars = pw.toCharArray()
                        val manifest = try {
                            BackupJobs.inspect(context, f.uri, chars)
                        } finally {
                            chars.fill(' ')
                        }
                        BackupFlow.RestoreConfirm(f.uri, pw, manifest)
                    } catch (e: BackupException.WrongPasswordOrDamaged) {
                        BackupFlow.RestorePassword(f.uri, e.message)
                    } catch (e: BackupException) {
                        BackupFlow.Message("Cannot restore", e.message.orEmpty())
                    } catch (e: Exception) {
                        BackupFlow.Message("Cannot restore", e.message ?: "The file could not be read.")
                    }
                }
            },
        )
        is BackupFlow.RestoreConfirm -> RestoreConfirmDialog(
            manifest = f.manifest,
            onDismiss = { BackupUi.flow = BackupFlow.Idle },
            onRestore = {
                BackupUi.flow = BackupFlow.Running("Restoring", 0, 0)
                job = scope.launch {
                    val chars = f.password.toCharArray()
                    try {
                        BackupJobs.restore(context, f.uri, chars) { d, t -> BackupUi.flow = BackupFlow.Running("Restoring", d, t) }
                    } catch (e: CancellationException) {
                        BackupUi.flow = BackupFlow.Message("Restore cancelled", "Nothing was changed.")
                    } catch (e: Exception) {
                        BackupUi.flow = BackupFlow.Message("Restore failed", (e.message ?: "Something went wrong.") + "\nYour current data was kept.")
                        onResumeCore()
                    } finally {
                        chars.fill(' ')
                    }
                }
            },
        )
    }
}

@Composable
private fun BackupOptionsDialog(onDismiss: () -> Unit, onChoose: (String, Set<BackupCategory>) -> Unit) {
    val context = LocalContext.current
    val sizes = remember { BackupJobs.sizes(context) }
    val onPhone = remember { BackupJobs.coreIsOnPhone(context) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var optional by remember { mutableStateOf(emptySet<BackupCategory>()) }
    val problem = BackupFormat.passwordProblem(password, confirm)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Back up now") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "The file holds your Zalo login, so anyone with the file and the password can use your account. " +
                        "It is encrypted with the password below. The password cannot be recovered: if you lose it, the backup is useless.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(12.dp))
                PasswordField("Password", password) { password = it }
                Spacer(Modifier.height(8.dp))
                PasswordField("Password again", confirm) { confirm = it }
                if (problem != null && (password.isNotEmpty() || confirm.isNotEmpty())) {
                    Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(12.dp))
                Text("Included", style = MaterialTheme.typography.titleSmall)
                if (onPhone) {
                    Text("Login and messages (${size(context, sizes[BackupCategory.CORE])})", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(
                        "Messages stay on your server, so they are not part of this backup. Only the app's own settings and files are.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text("Settings (${size(context, sizes[BackupCategory.SETTINGS])})", style = MaterialTheme.typography.bodyMedium)
                BackupCategory.entries.filter { it.optional }.forEach { c ->
                    Row(
                        Modifier.fillMaxWidth().clickable { optional = if (c in optional) optional - c else optional + c },
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = c in optional, onCheckedChange = { optional = if (it) optional + c else optional - c })
                        Text("${c.label} (${size(context, sizes[c])})")
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = problem == null, onClick = { onChoose(password, optional) }) { Text("Choose where to save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RestorePasswordDialog(error: String?, onDismiss: () -> Unit, onContinue: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backup password") },
        text = {
            Column {
                Text("Enter the password you chose when you made this backup.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                PasswordField("Password", password) { password = it }
                if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = password.isNotEmpty(), onClick = { onContinue(password) }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RestoreConfirmDialog(manifest: BackupManifest, onDismiss: () -> Unit, onRestore: () -> Unit) {
    val context = LocalContext.current
    val account = listOfNotNull(manifest.accountName, manifest.accountId?.let { "($it)" }).joinToString(" ")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Restore this backup?") },
        text = {
            Column {
                Text("Made: ${formatWhen(context, manifest.createdAtMs)}")
                if (account.isNotBlank()) Text("Account: $account")
                if (manifest.includesCore) Text("Chats: ${manifest.chatCount}")
                Text("Size: ${Formatter.formatShortFileSize(context, manifest.totalSize)}")
                Text("Contains: " + manifest.categories.mapNotNull { BackupCategory.fromKey(it)?.label }.joinToString(", "))
                if (!manifest.includesCore) Text("It has no messages (it was made while using a remote server).")
                Spacer(Modifier.height(12.dp))
                Text(
                    "This replaces the current data of these parts on this phone. The app restarts when it is done.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = { TextButton(onClick = onRestore) { Text("Replace and restore") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PasswordField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun size(context: android.content.Context, bytes: Long?): String = Formatter.formatShortFileSize(context, bytes ?: 0L)

private fun formatWhen(context: android.content.Context, ms: Long): String =
    DateFormat.getMediumDateFormat(context).format(Date(ms)) + " " + DateFormat.getTimeFormat(context).format(Date(ms))
