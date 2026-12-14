package com.abhivanya.bossguide.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhivanya.bossguide.data.SecretStore
import com.abhivanya.bossguide.domain.COLUMN_FIELDS
import com.abhivanya.bossguide.domain.Education
import com.abhivanya.bossguide.domain.Experience
import com.abhivanya.bossguide.domain.ExtraColumn
import com.abhivanya.bossguide.domain.SavedLetter
import com.abhivanya.bossguide.domain.StatusOption
import com.abhivanya.bossguide.domain.describeSchedule
import com.abhivanya.bossguide.ui.AppViewModel
import com.abhivanya.bossguide.ui.components.ChipChoices
import com.abhivanya.bossguide.ui.components.Dropdown
import com.abhivanya.bossguide.ui.components.Field
import com.abhivanya.bossguide.ui.components.Hint
import com.abhivanya.bossguide.ui.components.Section
import com.abhivanya.bossguide.ui.components.SwitchRow
import java.util.UUID

private fun List<String>.csv() = joinToString(", ")
private fun String.fromCsv() = split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

@Composable
fun ProfilePage(vm: AppViewModel) {
    val config by vm.config.collectAsStateWithLifecycle()
    var p by remember(config.profile) { mutableStateOf(config.profile) }
    var skills by remember(config.profile) { mutableStateOf(config.profile.skills.csv()) }
    var newLabel by remember { mutableStateOf("") }
    val pickDefault = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::setDefaultResume) }
    val pickLibrary = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.addResume(it, newLabel); newLabel = "" } }
    val types = arrayOf("application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword")

    Section("Resume", subtitle = "Attached to applications. PDF works best.") {
        if (config.meta.resumeStoredName.isNotBlank()) {
            Text(config.meta.resumeOriginalName.ifBlank { "Default resume" }, style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.viewResume(null) }) { Text("Open") }
                OutlinedButton(onClick = { pickDefault.launch(types) }) { Text("Replace") }
                TextButton(onClick = vm::removeDefaultResume) { Text("Remove") }
            }
        } else {
            Button(onClick = { pickDefault.launch(types) }) { Text("Choose resume file") }
        }
    }
    Section("More resumes", subtitle = "Keep versions for different roles and pick one per job.") {
        config.meta.resumes.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.name, style = MaterialTheme.typography.bodyLarge)
                    Hint(r.originalName)
                }
                IconButton(onClick = { vm.removeResume(r.id) }) { Icon(Icons.Filled.Close, "Remove") }
            }
        }
        Field(newLabel, { newLabel = it }, "Name (for example Frontend)")
        OutlinedButton(onClick = { pickLibrary.launch(types) }) { Text("Add a resume") }
    }

    Section("About you", subtitle = "Fills {{fullName}}, {{email}} and the rest in your letters.") {
        Field(p.fullName, { p = p.copy(fullName = it) }, "Full name")
        Field(p.email, { p = p.copy(email = it) }, "Email", keyboard = KeyboardType.Email)
        Field(p.phone, { p = p.copy(phone = it) }, "Phone", keyboard = KeyboardType.Phone)
        Field(p.location, { p = p.copy(location = it) }, "Location")
        Field(p.headline, { p = p.copy(headline = it) }, "Headline", hint = "For example: Frontend developer, 3 years")
        Field(p.summary, { p = p.copy(summary = it) }, "Summary", singleLine = false, minLines = 3)
        Field(p.links, { p = p.copy(links = it) }, "Links", hint = "LinkedIn, GitHub, portfolio", singleLine = false, minLines = 2)
        Field(skills, { skills = it }, "Skills", hint = "Comma separated. Used to match jobs and tailor the resume.", singleLine = false, minLines = 2)
        Field(p.signature, { p = p.copy(signature = it) }, "Signature", singleLine = false, minLines = 3)
    }

    Section("Experience", subtitle = "Used for the tailored resume PDF.") {
        p.experience.forEachIndexed { i, e ->
            if (i > 0) HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Role ${i + 1}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = { p = p.copy(experience = p.experience.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Filled.Close, "Remove") }
            }
            fun set(x: Experience) { p = p.copy(experience = p.experience.mapIndexed { j, old -> if (j == i) x else old }) }
            Field(e.title, { set(e.copy(title = it)) }, "Title")
            Field(e.company, { set(e.copy(company = it)) }, "Company")
            Field(e.dates, { set(e.copy(dates = it)) }, "Dates")
            Field(e.bullets.joinToString("\n"), { set(e.copy(bullets = it.split('\n'))) }, "What you did (one per line)", singleLine = false, minLines = 3)
        }
        OutlinedButton(onClick = { p = p.copy(experience = p.experience + Experience()) }) { Text("Add a role") }
    }

    Section("Education") {
        p.education.forEachIndexed { i, e ->
            if (i > 0) HorizontalDivider()
            fun set(x: Education) { p = p.copy(education = p.education.mapIndexed { j, old -> if (j == i) x else old }) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Field(e.school, { set(e.copy(school = it)) }, "School")
                    Field(e.credential, { set(e.copy(credential = it)) }, "Degree")
                    Field(e.dates, { set(e.copy(dates = it)) }, "Dates")
                }
                IconButton(onClick = { p = p.copy(education = p.education.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Filled.Close, "Remove") }
            }
        }
        OutlinedButton(onClick = { p = p.copy(education = p.education + Education()) }) { Text("Add education") }
    }

    SaveButton {
        vm.saveConfig("Profile saved.") {
            it.copy(profile = p.copy(
                skills = skills.fromCsv(),
                experience = p.experience.map { e -> e.copy(bullets = e.bullets.map(String::trim).filter(String::isNotEmpty)) },
            ))
        }
    }
}

