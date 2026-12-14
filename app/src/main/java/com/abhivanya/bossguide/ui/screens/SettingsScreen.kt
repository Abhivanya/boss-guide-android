package com.abhivanya.bossguide.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhivanya.bossguide.BuildConfig
import com.abhivanya.bossguide.data.ActivityEntry
import com.abhivanya.bossguide.data.SecretStore
import com.abhivanya.bossguide.domain.EmailConfig
import com.abhivanya.bossguide.domain.Transport
import com.abhivanya.bossguide.domain.describeSchedule
import com.abhivanya.bossguide.ui.AppViewModel
import com.abhivanya.bossguide.ui.Nav
import com.abhivanya.bossguide.ui.components.BackBar
import com.abhivanya.bossguide.ui.components.ConfirmDialog
import com.abhivanya.bossguide.ui.components.Dropdown
import com.abhivanya.bossguide.ui.components.EmptyState
import com.abhivanya.bossguide.ui.components.Field
import com.abhivanya.bossguide.ui.components.Hint
import com.abhivanya.bossguide.ui.components.NavRow
import com.abhivanya.bossguide.ui.components.Section
import com.abhivanya.bossguide.ui.components.SwitchRow
import com.abhivanya.bossguide.ui.components.ago
import com.abhivanya.bossguide.ui.components.formatTime
import com.abhivanya.bossguide.ui.theme.Mono
import com.abhivanya.bossguide.ui.theme.toneColor
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(vm: AppViewModel, nav: Nav) {
    val config by vm.config.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val reconnect by vm.reconnect.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text("Settings", style = MaterialTheme.typography.headlineSmall) }
        item {
            Section("Connect") {
                NavRow("Google account", reconnect ?: account ?: "Not signed in", Icons.Filled.AccountCircle, if (reconnect != null) "bad" else null) { nav.settings("account") }
                NavRow("Jobs sheet", config.meta.spreadsheetTitle.ifBlank { if (config.sheet.spreadsheetId.isBlank()) "Not connected" else "Connected" }, Icons.AutoMirrored.Filled.List) { nav.settings("sheet") }
                NavRow("Sending email", transportLabel(config.email.transport), Icons.Filled.Email) { nav.settings("email") }
            }
        }
        item {
            Section("Applications") {
                NavRow("Profile and resumes", config.profile.fullName.ifBlank { "Your details and resume files" }, Icons.Filled.Face) { nav.settings("profile") }
                NavRow("Letters and AI", "Cover letter, follow-up, resume mode", Icons.Filled.Edit) { nav.settings("letters") }
                NavRow("Schedule", if (config.schedule.enabled) describeSchedule(config.schedule) else "Off", Icons.Filled.DateRange) { nav.settings("schedule") }
                NavRow("Send filters", if (config.filters.enabled) "On" else "Off", Icons.Filled.Search) { nav.settings("filters") }
            }
        }
        item {
            Section("Sheet layout") {
                NavRow("Statuses", config.statuses.options.joinToString(", ") { it.label }, Icons.Filled.Star) { nav.settings("statuses") }
                NavRow("Columns", "Which sheet column holds what", Icons.Filled.Build) { nav.settings("columns") }
            }
        }
        item {
            Section("Data") {
                NavRow("Import and export", "From the web desk, or a settings file", Icons.Filled.Share) { nav.settings("import") }
                NavRow("Runs", "Syncs, queues and batches", Icons.Filled.Refresh) { nav.settings("runs") }
                NavRow("Activity log", "Every email, sync and change", Icons.Filled.Lock) { nav.settings("activity") }
                NavRow("About and updates", update?.let { "Version ${it.versionName} is ready" } ?: "Version ${BuildConfig.VERSION_NAME}", Icons.Filled.Info, if (update != null) "good" else null) { nav.settings("about") }
            }
        }
    }
}

