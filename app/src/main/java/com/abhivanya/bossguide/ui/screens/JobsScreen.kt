package com.abhivanya.bossguide.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.Job
import com.abhivanya.bossguide.domain.OpenJobQuery
import com.abhivanya.bossguide.domain.SendKind
import com.abhivanya.bossguide.domain.followGateFor
import com.abhivanya.bossguide.domain.matchesOpenJob
import com.abhivanya.bossguide.domain.matchesStatus
import com.abhivanya.bossguide.domain.parseEmails
import com.abhivanya.bossguide.domain.priorityRank
import com.abhivanya.bossguide.domain.sameText
import com.abhivanya.bossguide.domain.sendDecisionFor
import com.abhivanya.bossguide.ui.AppViewModel
import com.abhivanya.bossguide.ui.Nav
import com.abhivanya.bossguide.ui.components.EmptyState
import com.abhivanya.bossguide.ui.components.Field
import com.abhivanya.bossguide.ui.components.StatusPill
import com.abhivanya.bossguide.ui.components.ago
import com.abhivanya.bossguide.ui.theme.toneColor

@OptIn(ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun JobsScreen(vm: AppViewModel, nav: Nav, followUps: Boolean) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val config by vm.config.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf(if (followUps) "due" else "") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var open by remember { mutableStateOf(OpenJobQuery()) }
    var openOnly by rememberSaveable { mutableStateOf(false) }

    val kind = if (followUps) SendKind.FOLLOW_UP else SendKind.APPLY
    val visible = remember(jobs, config, query, status, open, openOnly, followUps) {
        filterJobs(jobs, config, query, status, open, openOnly, followUps)
    }
    val selecting = selected.isNotEmpty()

    val chips: List<Pair<String, String>> = if (followUps) listOf(
        "due" to "Due now (${jobs.count { followGateFor(it, config).ready }})",
        "later" to "Later",
        "" to "All sent",
    ) else listOf("" to "All (${jobs.size})", "ready" to "Ready to apply") +
        config.statuses.options.map { opt -> opt.label to "${opt.label} (${jobs.count { sameText(it.status, opt.label) }})" }

    Scaffold(
        floatingActionButton = {
            if (!selecting && !followUps) {
                ExtendedFloatingActionButton(onClick = { nav.add() }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add job") })
            }
        },
        bottomBar = {
            if (selecting) {
                BottomAppBar(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Filled.Close, "Clear selection") }
                    Text("${selected.size} selected", Modifier.weight(1f))
                    TextButton(onClick = { selected = visible.map { it.id }.toSet() }) { Text("All") }
                    Button(onClick = { vm.preview(selected.toList(), kind); selected = emptySet() }) {
                        Text(if (followUps) "Follow up" else "Apply")
                    }
                }
            }
        },
    ) { inner ->
        PullToRefreshBox(
            isRefreshing = busy == "Syncing…",
            onRefresh = { vm.sync() },
            modifier = Modifier.fillMaxSize().padding(inner),
        ) {
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text(if (followUps) "Follow-ups" else "Jobs", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(vertical = 4.dp))
                    if (followUps) {
                        Text(
                            "A follow-up opens ${config.templates.followUpAfterDays} days after the application, up to ${config.templates.maxFollowUps} per job, and only while there is no reply.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Search company, role, email…") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
                        singleLine = true,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(chips) { (value, label) ->
                            FilterChip(selected = status == value, onClick = { status = value }, label = { Text(label) })
                        }
                        if (!followUps) item {
                            FilterChip(selected = showFilters || openOnly, onClick = { showFilters = !showFilters }, label = { Text("More filters") })
                        }
                    }
                }
                if (showFilters && !followUps) {
                    item { OpenFilters(open, openOnly, { open = it }, { openOnly = it }) }
                }
                if (visible.isEmpty()) {
                    item {
                        EmptyState(
                            if (jobs.isEmpty()) "No jobs yet" else "Nothing here",
                            when {
                                jobs.isEmpty() && config.sheet.spreadsheetId.isNotBlank() -> "Pull down to read your sheet, or add a job yourself."
                                jobs.isEmpty() -> "Add a job, share a job post into Boss Guide, or connect a sheet in Settings."
                                followUps -> "No follow-ups match. They open a few days after each application."
                                else -> "Try another filter."
                            },
                        ) {
                            if (jobs.isEmpty()) Button(onClick = { nav.add() }) { Text("Add a job") }
                        }
                    }
                }
                items(visible, key = { it.id }) { job ->
                    JobCard(
                        job, config, followUps,
                        checked = job.id in selected,
                        selecting = selecting,
                        onClick = { if (selecting) selected = selected.toggle(job.id) else nav.job(job.id) },
                        onLongClick = { selected = selected.toggle(job.id) },
                    )
                }
            }
        }
    }
}