@Composable
fun LettersPage(vm: AppViewModel) {
    val config by vm.config.collectAsStateWithLifecycle()
    var t by remember(config.templates) { mutableStateOf(config.templates) }
    var aiKey by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(false) }
    var editing by remember(config.templates) { mutableStateOf(config.templates.defaultLetterId) }
    LaunchedEffect(Unit) { hasKey = vm.hasSecret(SecretStore.AI_KEY) }

    Hint("Use {{company}}, {{role}}, {{contactName|Sir/Ma'am}}, {{fullName}}, {{headline}}, {{applyLink}}, {{signature}} and the other fields in the subject and body.")

    Section("Application email") {
        Field(t.subject, { t = t.copy(subject = it) }, "Subject")
        val letters = t.letters.ifEmpty { listOf(SavedLetter("default", "Default", t.coverLetter)) }
        if (letters.size > 1) Dropdown("Letter", editing, letters.map { it.id to it.name + if (it.id == t.defaultLetterId) " (default)" else "" }, { editing = it })
        val current = letters.firstOrNull { it.id == editing } ?: letters.first()
        fun setLetter(x: SavedLetter) {
            val list = letters.map { if (it.id == x.id) x else it }
            t = t.copy(letters = list, coverLetter = list.firstOrNull { it.id == t.defaultLetterId }?.body ?: t.coverLetter)
        }
        Field(current.name, { setLetter(current.copy(name = it)) }, "Letter name")
        Field(current.body, { setLetter(current.copy(body = it)) }, "Cover letter", singleLine = false, minLines = 8)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val id = UUID.randomUUID().toString().take(8)
                t = t.copy(letters = letters + SavedLetter(id, "Letter ${letters.size + 1}", current.body))
                editing = id
            }) { Text("Add a letter") }
            if (current.id != t.defaultLetterId) TextButton(onClick = { t = t.copy(defaultLetterId = current.id, coverLetter = current.body) }) { Text("Make default") }
            if (letters.size > 1 && current.id != t.defaultLetterId) TextButton(onClick = {
                t = t.copy(letters = letters.filter { it.id != current.id }); editing = t.defaultLetterId
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
        Dropdown(
            "Resume to attach", t.resumeMode,
            listOf("default" to "Default resume file", "tailored" to "Tailored PDF for each job"),
            { t = t.copy(resumeMode = it) },
        )
    }

    Section("Follow-up email") {
        Field(t.followUpSubject, { t = t.copy(followUpSubject = it) }, "Subject")
        Field(t.followUpBody, { t = t.copy(followUpBody = it) }, "Body", singleLine = false, minLines = 6)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(t.followUpAfterDays.toString(), { v -> v.toIntOrNull()?.let { t = t.copy(followUpAfterDays = it.coerceIn(1, 60)) } }, "After days", Modifier.weight(1f), keyboard = KeyboardType.Number)
            Field(t.maxFollowUps.toString(), { v -> v.toIntOrNull()?.let { t = t.copy(maxFollowUps = it.coerceIn(0, 10)) } }, "Most per job", Modifier.weight(1f), keyboard = KeyboardType.Number)
        }
        SwitchRow("Attach the resume to follow-ups", t.attachResumeOnFollowUp, { t = t.copy(attachResumeOnFollowUp = it) })
    }

    Section("AI", subtitle = "Optional. Rewrites each letter for the job, and writes sharper interview guides. Any OpenAI-compatible service.") {
        SwitchRow("Use AI for letters", t.useAi, { t = t.copy(useAi = it) })
        Field(t.aiBaseUrl, { t = t.copy(aiBaseUrl = it) }, "API address", keyboard = KeyboardType.Uri)
        Field(t.aiModel, { t = t.copy(aiModel = it) }, "Model")
        Field(aiKey, { aiKey = it }, if (hasKey) "API key (saved; type to replace)" else "API key", secret = true)
    }

    SaveButton {
        vm.saveConfig("Letters saved.") { it.copy(templates = t) }
        if (aiKey.isNotBlank()) { vm.saveSecret(SecretStore.AI_KEY, aiKey, "Letters and key saved."); aiKey = ""; hasKey = true }
    }
}