@Composable
fun SettingsPage(vm: AppViewModel, nav: Nav, page: String) {
    val title = when (page) {
        "account" -> "Google account"; "sheet" -> "Jobs sheet"; "email" -> "Sending email"; "profile" -> "Profile and resumes"
        "letters" -> "Letters and AI"; "statuses" -> "Statuses"; "columns" -> "Columns"; "schedule" -> "Schedule"
        "filters" -> "Send filters"; "import" -> "Import and export"; "activity" -> "Activity log"; "runs" -> "Runs"
        "about" -> "About and updates"; else -> "Settings"
    }
    Scaffold(topBar = { BackBar(title, nav::back) }) { inner ->
        val modifier = Modifier.fillMaxSize().padding(inner)
        when (page) {
            "activity" -> ActivityPage(vm, modifier)
            "runs" -> RunsPage(vm, modifier)
            else -> Column(
                modifier.imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (page) {
                    "account" -> AccountPage(vm)
                    "sheet" -> SheetPage(vm)
                    "email" -> EmailPage(vm)
                    "profile" -> ProfilePage(vm)
                    "letters" -> LettersPage(vm)
                    "statuses" -> StatusesPage(vm)
                    "columns" -> ColumnsPage(vm)
                    "schedule" -> SchedulePage(vm)
                    "filters" -> FiltersPage(vm)
                    "import" -> ImportPage(vm, nav)
                    "about" -> AboutPage(vm)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun AccountPage(vm: AppViewModel) {
    val account by vm.account.collectAsStateWithLifecycle()
    val reconnect by vm.reconnect.collectAsStateWithLifecycle()
    var confirmOut by remember { mutableStateOf(false) }
    Section("Google", subtitle = "One sign-in covers your jobs sheet and sending email from your Gmail. No passwords to type.") {
        if (account != null) {
            Text("Signed in as $account", style = MaterialTheme.typography.bodyLarge)
            if (reconnect != null) Hint(reconnect.orEmpty(), "bad")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::signIn) { Text(if (reconnect != null) "Reconnect" else "Switch account") }
                OutlinedButton(onClick = { confirmOut = true }) { Text("Sign out") }
            }
        } else {
            Button(onClick = vm::signIn, modifier = Modifier.fillMaxWidth()) { Text("Sign in with Google") }
        }
        Hint("Your browser opens Google's page. Tick both boxes (Sheets and Gmail send) and you come back here. Boss Guide can only send email and edit sheets; it cannot read your inbox.")
    }
    if (confirmOut) ConfirmDialog("Sign out of Google?", "Syncing and Gmail sending stop until you sign in again. Your jobs stay on the phone.", "Sign out", vm::signOut, { confirmOut = false })
}

@Composable
private fun SheetPage(vm: AppViewModel) {
    val config by vm.config.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    var link by rememberSaveable(config.sheet.spreadsheetId) { mutableStateOf(config.sheet.spreadsheetId) }
    var tab by rememberSaveable(config.sheet.sheetName) { mutableStateOf(config.sheet.sheetName) }
    var headerRow by rememberSaveable(config.sheet.headerRow) { mutableStateOf(config.sheet.headerRow.toString()) }
    val connected = config.sheet.spreadsheetId.isNotBlank()

    if (account == null) Hint("Sign in with Google first (Settings → Google account).", "warn")
    if (connected) {
        Section("Connected", subtitle = "${config.meta.spreadsheetTitle.ifBlank { "Your sheet" }} → ${config.sheet.sheetName}") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::sync, enabled = account != null) { Text("Sync now") }
                OutlinedButton(onClick = vm::openSheetInBrowser) { Text("Open sheet") }
            }
            if (config.meta.lastSyncAt.isNotBlank()) Hint("Last sync: ${config.meta.lastSyncAt.replace('T', ' ').take(16)} UTC")
            if (config.meta.headers.isNotEmpty()) Hint("Columns: " + config.meta.headers.filter { it.isNotBlank() }.joinToString(", "))
        }
    } else {
        Section("Easiest", subtitle = "A new sheet in your Google Drive with every column set up. Nothing to configure.") {
            Button(onClick = vm::createSheet, enabled = account != null, modifier = Modifier.fillMaxWidth()) { Text("Create a jobs sheet for me") }
        }
    }
    Section(if (connected) "Use another sheet" else "Or use a sheet you have") {
        Field(link, { link = it }, "Sheet link or ID", keyboard = KeyboardType.Uri)
        if (config.meta.sheetNames.size > 1) Dropdown("Tab", tab, config.meta.sheetNames.map { it to it }, { tab = it })
        else Field(tab, { tab = it }, "Tab name", hint = "Leave as is to use the first tab.")
        Field(headerRow, { headerRow = it.filter(Char::isDigit) }, "Header row", keyboard = KeyboardType.Number, hint = "The row with the column names. Usually 1.")
        Button(onClick = { vm.connectSheet(link, tab, headerRow.toIntOrNull()?.coerceAtLeast(1) ?: 1) }, enabled = account != null && link.isNotBlank()) { Text("Connect") }
        Hint("Boss Guide matches your column names to its fields on its own. Fix any mismatch in Settings → Columns.")
    }
}

