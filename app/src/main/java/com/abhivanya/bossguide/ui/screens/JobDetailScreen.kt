package com.abhivanya.bossguide.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhivanya.bossguide.data.ActivityEntry
import com.abhivanya.bossguide.domain.SendKind
import com.abhivanya.bossguide.domain.followGateFor
import com.abhivanya.bossguide.domain.genuineDetail
import com.abhivanya.bossguide.domain.matchesStatus
import com.abhivanya.bossguide.domain.parseEmails
import com.abhivanya.bossguide.domain.sendDecisionFor
import com.abhivanya.bossguide.ui.AppViewModel
import com.abhivanya.bossguide.ui.Nav
import com.abhivanya.bossguide.ui.components.BackBar
import com.abhivanya.bossguide.ui.components.ConfirmDialog
import com.abhivanya.bossguide.ui.components.Dropdown
import com.abhivanya.bossguide.ui.components.EmptyState
import com.abhivanya.bossguide.ui.components.Hint
import com.abhivanya.bossguide.ui.components.Section
import com.abhivanya.bossguide.ui.components.StatusPill
import com.abhivanya.bossguide.ui.components.formatDay
import com.abhivanya.bossguide.ui.components.formatTime
import com.abhivanya.bossguide.work.Pipeline
import com.abhivanya.bossguide.ui.theme.Mono

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JobDetailScreen(vm: AppViewModel, nav: Nav, id: String) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val config by vm.config.collectAsStateWithLifecycle()
    val activityVersion by vm.activityVersion.collectAsStateWithLifecycle()
    val job = jobs.firstOrNull { it.id == id }
    var confirmDelete by remember { mutableStateOf(false) }
    var letterText by remember { mutableStateOf<String?>(null) }
    var timeline by remember { mutableStateOf<List<ActivityEntry>>(emptyList()) }
    val context = LocalContext.current

    LaunchedEffect(id, activityVersion) { timeline = vm.activities(jobId = id, limit = 50) }

    Scaffold(
        topBar = {
            BackBar(job?.company?.ifBlank { null } ?: "Job", nav::back) {
                if (job != null) {
                    IconButton(onClick = { nav.edit(id) }) { Icon(Icons.Filled.Edit, "Edit") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Remove") }
                }
            }
        },
    ) { inner ->
        if (job == null) {
            EmptyState("This job is gone", "It may have been removed.")
            return@Scaffold
        }
        val gate = followGateFor(job, config)
        val canApply = matchesStatus(job.status, config.statuses.applyWhen)
        val emails = parseEmails(job.emailsRaw)
        val decision = sendDecisionFor(job, config)

        LazyColumn(
            Modifier.fillMaxSize().padding(inner),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(job.role.ifBlank { "Untitled role" }, style = MaterialTheme.typography.headlineSmall)
                    Text(listOf(job.company, job.location).filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(job.status, config.statuses.options)
                        if (job.sheetRow > 0) Hint("Sheet row ${job.sheetRow}")
                        if (job.pendingAppend) Hint("Not on the sheet yet", "warn")
                    }
                }
            }

            item {
                Section("Next step") {
                    val (note, tone) = cardNote(job, config, followUps = !canApply)
                    if (note.isNotBlank()) Hint(note, tone)
                    if (!decision.ok && canApply) decision.reasons.drop(1).forEach { Hint(it, "warn") }
                    when {
                        job.sendingAt != null -> {
                            Hint("Started ${formatTime(job.sendingAt)} but did not finish. Check your Sent folder first: if it went out, mark it as delivered by setting the status.", "bad")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { vm.preview(listOf(id), if (job.appliedAt == null) SendKind.APPLY else SendKind.FOLLOW_UP, confirmRetry = true) }) { Text("Send again") }
                                OutlinedButton(onClick = { vm.clearSending(id) }) { Text("It did not send") }
                            }
                        }
                        canApply -> Button(onClick = { vm.preview(listOf(id), SendKind.APPLY) }, enabled = emails.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                            Text(if (config.schedule.dryRun) "Preview application (dry run)" else "Apply now")
                        }
                        gate.quiet -> Button(onClick = { vm.preview(listOf(id), SendKind.FOLLOW_UP) }, enabled = gate.ready, modifier = Modifier.fillMaxWidth()) {
                            Text(if (gate.ready) "Send follow-up" else "Follow-up opens ${gate.opensOn}")
                        }
                    }
                    if (job.lastError.isNotBlank() && job.sendingAt == null) Hint("Last error: ${job.lastError}", "bad")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(onClick = { nav.guide(id) }, label = { Text("Interview prep") })
                        AssistChip(onClick = { vm.viewResume(id) }, label = { Text("See resume") })
                        if (job.applyLink.isNotBlank()) AssistChip(
                            onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(job.applyLink))) } },
                            label = { Text("Open link") },
                        )
                        AssistChip(
                            onClick = {
                                val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, listOf(job.label, job.applyLink, job.emailsRaw).filter { it.isNotBlank() }.joinToString("\n"))
                                context.startActivity(Intent.createChooser(share, "Share job"))
                            },
                            label = { Text("Share") },
                        )
                    }
                }
            }

            item {
                Section("Status and choices") {
                    Dropdown(
                        "Status", job.status,
                        config.statuses.options.map { it.label to it.label }.let { if (config.statuses.options.none { o -> o.label == job.status }) listOf(job.status to job.status) + it else it },
                        { vm.updateJob(id, Pipeline.Patch(status = it)) },
                    )
                    val letters = config.templates.letters
                    if (letters.size > 1) {
                        Dropdown(
                            "Cover letter", job.coverLetterId,
                            listOf("" to "Default (${letters.firstOrNull { it.id == config.templates.defaultLetterId }?.name ?: "Default"})") + letters.map { it.id to it.name },
                            { vm.updateJob(id, Pipeline.Patch(coverLetterId = it)) },
                        )
                    }
                    Dropdown(
                        "Resume", job.resumePick.ifBlank { job.resumeMode },
                        listOf("" to "Use the global setting (${config.templates.resumeMode})", "default" to "Default resume file", "tailored" to "Tailored PDF for this job") +
                            config.meta.resumes.map { it.id to "Saved: ${it.name}" },
                        { pick ->
                            if (pick in listOf("", "default", "tailored")) vm.updateJob(id, Pipeline.Patch(resumePick = "", resumeMode = pick))
                            else vm.updateJob(id, Pipeline.Patch(resumePick = pick))
                        },
                    )
                }
            }

            item {
                Section("Letter that would go out") {
                    val shown = letterText
                    if (shown == null) {
                        Hint("Exactly what would be sent: recipients, subject, attachment and text.")
                        FilledTonalButton(onClick = { letterText = "…" }) { Text("Show the letter") }
                    } else if (shown == "…") {
                        Hint("Writing…")
                    } else {
                        SelectionContainer { Text(shown, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }

            item {
                Section("Details") {
                    Detail("Emails", emails.joinToString(", ").ifBlank { "None yet" })
                    Detail("Contact", job.contactName)
                    Detail("Apply link", job.applyLink)
                    Detail("Source", job.source)
                    Detail("Priority", job.priority)
                    job.extras.filterValues { genuineDetail(it).isNotEmpty() }.forEach { (k, v) ->
                        Detail(config.columns.extras.firstOrNull { it.key == k }?.header ?: k.replace('_', ' ').replaceFirstChar { it.uppercase() }, v)
                    }
                    Detail("Applied", formatTime(job.appliedAt))
                    Detail("Last email", formatTime(job.lastEmailAt))
                    if (job.followUpAt != null) Detail("Follow-up date", formatDay(job.followUpAt))
                    if (job.followUpCount > 0) Detail("Follow-ups sent", job.followUpCount.toString())
                    Detail("Notes", job.notes)
                    if (job.coverLetter.isNotBlank()) Hint("This job has its own cover letter text, which is used instead of the template.")
                }
            }

            if (job.jd.isNotBlank()) {
                item {
                    Section("Job description") {
                        var expanded by remember { mutableStateOf(false) }
                        Text(job.jd, style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded) Int.MAX_VALUE else 8)
                        if (job.jd.length > 400) TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "Show all") }
                    }
                }
            }

            item {
                Section("Timeline") {
                    if (timeline.isEmpty()) Hint("Nothing yet.")
                    timeline.forEachIndexed { index, entry ->
                        if (index > 0) HorizontalDivider()
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(entry.summary, style = MaterialTheme.typography.bodyMedium)
                            Text(formatTime(entry.at) + " · " + entry.kind, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (entry.detail.isNotBlank()) {
                                var open by remember { mutableStateOf(false) }
                                if (open) SelectionContainer { Text(entry.detail, style = Mono) }
                                TextButton(onClick = { open = !open }, contentPadding = PaddingValues(0.dp)) { Text(if (open) "Hide" else "Details") }
                            }
                        }
                    }
                }
            }
        }
    }

    // Writes the letter only when asked: composing can call the AI and build a PDF.
    LaunchedEffect(letterText == "…") {
        if (letterText == "…") {
            val kind = if (job != null && !matchesStatus(job.status, config.statuses.applyWhen) && job.appliedAt != null) SendKind.FOLLOW_UP else SendKind.APPLY
            letterText = vm.letterFor(id, kind).fold({ it.detail() }, { it.message ?: "The letter could not be written." })
        }
    }

    if (confirmDelete && job != null) {
        ConfirmDialog(
            "Remove this job?",
            "It is removed from the phone and its history is kept in the log. The row on your sheet is not touched, so the next sync brings it back unless you delete it there too.",
            "Remove", { vm.deleteJob(id); nav.back() }, { confirmDelete = false }, danger = true,
        )
    }
}

@Composable
private fun Detail(label: String, value: String) {
    if (value.isBlank()) return
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium) }
    }
}