private fun Set<String>.toggle(id: String) = if (id in this) this - id else this + id

private fun filterJobs(jobs: List<Job>, config: AppConfig, query: String, status: String, open: OpenJobQuery, openOnly: Boolean, followUps: Boolean): List<Job> {
    val q = query.trim().lowercase()
    val list = jobs.asSequence()
        .filter { q.isEmpty() || it.searchText.contains(q) }
        .filter { job ->
            if (followUps) {
                val gate = followGateFor(job, config)
                when (status) {
                    "due" -> gate.ready
                    "later" -> gate.quiet && !gate.ready
                    else -> gate.quiet || job.followUpCount > 0
                }
            } else when (status) {
                "" -> true
                "ready" -> matchesStatus(job.status, config.statuses.applyWhen) && parseEmails(job.emailsRaw).isNotEmpty() && !job.missingFromSheet && sendDecisionFor(job, config).ok
                else -> sameText(job.status, status)
            }
        }
        .filter { !openOnly || matchesOpenJob(it, config, open) }
        .toList()
    return if (followUps) list.sortedBy { it.lastEmailAt ?: Long.MAX_VALUE }
    else list.sortedWith(compareBy<Job> { priorityRank(it.priority) }.thenByDescending { it.updatedAt })
}

@Composable
private fun OpenFilters(query: OpenJobQuery, on: Boolean, onChange: (OpenJobQuery) -> Unit, onToggle: (Boolean) -> Unit) {
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.abhivanya.bossguide.ui.components.SwitchRow("Use these filters", on, onToggle, "Find open jobs by place, skill, mode and pay.")
            Field(query.location, { onChange(query.copy(location = it)) }, "Location")
            Field(query.skill, { onChange(query.copy(skill = it)) }, "Skill")
            Field(query.experience, { onChange(query.copy(experience = it)) }, "Experience")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(query.workMode, { onChange(query.copy(workMode = it)) }, "Work mode", Modifier.weight(1f))
                Field(query.employment, { onChange(query.copy(employment = it)) }, "Employment", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(query.salaryMin?.let { formatNumber(it) }.orEmpty(), { onChange(query.copy(salaryMin = it.toDoubleOrNull())) }, "Salary from", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
                Field(query.salaryMax?.let { formatNumber(it) }.orEmpty(), { onChange(query.copy(salaryMax = it.toDoubleOrNull())) }, "Salary to", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
            }
        }
    }
}

private fun formatNumber(value: Double) = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JobCard(job: Job, config: AppConfig, followUps: Boolean, checked: Boolean, selecting: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (checked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
        ),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            if (selecting) {
                Checkbox(checked = checked, onCheckedChange = { onClick() })
                Spacer(Modifier.width(4.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        job.role.ifBlank { "Untitled role" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusPill(job.status, config.statuses.options)
                }
                Text(
                    listOf(job.company, job.location).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "No company" },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                val (note, tone) = cardNote(job, config, followUps)
                if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = toneColor(tone), maxLines = 2)
            }
        }
    }
}

/** The one line under a job that says what happens next. */
fun cardNote(job: Job, config: AppConfig, followUps: Boolean): Pair<String, String> {
    if (job.sendingAt != null) return "A send did not finish. Open to check and retry." to "bad"
    if (job.lastError.isNotBlank()) return job.lastError to "bad"
    if (job.missingFromSheet) return "No longer on the sheet." to "muted"
    if (job.pendingAppend) return "Saved on the phone. Goes onto the sheet at the next sync." to "warn"
    if (followUps) {
        val gate = followGateFor(job, config)
        return when {
            gate.ready -> "Follow-up ${job.followUpCount + 1} of ${config.templates.maxFollowUps} is due. Last email ${ago(job.lastEmailAt)}." to "good"
            gate.wait.isNotBlank() -> gate.wait to "muted"
            else -> "Last email ${ago(job.lastEmailAt)}." to "muted"
        }
    }
    if (matchesStatus(job.status, config.statuses.applyWhen)) {
        if (parseEmails(job.emailsRaw).isEmpty()) return "Add a contact email to apply." to "warn"
        val decision = sendDecisionFor(job, config)
        if (!decision.ok) return "Held by filters: ${decision.reasons.first()}" to "warn"
        return "Ready to apply → ${parseEmails(job.emailsRaw).first()}" to "good"
    }
    if (job.appliedAt != null) return "Applied ${ago(job.appliedAt)}" + (if (job.followUpCount > 0) " · ${job.followUpCount} follow-up${if (job.followUpCount == 1) "" else "s"}" else "") to "muted"
    return "" to "muted"
}
