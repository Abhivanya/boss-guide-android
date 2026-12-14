package com.abhivanya.bossguide.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhivanya.bossguide.domain.Transport
import com.abhivanya.bossguide.domain.describeSchedule
import com.abhivanya.bossguide.domain.followGateFor
import com.abhivanya.bossguide.domain.matchesStatus
import com.abhivanya.bossguide.domain.parseEmails
import com.abhivanya.bossguide.domain.toneFor
import com.abhivanya.bossguide.ui.AppViewModel
import com.abhivanya.bossguide.ui.Nav
import com.abhivanya.bossguide.ui.components.Section
import com.abhivanya.bossguide.ui.components.ago
import com.abhivanya.bossguide.ui.theme.toneColor

private data class SetupStep(val title: String, val detail: String, val done: Boolean, val open: () -> Unit)

@Composable
fun HomeScreen(vm: AppViewModel, nav: Nav) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val config by vm.config.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val reconnect by vm.reconnect.collectAsStateWithLifecycle()
    val runs by vm.runs.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    var hasEmailSecret by remember { mutableStateOf(false) }

    LaunchedEffect(config.email.transport) {
        hasEmailSecret = when (config.email.transport) {
            Transport.SMTP -> vm.hasSecret(com.abhivanya.bossguide.data.SecretStore.SMTP_PASSWORD)
            Transport.RESEND -> vm.hasSecret(com.abhivanya.bossguide.data.SecretStore.RESEND_KEY)
            Transport.SCRIPT -> config.email.gmailScriptUrl.isNotBlank()
            else -> true
        }
    }

    val emailReady = when (config.email.transport) {
        Transport.GOOGLE -> account != null && reconnect == null
        else -> hasEmailSecret
    }
    val steps = listOf(
        SetupStep("Sign in with Google", account?.let { "Signed in as $it" } ?: "One tap. Used for your sheet and to send email.", account != null) { nav.settings("account") },
        SetupStep(
            "Jobs sheet",
            if (config.sheet.spreadsheetId.isNotBlank()) config.meta.spreadsheetTitle.ifBlank { "Connected" } + " → " + config.sheet.sheetName
            else "Create one for you, or paste your sheet link.",
            config.sheet.spreadsheetId.isNotBlank(),
        ) { nav.settings("sheet") },
        SetupStep(
            "About you",
            config.profile.fullName.ifBlank { "Your name, email and phone for the letters." },
            config.profile.fullName.isNotBlank() && config.profile.email.isNotBlank(),
        ) { nav.settings("profile") },
        SetupStep(
            "Resume",
            config.meta.resumeOriginalName.ifBlank { "Pick the PDF that goes with your applications." },
            config.meta.resumeStoredName.isNotBlank(),
        ) { nav.settings("profile") },
        SetupStep(
            "Sending email",
            if (emailReady) transportLabel(config.email.transport) else "Gmail through your Google sign-in is the easiest.",
            emailReady,
        ) { nav.settings("email") },
    )
    val setupLeft = steps.count { !it.done }

    val toApply = jobs.count { matchesStatus(it.status, config.statuses.applyWhen) && !it.missingFromSheet }
    val followDue = jobs.count { followGateFor(it, config).ready }
    val waiting = jobs.count { toneFor(it.status, config.statuses.options) == "waiting" }
    val interviews = jobs.count { toneFor(it.status, config.statuses.options) in listOf("active", "good") }
    val noEmail = jobs.count { matchesStatus(it.status, config.statuses.applyWhen) && parseEmails(it.emailsRaw).isEmpty() }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
                Text(
                    config.profile.fullName.substringBefore(' ').ifBlank { null }?.let { "Hi $it" } ?: "Boss Guide",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    if (config.schedule.enabled) describeSchedule(config.schedule) else "Automatic sending is off. You can still send from the Jobs tab.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (reconnect != null) {
            item {
                Banner("Google needs you to sign in again", reconnect.orEmpty(), "Reconnect", "bad") { vm.signIn() }
            }
        }
        update?.let { info ->
            item { Banner("Update ready", "Version ${info.versionName}. Your jobs and settings stay.", "Update", "good") { vm.installUpdate() } }
        }

        if (setupLeft > 0) {
            item {
                Section("Get set up", subtitle = "$setupLeft of ${steps.size} left. Each takes under a minute.") {
                    steps.forEach { step -> SetupRow(step) }
                    Hint("Have the web desk already? Settings → Import from web desk copies everything in one go.")
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Stat("To apply", toApply, Modifier.weight(1f)) { nav.tab("jobs") }
                Stat("Follow-ups due", followDue, Modifier.weight(1f)) { nav.tab("followups") }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Stat("Waiting", waiting, Modifier.weight(1f)) { nav.tab("jobs") }
                Stat("In talks", interviews, Modifier.weight(1f)) { nav.tab("jobs") }
            }
        }
        if (noEmail > 0) {
            item { Hint("$noEmail job${if (noEmail == 1) " has" else "s have"} no contact email yet, so ${if (noEmail == 1) "it" else "they"} cannot be sent.", "warn") }
        }

        item {
            Section("Today") {
                Button(onClick = { nav.add() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text("Add a job")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(onClick = { vm.sync() }, modifier = Modifier.weight(1f), enabled = config.sheet.spreadsheetId.isNotBlank()) {
                        Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Sync sheet")
                    }
                    OutlinedButton(onClick = { vm.runQueue() }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text(if (config.schedule.dryRun) "Dry run" else "Run queue")
                    }
                }
                Hint(
                    if (config.schedule.dryRun) "Dry run is on: letters are prepared and logged, nothing is emailed. Turn it off in Settings → Schedule."
                    else "Run queue sends up to ${config.schedule.maxAppliesPerRun} applications and ${config.schedule.maxFollowUpsPerRun} follow-ups now.",
                    if (config.schedule.dryRun) "warn" else "muted",
                )
                if (config.meta.lastSyncAt.isNotBlank()) Hint("Last sync: ${config.meta.lastSyncAt.replace('T', ' ').take(16)} UTC")
            }
        }

        if (runs.isNotEmpty()) {
            item {
                Section("Recent runs") {
                    runs.take(4).forEach { run ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { vm.showRun(run) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(runTitle(run.kind), style = MaterialTheme.typography.bodyLarge)
                                Text(run.summary.ifBlank { run.status }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            }
                            Text(ago(run.startedAt), style = MaterialTheme.typography.labelSmall, color = toneColor(runTone(run.status)))
                        }
                    }
                    androidx.compose.material3.TextButton(onClick = { nav.settings("runs") }) { Text("All runs") }
                }
            }
        }
    }
}