@Composable
private fun EmailPage(vm: AppViewModel) {
    val config by vm.config.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    var draft by remember(config.email) { mutableStateOf(config.email) }
    var secret by remember { mutableStateOf("") }
    var scriptSecret by remember { mutableStateOf("") }
    var hasSecret by remember { mutableStateOf(false) }
    var testTo by rememberSaveable { mutableStateOf("") }
    val secretName = when (draft.transport) { Transport.SMTP -> SecretStore.SMTP_PASSWORD; Transport.RESEND -> SecretStore.RESEND_KEY; else -> null }
    LaunchedEffect(draft.transport) { hasSecret = secretName?.let { vm.hasSecret(it) } ?: false; secret = "" }

    Section("How emails go out") {
        TransportOption(draft, Transport.GOOGLE, "Gmail with your Google sign-in", "Recommended. Nothing to set up. Sends as ${account ?: "your Google account"}.") { draft = it }
        TransportOption(draft, Transport.SMTP, "SMTP", "Any mailbox. For Gmail use an app password.") { draft = it }
        TransportOption(draft, Transport.RESEND, "Resend", "An API key from resend.com and a verified domain.") { draft = it }
        TransportOption(draft, Transport.SCRIPT, "Gmail Apps Script", "The web app script from the web desk setup.") { draft = it }
    }

    when (draft.transport) {
        Transport.GOOGLE -> if (account == null) Section { Hint("Sign in with Google to send.", "warn"); Button(onClick = vm::signIn) { Text("Sign in with Google") } }
        Transport.SMTP -> Section("SMTP server") {
            Field(draft.host, { draft = draft.copy(host = it) }, "Host")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(draft.port.toString(), { v -> v.toIntOrNull()?.let { draft = draft.copy(port = it, secure = it == 465) } }, "Port", Modifier.weight(1f), keyboard = KeyboardType.Number)
                Column(Modifier.weight(1f)) { SwitchRow("SSL", draft.secure, { draft = draft.copy(secure = it) }) }
            }
            Field(draft.user, { draft = draft.copy(user = it) }, "User name", keyboard = KeyboardType.Email)
            Field(secret, { secret = it }, if (hasSecret) "Password (saved; type to replace)" else "Password", secret = true)
            Hint("Gmail: smtp.gmail.com, port 465, and an app password from myaccount.google.com/apppasswords.")
        }
        Transport.RESEND -> Section("Resend") {
            Field(secret, { secret = it }, if (hasSecret) "API key (saved; type to replace)" else "API key", secret = true)
        }
        Transport.SCRIPT -> Section("Apps Script") {
            Field(draft.gmailScriptUrl, { draft = draft.copy(gmailScriptUrl = it) }, "Web app URL", keyboard = KeyboardType.Uri)
            Field(scriptSecret, { scriptSecret = it }, "Shared secret (leave blank to keep)", secret = true)
        }
    }

    Section("Sender") {
        Field(draft.fromName, { draft = draft.copy(fromName = it) }, "From name", hint = "Blank uses your profile name.")
        if (draft.transport != Transport.GOOGLE) Field(draft.fromEmail, { draft = draft.copy(fromEmail = it) }, "From email", keyboard = KeyboardType.Email)
        Field(draft.replyTo, { draft = draft.copy(replyTo = it) }, "Reply-to (optional)", keyboard = KeyboardType.Email)
        Dropdown(
            "Several addresses on a job", draft.recipientMode,
            listOf("first-to-rest-cc" to "First is To, the rest CC", "all-to" to "All in To"),
            { draft = draft.copy(recipientMode = it) },
        )
    }

    Button(
        onClick = {
            vm.saveConfig("Email settings saved.") { it.copy(email = draft) }
            if (secret.isNotBlank() && secretName != null) { vm.saveSecret(secretName, secret, "Saved."); secret = ""; hasSecret = true }
            if (scriptSecret.isNotBlank()) { vm.saveSecret(SecretStore.SCRIPT_SECRET, scriptSecret, "Saved."); scriptSecret = "" }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Save") }

    Section("Try it", subtitle = "Save first, then check.") {
        OutlinedButton(onClick = vm::verifyEmail) { Text("Check connection") }
        Field(testTo, { testTo = it }, "Send a test to", keyboard = KeyboardType.Email, hint = "Blank sends it to you.")
        FilledTonalButton(onClick = { vm.testEmail(testTo) }) { Text("Send test email") }
    }
}

@Composable
private fun TransportOption(draft: EmailConfig, value: String, title: String, body: String, onPick: (EmailConfig) -> Unit) {
    val picked = draft.transport == value
    Card(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onPick(draft.copy(transport = value)) },
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(if (picked) 2.dp else 1.dp, if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = if (picked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = picked, onClick = { onPick(draft.copy(transport = value)) })
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ImportPage(vm: AppViewModel, nav: Nav) {
    var url by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { if (url.isBlank()) url = vm.deskUrl() }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let(vm::exportSettings) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importSettings) }

    Section("From the Boss Guide web desk", subtitle = "Copies settings, resumes and every job with its history, so nothing is sent twice.") {
        Field(url, { url = it }, "Desk address", keyboard = KeyboardType.Uri, hint = "For example bossguide.example.com")
        Field(password, { password = it }, "Admin password", secret = true)
        Button(onClick = { vm.importDesk(url, password) { password = "" } }, enabled = url.isNotBlank() && password.isNotBlank()) { Text("Import") }
        Hint("The desk never shares its passwords and keys, so email sending switches to Gmail with your Google sign-in. Sign in after importing.")
    }
    Section("Settings file", subtitle = "The same JSON as the web desk. Passwords and keys are never in the file.") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { exportLauncher.launch("boss-guide-settings.json") }) { Text("Export") }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Import") }
        }
    }
}

