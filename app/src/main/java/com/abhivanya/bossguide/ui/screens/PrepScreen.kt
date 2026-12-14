package com.abhivanya.bossguide.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhivanya.bossguide.domain.PrepItem
import com.abhivanya.bossguide.domain.StoredGuide
import com.abhivanya.bossguide.domain.toneFor
import com.abhivanya.bossguide.ui.AppViewModel
import com.abhivanya.bossguide.ui.Nav
import com.abhivanya.bossguide.ui.components.BackBar
import com.abhivanya.bossguide.ui.components.EmptyState
import com.abhivanya.bossguide.ui.components.Hint
import com.abhivanya.bossguide.ui.components.Section
import com.abhivanya.bossguide.ui.components.StatusPill
import com.abhivanya.bossguide.ui.theme.Mono

@Composable
fun PrepScreen(vm: AppViewModel, nav: Nav) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val config by vm.config.collectAsStateWithLifecycle()
    var withGuide by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(jobs) { withGuide = vm.guideIds() }

    // Jobs in talks first, then those with a guide, then everything applied to.
    val ranked = remember(jobs, config, withGuide) {
        jobs.filter { it.appliedAt != null || it.id in withGuide || toneFor(it.status, config.statuses.options) in listOf("active", "good") }
            .sortedWith(
                compareByDescending<com.abhivanya.bossguide.domain.Job> { toneFor(it.status, config.statuses.options) in listOf("active", "good") }
                    .thenByDescending { it.id in withGuide }
                    .thenByDescending { it.updatedAt },
            )
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Interview prep", style = MaterialTheme.typography.headlineSmall)
            Text(
                "A guide per job from its description: likely rounds, what they look for, questions with answers, and a short plan. Works offline; an AI key makes it sharper.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (ranked.isEmpty()) {
            item { EmptyState("No interviews yet", "Jobs you have applied to show up here. You can also open any job and tap Interview prep.") }
        }
        items(ranked, key = { it.id }) { job ->
            Card(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { nav.guide(job.id) },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(job.role.ifBlank { "Untitled role" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(job.company, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        Hint(if (job.id in withGuide) "Guide ready" else "No guide yet", if (job.id in withGuide) "good" else "muted")
                    }
                    StatusPill(job.status, config.statuses.options)
                }
            }
        }
    }
}

@Composable
fun GuideScreen(vm: AppViewModel, nav: Nav, id: String) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val job = jobs.firstOrNull { it.id == id }
    var stored by remember { mutableStateOf<StoredGuide?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(id) { stored = vm.guide(id); loaded = true }

    Scaffold(topBar = { BackBar(job?.let { "Prep · ${it.company.ifBlank { it.role }}" } ?: "Prep", nav::back) }) { inner ->
        val s = stored
        if (job == null) { EmptyState("This job is gone", ""); return@Scaffold }
        if (s == null) {
            Column(Modifier.padding(inner)) {
                if (loaded) EmptyState(
                    "No guide yet",
                    if (job.jd.isBlank()) "Add the job description first for a guide that fits this role. A general one works too." else "Written from the job description in a few seconds.",
                ) { Button(onClick = { vm.writeGuide(id) { stored = it } }) { Text("Write the guide") } }
            }
            return@Scaffold
        }
        val guide = s.guide
        val all = guide.sections.filter { it.included }.flatMap { it.items }
        val done = all.count { it.practiced }

        LazyColumn(Modifier.fillMaxSize().padding(inner), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Section(guide.brief.role.ifBlank { job.role }, subtitle = guide.brief.company.ifBlank { job.company }) {
                    if (all.isNotEmpty()) {
                        LinearProgressIndicator(progress = { done.toFloat() / all.size }, modifier = Modifier.fillMaxWidth())
                        Hint("$done of ${all.size} practised")
                    }
                    if (guide.brief.stack.isNotEmpty()) Hint("Stack: " + guide.brief.stack.joinToString(", "))
                    Bullets("What they look for", guide.brief.whatTheyLookFor)
                    Bullets("Focus your study on", guide.brief.studyFocus)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.writeGuide(id) { stored = it } }) { Text("Write again") }
                    }
                    Hint(when (s.source) { "ai" -> "Written by AI."; "mixed" -> "AI brief with the built-in question bank."; else -> "Built-in guide. Add an AI key in Settings → Letters for a sharper one." })
                }
            }
            if (guide.brief.rounds.isNotEmpty()) {
                item {
                    Section("Likely rounds") {
                        guide.brief.rounds.forEach { r ->
                            Column {
                                Text(r.name, style = MaterialTheme.typography.titleSmall)
                                if (r.focus.isNotBlank()) Text(r.focus, style = MaterialTheme.typography.bodyMedium)
                                if (r.tip.isNotBlank()) Hint("Tip: ${r.tip}")
                            }
                        }
                    }
                }
            }
            if (guide.fit.matching.isNotEmpty() || guide.fit.missing.isNotEmpty()) {
                item {
                    Section("You and this role") {
                        Bullets("Matches", guide.fit.matching)
                        Bullets("Gaps to prepare", guide.fit.missing)
                        Bullets("How to talk about it", guide.fit.howToTalk)
                    }
                }
            }
            guide.sections.filter { it.included && it.items.isNotEmpty() }.forEach { section ->
                item(key = section.id) {
                    Section(section.title, subtitle = section.reason.ifBlank { null }) {
                        section.items.forEachIndexed { index, item ->
                            if (index > 0) HorizontalDivider()
                            QuestionRow(item) { practiced -> vm.markPracticed(id, item.id, practiced) { stored = it } }
                        }
                    }
                }
            }
            if (guide.plan.isNotEmpty()) {
                item {
                    Section("Plan") {
                        guide.plan.forEach { day -> Bullets(day.day, day.tasks) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bullets(title: String, lines: List<String>) {
    if (lines.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        lines.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun QuestionRow(item: PrepItem, onPracticed: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
            Checkbox(checked = item.practiced, onCheckedChange = onPracticed)
            Column(Modifier.weight(1f).padding(top = 12.dp)) {
                Text(item.question, style = MaterialTheme.typography.bodyLarge)
                val tags = listOfNotNull(item.difficulty) + item.topics
                if (tags.isNotEmpty()) Hint(tags.joinToString(" · "))
            }
        }
        if (open) {
            Column(Modifier.padding(start = 48.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (item.why.isNotBlank()) Hint("Why they ask: ${item.why}")
                if (item.approach.isNotBlank()) SelectionContainer { Text(item.approach, style = MaterialTheme.typography.bodyMedium) }
                if (item.answer.isNotBlank()) SelectionContainer { Text(item.answer, style = MaterialTheme.typography.bodyMedium) }
                if (item.code.isNotBlank()) {
                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        SelectionContainer {
                            Text(item.code, style = Mono, modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp), softWrap = false)
                        }
                    }
                }
            }
        }
    }
}