private val TONES = listOf("pending" to "To do", "waiting" to "Waiting", "active" to "In talks", "good" to "Good", "bad" to "Bad", "closed" to "Closed")

@Composable
fun StatusesPage(vm: AppViewModel) {
    val config by vm.config.collectAsStateWithLifecycle()
    var s by remember(config.statuses) { mutableStateOf(config.statuses) }
    val labels = s.options.map { it.label }.filter { it.isNotBlank() }

    Section("Status list", subtitle = "Same words as the status column on your sheet. The colour group decides follow-ups and counts.") {
        s.options.forEachIndexed { i, opt ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                fun set(x: StatusOption) { s = s.copy(options = s.options.mapIndexed { j, o -> if (j == i) x else o }) }
                Field(opt.label, { set(opt.copy(label = it)) }, "Label", Modifier.weight(1.2f))
                Dropdown("Group", opt.tone, TONES, { set(opt.copy(tone = it)) }, Modifier.weight(1f))
                IconButton(onClick = { s = s.copy(options = s.options.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Filled.Close, "Remove") }
            }
        }
        OutlinedButton(onClick = { s = s.copy(options = s.options + StatusOption("", "active")) }) { Text("Add a status") }
    }
    Section("Rules") {
        Dropdown("New jobs start as", s.defaultStatus, labels.map { it to it }, { s = s.copy(defaultStatus = it) })
        Text("Apply to jobs marked", style = MaterialTheme.typography.labelLarge)
        ChipChoices(labels.map { it to it }, s.applyWhen.toSet()) { v -> s = s.copy(applyWhen = s.applyWhen.toggle(v)) }
        Dropdown("After applying, set", s.afterApply, labels.map { it to it }, { s = s.copy(afterApply = it) })
        Text("Follow up on jobs marked", style = MaterialTheme.typography.labelLarge)
        ChipChoices(labels.map { it to it }, s.followUpWhen.toSet()) { v -> s = s.copy(followUpWhen = s.followUpWhen.toggle(v)) }
        Dropdown("After a follow-up, set", s.afterFollowUp, labels.map { it to it }, { s = s.copy(afterFollowUp = it) })
    }
    SaveButton { vm.saveConfig("Statuses saved.") { it.copy(statuses = s) } }
}

