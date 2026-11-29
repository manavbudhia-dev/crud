package com.papervault.scanner.ui.smart

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.papervault.scanner.PaperVaultApp
import com.papervault.scanner.smart.IntegrationException
import com.papervault.scanner.smart.MailSender
import com.papervault.scanner.smart.Note
import com.papervault.scanner.smart.NoteBlock
import com.papervault.scanner.smart.NotionClient
import com.papervault.scanner.smart.SecretStore
import com.papervault.scanner.smart.SmartAction
import com.papervault.scanner.smart.SmartTemplate
import com.papervault.scanner.smart.SmtpConfig
import com.papervault.scanner.smart.TodoistClient
import com.papervault.scanner.ui.components.SoftCard
import com.papervault.scanner.ui.theme.Brand
import com.papervault.scanner.ui.theme.extra
import com.papervault.scanner.util.ShareUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SmartActionsScreen(onBack: () -> Unit, onCalibrate: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as PaperVaultApp).container
    val store = container.smart.settings
    val cfg by store.config.collectAsStateWithLifecycle()
    val profileEmail = container.settings.settings.value.profileEmail
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun test(label: String, block: suspend () -> String) = scope.launch {
        snackbar.showSnackbar(
            try { withContext(Dispatchers.IO) { block() } }
            catch (e: IntegrationException) { e.message ?: "$label failed" }
            catch (e: Exception) { "$label failed: ${e.message?.take(100)}" },
        )
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.extra.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Smart page actions", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                "Fill in or cross out an icon at the bottom of your page. When you scan it, PaperVault spots the marked icons and runs their actions — several at once if you mark several.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.extra.inkSoft, modifier = Modifier.padding(horizontal = 24.dp),
            )
            Section("Run automatically") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Detect icons every time I scan", Modifier.weight(1f))
                    Switch(checked = cfg.autoRun, onCheckedChange = { v -> store.update { it.copy(autoRun = v) } })
                }
            }

            // ---- Icon layout
            Section("Icon layout") {
                cfg.profiles.forEach { p ->
                    Row(Modifier.fillMaxWidth().clickable { store.update { it.copy(activeProfileId = p.id) } }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = p.id == cfg.activeProfile?.id, onClick = null)
                        Text("${p.name} · ${p.slots.size} icons", Modifier.weight(1f).padding(start = 8.dp))
                        if (p.id != SmartTemplate.PROFILE_ID) TextButton(onClick = { store.deleteProfile(p.id) }) { Text("Delete") }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Icon → action (left to right)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.extra.inkSoft)
                cfg.activeProfile?.let { p ->
                    p.slots.forEachIndexed { i, slot ->
                        ActionPicker("Icon ${i + 1}", slot.action) { a ->
                            val updated = p.copy(slots = p.slots.mapIndexed { j, s -> if (j == i) s.copy(action = a) else s })
                            if (p.id == SmartTemplate.PROFILE_ID) store.update { c -> c.copy(profiles = c.profiles.map { if (it.id == p.id) updated else it }) }
                            else store.saveProfile(updated)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val f = withContext(Dispatchers.IO) {
                                File(File(context.cacheDir, "share").apply { mkdirs() }, "PaperVault smart pages.pdf").also { SmartTemplate.writePdf(it) }
                            }
                            ShareUtils.shareFiles(context, listOf(f), "application/pdf")
                        }
                    }, Modifier.weight(1f), shape = RoundedCornerShape(50)) { Text("Print pages") }
                    Button(onClick = onCalibrate, Modifier.weight(1f), shape = RoundedCornerShape(50)) { Text("Use my notebook") }
                }
                Text(
                    "“Use my notebook” scans one blank page of any notebook with an icon row and learns where its icons are.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.extra.inkSoft,
                )
            }

            // ---- Email
            Section("Email (rocket)", ready = cfg.emailReady) {
                var to by remember { mutableStateOf(cfg.emailTo.ifBlank { profileEmail }) }
                var user by remember { mutableStateOf(cfg.smtpUser) }
                var host by remember { mutableStateOf(cfg.smtpHost) }
                var port by remember { mutableStateOf(cfg.smtpPort.toString()) }
                var pw by remember { mutableStateOf("") }
                Field(to, { to = it }, "Send scans to", KeyboardType.Email)
                Field(user, { user = it }, "Sending account (e.g. you@gmail.com)", KeyboardType.Email)
                Field(pw, { pw = it }, if (cfg.hasSmtpPassword) "App password (saved — type to replace)" else "App password", KeyboardType.Password, secret = true)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(2f)) { Field(host, { host = it }, "SMTP server") }
                    Box(Modifier.weight(1f)) { Field(port, { port = it.filter(Char::isDigit) }, "Port", KeyboardType.Number) }
                }
                Text(
                    "Gmail: turn on 2-step verification, then create an App Password at Google Account → Security → App passwords. Your normal password won't work.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.extra.inkSoft,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = {
                        store.update { it.copy(emailTo = to.trim(), smtpUser = user.trim(), smtpHost = host.trim(), smtpPort = port.toIntOrNull() ?: 465) }
                        if (pw.isNotBlank()) { store.setSecret(SecretStore.SMTP_PASSWORD, pw); pw = "" }
                        scope.launch { snackbar.showSnackbar("Email settings saved") }
                    }, Modifier.weight(1f), shape = RoundedCornerShape(50)) { Text("Save") }
                    OutlinedButton(onClick = {
                        test("Test email") {
                            val password = store.secrets.get(SecretStore.SMTP_PASSWORD) ?: return@test "Save the app password first"
                            MailSender.send(SmtpConfig(cfg.smtpHost, cfg.smtpPort, cfg.smtpUser, cfg.smtpUser, cfg.emailTo), password,
                                "PaperVault test", "Smart actions email is working.", null, null)
                            "Test email sent to ${cfg.emailTo}"
                        }
                    }, Modifier.weight(1f), enabled = cfg.emailReady, shape = RoundedCornerShape(50)) { Text("Send test") }
                }
            }

            // ---- Todoist
            Section("Todoist (list)", ready = cfg.todoistReady) {
                var token by remember { mutableStateOf("") }
                Field(token, { token = it }, if (cfg.hasTodoistToken) "API token (saved — paste to replace)" else "API token", secret = true)
                Text("Todoist → Settings → Integrations → Developer → copy API token. Tasks go to your Inbox; write #Project or “tomorrow” on a line and Todoist understands it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.extra.inkSoft)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { if (token.isNotBlank()) { store.setSecret(SecretStore.TODOIST_TOKEN, token); token = "" } }, Modifier.weight(1f), shape = RoundedCornerShape(50)) { Text("Save") }
                    OutlinedButton(onClick = {
                        test("Todoist") {
                            val t = store.secrets.get(SecretStore.TODOIST_TOKEN) ?: return@test "Save the token first"
                            TodoistClient(t).addTasks(listOf("PaperVault is connected ✔"), important = false)
                            "Test task added to your Todoist Inbox"
                        }
                    }, Modifier.weight(1f), enabled = cfg.todoistReady, shape = RoundedCornerShape(50)) { Text("Add test task") }
                }
            }

            // ---- Notion
            Section("Notion (N)", ready = cfg.notionReady) {
                var token by remember { mutableStateOf("") }
                var page by remember { mutableStateOf(cfg.notionParentId) }
                Field(token, { token = it }, if (cfg.hasNotionToken) "Integration secret (saved — paste to replace)" else "Integration secret", secret = true)
                Field(page, { page = it }, "Parent page link or ID")
                Text("1. notion.so/profile/integrations → New integration → copy the secret.  2. Open the page notes should go under → ••• → Connections → add your integration.  3. Copy that page's link here.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.extra.inkSoft)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = {
                        val id = NotionClient.parsePageId(page)
                        if (id == null && page.isNotBlank()) { scope.launch { snackbar.showSnackbar("That doesn't look like a Notion page link") }; return@Button }
                        store.update { it.copy(notionParentId = id.orEmpty()) }
                        if (token.isNotBlank()) { store.setSecret(SecretStore.NOTION_TOKEN, token); token = "" }
                        scope.launch { snackbar.showSnackbar("Notion settings saved") }
                    }, Modifier.weight(1f), shape = RoundedCornerShape(50)) { Text("Save") }
                    OutlinedButton(onClick = {
                        test("Notion") {
                            val t = store.secrets.get(SecretStore.NOTION_TOKEN) ?: return@test "Save the secret first"
                            NotionClient(t).createPage(cfg.notionParentId, Note("PaperVault test page", listOf(NoteBlock.Paragraph("Smart actions can save notes here."))), false)
                            "Test page created in Notion"
                        }
                    }, Modifier.weight(1f), enabled = cfg.notionReady, shape = RoundedCornerShape(50)) { Text("Create test page") }
                }
            }
            Text(
                "Tokens and passwords are encrypted with this phone's keystore. Page content leaves your phone only for the destinations you set up.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.extra.inkSoft, modifier = Modifier.padding(24.dp),
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
}

@Composable
private fun Section(title: String, ready: Boolean? = null, content: @Composable () -> Unit) {
    SoftCard(Modifier.padding(horizontal = 18.dp, vertical = 8.dp).fillMaxWidth(), radius = 18.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (ready == true) Icon(Icons.Default.CheckCircle, "Connected", tint = Brand.Green)
            }
            content()
        }
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, type: KeyboardType = KeyboardType.Text, secret: Boolean = false) =
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = type),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    )

@Composable
fun ActionPicker(label: String, action: SmartAction, onPick: (SmartAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(action.label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SmartAction.entries.forEach { a ->
                DropdownMenuItem(text = { Column { Text(a.label); Text(a.description, style = MaterialTheme.typography.bodySmall) } }, onClick = { onPick(a); open = false })
            }
        }
    }
}
