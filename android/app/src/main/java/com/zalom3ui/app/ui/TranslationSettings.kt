package com.zalom3ui.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Settings → Extras → Translation: the switch, the service and its key, the target language and the auto mode. */
fun translationExtrasItems(): List<@Composable () -> Unit> = listOf(
    { TranslateSwitchRow() },
    { ServiceRow() },
    { TargetLanguageRow() },
    { AutoSwitchRow() },
    { ClearSavedRow() },
)

@Composable
private fun TranslateSwitchRow() {
    MessageTranslation.init(LocalContext.current)
    val on by MessageTranslation.enabled.collectAsState()
    val service by MessageTranslation.service.collectAsState()
    ListItem(
        modifier = Modifier.clickable { MessageTranslation.setEnabled(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Translate, null) },
        headlineContent = { Text("Translate messages") },
        supportingContent = {
            Text(
                "Adds \"Translate\" to a message's menu. A message you translate is sent over the internet to " +
                    "${service.sentTo} and is subject to its terms. Nothing is sent until you tap Translate",
            )
        },
        trailingContent = { Switch(checked = on, onCheckedChange = { MessageTranslation.setEnabled(it) }) },
    )
}

@Composable
private fun ServiceRow() {
    MessageTranslation.init(LocalContext.current)
    val enabled by MessageTranslation.enabled.collectAsState()
    val service by MessageTranslation.service.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val keyState = MessageTranslation.keyStates[service] ?: KeyState.None
    ListItem(
        modifier = Modifier.clickable(enabled = enabled) { picking = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Language, null) },
        headlineContent = { Text("Translation service") },
        supportingContent = {
            Text(
                when {
                    service == TranslationService.GoogleFree -> "${service.title}. Unofficial: Google may limit or change it"
                    keyState == KeyState.Unreadable -> "${service.title}. Enter your API key again"
                    keyState == KeyState.None && service != TranslationService.Custom -> "${service.title}. No API key yet"
                    else -> service.title
                },
            )
        },
    )
    if (service.needsKey) {
        ListItem(
            modifier = Modifier.clickable(enabled = enabled) { editing = true },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = { Icon(Icons.Outlined.Lock, null) },
            headlineContent = { Text("API key and model") },
            supportingContent = {
                val model = MessageTranslation.models[service].orEmpty()
                Text(
                    "Your own ${service.title} account. The key is stored encrypted on this phone" +
                        if (model.isNotBlank()) ". Model: $model" else "",
                )
            },
        )
    }
    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Translation service") },
            text = {
                Column {
                    TranslationService.entries.forEach { s ->
                        ListItem(
                            modifier = Modifier.clickable {
                                MessageTranslation.setService(s)
                                picking = false
                                if (s.needsKey && MessageTranslation.keyStates[s] != KeyState.Saved) editing = true
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            leadingContent = { RadioButton(selected = s == service, onClick = null) },
                            headlineContent = { Text(s.title) },
                            supportingContent = if (s == TranslationService.GoogleFree) {
                                { Text("Default. No account needed. Unofficial, so it can stop working") }
                            } else {
                                null
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Whichever you pick, translated messages are sent to that service and are subject to its terms.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
        )
    }
    if (editing && service.needsKey) ServiceDialog(service) { editing = false }
}

/** API key, model (and base URL for a custom server) for one service, with a Test button that uses what is on screen. */
@Composable
private fun ServiceDialog(service: TranslationService, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val keyState = MessageTranslation.keyStates[service] ?: KeyState.None
    // Read once when the dialog opens; an unreadable key shows an empty field and a hint.
    val savedKey = remember(service) { MessageTranslation.readKey(service).orEmpty() }
    var key by remember(service) { mutableStateOf(savedKey) }
    var show by remember { mutableStateOf(false) }
    var model by remember(service) { mutableStateOf(MessageTranslation.models[service].orEmpty()) }
    var url by remember(service) { mutableStateOf(MessageTranslation.customUrl.value) }
    var result by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val claudeIds = CLAUDE_MODELS.map { it.id }
    var otherClaude by remember(service) { mutableStateOf(service == TranslationService.Claude && model !in claudeIds && model.isNotBlank()) }
    val urlCheck = if (service == TranslationService.Custom) checkBaseUrl(url) else null

    fun config() = EngineConfig(service, key.trim(), model.trim(), url.trim())

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(service.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (service == TranslationService.Custom) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it.take(300) },
                        singleLine = true,
                        label = { Text("Base URL") },
                        supportingText = {
                            Text(
                                (urlCheck as? BaseUrlCheck.Bad)?.reason
                                    ?: (urlCheck as? BaseUrlCheck.Ok)?.warning
                                    ?: "For example https://api.deepseek.com/v1 or https://openrouter.ai/api/v1",
                            )
                        },
                        isError = url.isNotBlank() && urlCheck is BaseUrlCheck.Bad,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.take(500); result = null },
                    singleLine = true,
                    label = { Text(if (service == TranslationService.Custom) "API key (if the server needs one)" else "API key") },
                    supportingText = {
                        if (keyState == KeyState.Unreadable && key.isBlank()) Text("Enter your API key again") else Text("Stored encrypted on this phone")
                    },
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { show = !show }) {
                            Icon(
                                if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (show) "Hide key" else "Show key",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                if (service == TranslationService.Claude) {
                    Text("Model", style = MaterialTheme.typography.labelLarge)
                    CLAUDE_MODELS.forEach { m ->
                        Row(
                            Modifier.fillMaxWidth().clickable { model = m.id; otherClaude = false; result = null },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = !otherClaude && model == m.id, onClick = null)
                            Column(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
                                Text(m.title)
                                Text(m.price, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { otherClaude = true; result = null },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = otherClaude, onClick = null)
                        Text("Other (type a model ID)", Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp))
                    }
                    if (otherClaude) {
                        OutlinedTextField(
                            value = if (model in claudeIds) "" else model,
                            onValueChange = { model = it.trim().take(100); result = null },
                            singleLine = true,
                            label = { Text("Model ID") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it.trim().take(100); result = null },
                        singleLine = true,
                        label = { Text("Model") },
                        supportingText = { Text(modelHint(service)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        enabled = !testing,
                        onClick = {
                            testing = true
                            result = null
                            scope.launch {
                                result = MessageTranslation.test(config())
                                testing = false
                            }
                        },
                    ) { Text("Test") }
                    if (testing) CircularProgressIndicator(Modifier.padding(start = 12.dp).size(18.dp), strokeWidth = 2.dp)
                }
                result?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Test sends the word \"Hello\" to ${service.sentTo}. Translated messages go there too and are subject to its terms.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = urlCheck !is BaseUrlCheck.Bad,
                onClick = {
                    if (service == TranslationService.Custom && urlCheck is BaseUrlCheck.Ok) MessageTranslation.setCustomUrl(urlCheck.url)
                    MessageTranslation.setModel(service, model)
                    MessageTranslation.saveKey(service, key)
                    onClose()
                },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (keyState != KeyState.None) {
                    TextButton(onClick = { MessageTranslation.removeKey(service); onClose() }) { Text("Remove key") }
                }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        },
    )
}

/** "For example …" hints, taken from each provider's current model list. */
private fun modelHint(service: TranslationService): String = when (service) {
    TranslationService.OpenAi -> "For example gpt-6-luna (platform.openai.com/docs/models)"
    TranslationService.Gemini -> "For example gemini-3.5-flash-lite (ai.google.dev/gemini-api/docs/models)"
    else -> "The model name your server uses, as listed by its provider"
}

@Composable
private fun TargetLanguageRow() {
    MessageTranslation.init(LocalContext.current)
    val on by MessageTranslation.enabled.collectAsState()
    val target by MessageTranslation.target.collectAsState()
    var picking by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable(enabled = on) { picking = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Language, null) },
        headlineContent = { Text("Translate into") },
        supportingContent = { Text(TranslationLanguages.name(target)) },
    )
    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Translate into") },
            text = {
                LazyColumn {
                    items(TranslationLanguages.picker) { tag ->
                        ListItem(
                            modifier = Modifier.clickable {
                                MessageTranslation.setTarget(tag)
                                picking = false
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            leadingContent = { RadioButton(selected = tag == target, onClick = null) },
                            headlineContent = { Text(TranslationLanguages.name(tag)) },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun AutoSwitchRow() {
    MessageTranslation.init(LocalContext.current)
    val enabled by MessageTranslation.enabled.collectAsState()
    val on by MessageTranslation.auto.collectAsState()
    val service by MessageTranslation.service.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val change = { v: Boolean ->
        if (v && MessageTranslation.autoNeedsConfirm()) confirm = true else MessageTranslation.setAuto(v)
    }
    ListItem(
        modifier = Modifier.clickable(enabled = enabled) { change(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.AutoAwesome, null) },
        headlineContent = { Text("Translate incoming messages automatically") },
        supportingContent = {
            Text("Received texts that look like another language are sent to ${service.sentTo} and translated as they appear. At most 20 a minute")
        },
        trailingContent = { Switch(checked = on, onCheckedChange = change, enabled = enabled) },
    )
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Send incoming messages to ${service.sentTo}?") },
            text = {
                Text(
                    "With this on, every message you receive that looks like it is in another language is sent over the " +
                        "internet to ${service.sentTo} to be translated, without you tapping anything. It is subject to " +
                        "their terms" + if (service.needsKey) ", and it uses your account, which may cost money." else ".",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    MessageTranslation.setAuto(true, confirmed = true)
                    confirm = false
                }) { Text("Turn on") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ClearSavedRow() {
    var confirm by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable { confirm = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.DeleteOutline, null) },
        headlineContent = { Text("Clear saved translations") },
        supportingContent = { Text("Translations are kept on this phone so scrolling back is instant and nothing is sent twice") },
    )
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Clear saved translations?") },
            text = { Text("Translated text kept on this phone is deleted. Messages themselves are not changed.") },
            confirmButton = {
                TextButton(onClick = {
                    MessageTranslation.clearSavedTranslations()
                    confirm = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}