private fun List<String>.toggle(v: String) = if (contains(v)) this - v else this + v

@Composable
fun ColumnsPage(vm: AppViewModel) {
    val config by vm.config.collectAsStateWithLifecycle()
    var map by remember(config.columns) { mutableStateOf(config.columns.map) }
    var extras by remember(config.columns) { mutableStateOf(config.columns.extras) }
    val headers = config.meta.headers.filter { it.isNotBlank() }
    val choices = listOf("" to "Not on the sheet") + headers.map { it to it }

    Hint(if (headers.isEmpty()) "Connect and sync a sheet to pick from its columns. You can also type the column names." else "Pick the sheet column for each field. Unused columns are left alone.")
    listOf("job" to "Job details", "tracking" to "Tracking (written by Boss Guide)").forEach { (group, title) ->
        Section(title) {
            COLUMN_FIELDS.filter { it.group == group }.forEach { f ->
                val value = map[f.key].orEmpty()
                if (headers.isEmpty()) Field(value, { map = map + (f.key to it) }, f.label, hint = f.hint)
                else {
                    Dropdown(f.label, value, if (value.isNotBlank() && value !in headers) choices + (value to "$value (not found)") else choices, { map = map + (f.key to it) })
                    Hint(f.hint)
                }
            }
        }
    }
    Section("Extra columns", subtitle = "Read into each job and usable in letters as {{key}}. Salary, work_mode and employment_type feed the send filters.") {
        extras.forEachIndexed { i, e ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                fun set(x: ExtraColumn) { extras = extras.mapIndexed { j, o -> if (j == i) x else o } }
                Field(e.key, { set(e.copy(key = it.lowercase().replace(Regex("[^a-z0-9_]"), "_"))) }, "Key", Modifier.weight(1f))
                if (headers.isEmpty()) Field(e.header, { set(e.copy(header = it)) }, "Column", Modifier.weight(1f))
                else Dropdown("Column", e.header, choices.drop(1), { set(e.copy(header = it)) }, Modifier.weight(1f))
                IconButton(onClick = { extras = extras.filterIndexed { j, _ -> j != i } }) { Icon(Icons.Filled.Close, "Remove") }
            }
        }
        OutlinedButton(onClick = { extras = extras + ExtraColumn("", "") }) { Text("Add a column") }
    }
    Column(Modifier.fillMaxWidth()) {
        SaveButton { vm.saveConfig("Columns saved. Sync to read the sheet with them.") { it.copy(columns = it.columns.copy(map = map, extras = extras.filter { e -> e.key.isNotBlank() && e.header.isNotBlank() })) } }
    }
}

private val DAYS = listOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 0 to "Sun")