@Composable
private fun SetupRow(step: SetupStep) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = step.open).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (step.done) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            null,
            tint = if (step.done) toneColor("good") else toneColor("warn"),
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(step.title, style = MaterialTheme.typography.bodyLarge)
            Text(step.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}

@Composable
private fun Stat(label: String, value: Int, modifier: Modifier, onClick: () -> Unit) {
    Card(
        modifier = modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(value.toString(), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@Composable
fun Banner(title: String, body: String, action: String, tone: String, onAction: () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = toneColor(tone).copy(alpha = 0.10f)),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = toneColor(tone))
                if (body.isNotBlank()) Text(body, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onAction, colors = ButtonDefaults.buttonColors(containerColor = toneColor(tone))) { Text(action) }
        }
    }
}

@Composable
private fun Hint(text: String, tone: String = "muted") = com.abhivanya.bossguide.ui.components.Hint(text, tone)

fun transportLabel(transport: String) = when (transport) {
    Transport.GOOGLE -> "Gmail via your Google sign-in"
    Transport.SMTP -> "SMTP"
    Transport.RESEND -> "Resend"
    Transport.SCRIPT -> "Gmail Apps Script"
    else -> transport
}

fun runTitle(kind: String) = when (kind) {
    "sync" -> "Sheet sync"
    "queue" -> "Daily queue"
    "apply" -> "Applications"
    "follow" -> "Follow-ups"
    else -> kind.replaceFirstChar { it.uppercase() }
}

fun stepTone(state: String) = when (state) {
    "sent", "done", "prepared" -> "good"
    "failed" -> "bad"
    "skipped", "sending", "active" -> "warn"
    else -> "muted"
}

fun runTone(status: String) = when (status) {
    "ok" -> "good"
    "error" -> "bad"
    "running", "attention" -> "warn"
    else -> "muted"
}