@Composable
private fun ActivityPage(vm: AppViewModel, modifier: Modifier) {
    val version by vm.activityVersion.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<ActivityEntry>>(emptyList()) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(version, query, kind) { entries = vm.activities(kinds = if (kind.isBlank()) emptyList() else kind.split(','), query = query, limit = 300) }
    val kinds = listOf("" to "All", "email" to "Applied", "follow_up" to "Follow-ups", "email_dry_run" to "Dry runs", "error" to "Errors", "sync" to "Sync", "edit" to "Edits")

    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Field(query, { query = it }, "Search the log") }
        item {
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(kinds) { (value, label) -> FilterChip(selected = kind == value, onClick = { kind = value }, label = { Text(label) }) }
            }
        }
        if (entries.isEmpty()) item { EmptyState("Nothing logged", "Emails, syncs and changes show up here.") }
        items(entries, key = { it.id }) { entry ->
            var open by remember { mutableStateOf(false) }
            Card(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { open = !open },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(entry.summary, style = MaterialTheme.typography.bodyMedium)
                    Hint("${formatTime(entry.at)} · ${entry.kind}")
                    if (open && entry.detail.isNotBlank()) SelectionContainer { Text(entry.detail, style = Mono, modifier = Modifier.padding(top = 6.dp)) }
                }
            }
        }
        if (entries.isNotEmpty()) item { TextButton(onClick = { confirmClear = true }) { Text("Clear the log", color = MaterialTheme.colorScheme.error) } }
    }
    if (confirmClear) ConfirmDialog("Clear the activity log?", "Job tracking is kept; only the history entries go.", "Clear", vm::clearLog, { confirmClear = false }, danger = true)
}

@Composable
private fun RunsPage(vm: AppViewModel, modifier: Modifier) {
    val runs by vm.runs.collectAsStateWithLifecycle()
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (runs.isEmpty()) item { EmptyState("No runs yet", "Syncs, the daily queue and batches you send show up here.") }
        items(runs, key = { it.id }) { run ->
            Card(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { vm.showRun(run) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${runTitle(run.kind)} · ${run.trigger}", style = MaterialTheme.typography.titleSmall)
                        Text(run.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(ago(run.startedAt), color = toneColor(runTone(run.status)), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun AboutPage(vm: AppViewModel) {
    val update by vm.update.collectAsStateWithLifecycle()
    val progress by vm.updateProgress.collectAsStateWithLifecycle()
    Section("Boss Guide", subtitle = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") {
        Hint("Updates install over this app. Your jobs, settings and sign-in stay.")
        val info = update
        if (info != null) {
            Text("Version ${info.versionName} is ready.", color = toneColor("good"))
            progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            Button(onClick = vm::installUpdate, enabled = progress == null) { Text("Update") }
        } else {
            OutlinedButton(onClick = { vm.checkUpdate() }) { Text("Check for updates") }
        }
    }
    Section("Good to know") {
        Hint("Automatic sending runs on the phone. If a run seems late, allow Boss Guide to run in the background: Android Settings → Apps → Boss Guide → Battery → Unrestricted.")
        HorizontalDivider()
        Hint("Your data stays on this phone and your own Google account. Passwords and keys are encrypted with the Android keystore.")
    }
}