@Composable
fun SchedulePage(vm: AppViewModel) {
    val config by vm.config.collectAsStateWithLifecycle()
    var s by remember(config.schedule) { mutableStateOf(config.schedule) }

    Section("Automatic sending") {
        SwitchRow("Run the queue on a schedule", s.enabled, { s = s.copy(enabled = it) }, if (s.enabled) describeSchedule(s) else "Off")
        Text("Days", style = MaterialTheme.typography.labelLarge)
        ChipChoices(DAYS.map { it.first.toString() to it.second }, s.days.map { it.toString() }.toSet()) { v ->
            val d = v.toInt(); s = s.copy(days = if (d in s.days) s.days - d else (s.days + d).sorted())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(s.hour.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(hour = it.coerceIn(0, 23)) } }, "Hour (0–23)", Modifier.weight(1f), keyboard = KeyboardType.Number)
            Field(s.minute.toString().padStart(2, '0'), { v -> v.toIntOrNull()?.let { s = s.copy(minute = it.coerceIn(0, 59)) } }, "Minute", Modifier.weight(1f), keyboard = KeyboardType.Number)
        }
        Field(s.timezone, { s = s.copy(timezone = it) }, "Time zone", hint = "For example Asia/Kolkata")
        SwitchRow("Catch up when the phone was off", s.catchUp, { s = s.copy(catchUp = it) }, "Runs a missed slot later the same day.")
    }
    Section("What a run does") {
        SwitchRow("Dry run", s.dryRun, { s = s.copy(dryRun = it) }, "Prepares and logs the letters without emailing. Turn off when the letters look right.")
        SwitchRow("Sync the sheet first", s.syncBeforeRun, { s = s.copy(syncBeforeRun = it) })
        SwitchRow("Send applications", s.applyEnabled, { s = s.copy(applyEnabled = it) })
        SwitchRow("Send follow-ups", s.followUpEnabled, { s = s.copy(followUpEnabled = it) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(s.maxAppliesPerRun.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(maxAppliesPerRun = it.coerceIn(0, 100)) } }, "Applications per run", Modifier.weight(1f), keyboard = KeyboardType.Number)
            Field(s.maxFollowUpsPerRun.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(maxFollowUpsPerRun = it.coerceIn(0, 100)) } }, "Follow-ups per run", Modifier.weight(1f), keyboard = KeyboardType.Number)
        }
        Hint("Gmail allows about 500 emails a day. Keep runs small so replies stay manageable.")
    }
    SaveButton { vm.saveConfig("Schedule saved.") { it.copy(schedule = s.copy(lastRunSlot = it.schedule.lastRunSlot)) } }
}

@Composable
fun FiltersPage(vm: AppViewModel) {
    val config by vm.config.collectAsStateWithLifecycle()
    var f by remember(config.filters) { mutableStateOf(config.filters) }
    var locations by remember(config.filters) { mutableStateOf(config.filters.locations.csv()) }
    var modes by remember(config.filters) { mutableStateOf(config.filters.workModes.csv()) }
    var types by remember(config.filters) { mutableStateOf(config.filters.employmentTypes.csv()) }
    var min by remember(config.filters) { mutableStateOf(config.filters.salaryMin?.toLong()?.toString().orEmpty()) }
    var max by remember(config.filters) { mutableStateOf(config.filters.salaryMax?.toLong()?.toString().orEmpty()) }

    Section("Hold back jobs that do not fit", subtitle = "Held jobs stay on the list with the reason; nothing is emailed to them.") {
        SwitchRow("Use send filters", f.enabled, { f = f.copy(enabled = it) })
        Field(locations, { locations = it }, "Locations", hint = "Comma separated. For example: Bengaluru, Remote")
        Field(modes, { modes = it }, "Work modes", hint = "For example: Remote, Hybrid")
        Field(types, { types = it }, "Employment types", hint = "For example: Full-time")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(min, { min = it.filter(Char::isDigit) }, "Salary at least", Modifier.weight(1f), keyboard = KeyboardType.Number)
            Field(max, { max = it.filter(Char::isDigit) }, "Salary at most", Modifier.weight(1f), keyboard = KeyboardType.Number)
        }
        Hint("Yearly, in rupees. “12 LPA”, “1.2 Cr” and “50k” on the sheet are understood.")
        SwitchRow("Send when the salary is unknown", f.allowUnknownSalary, { f = f.copy(allowUnknownSalary = it) })
    }
    SaveButton {
        vm.saveConfig("Filters saved.") {
            it.copy(filters = f.copy(
                locations = locations.fromCsv(), workModes = modes.fromCsv(), employmentTypes = types.fromCsv(),
                salaryMin = min.toDoubleOrNull(), salaryMax = max.toDoubleOrNull(),
            ))
        }
    }
}

@Composable
private fun SaveButton(onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text("Save") }
}
