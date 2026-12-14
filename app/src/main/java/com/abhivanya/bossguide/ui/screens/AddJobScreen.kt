package com.abhivanya.bossguide.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhivanya.bossguide.domain.guessFromPost
import com.abhivanya.bossguide.domain.parseEmails
import com.abhivanya.bossguide.ui.AppViewModel
import com.abhivanya.bossguide.ui.Nav
import com.abhivanya.bossguide.ui.components.BackBar
import com.abhivanya.bossguide.ui.components.Field
import com.abhivanya.bossguide.ui.components.Hint
import com.abhivanya.bossguide.ui.components.Section
import com.abhivanya.bossguide.work.Pipeline

@Composable
fun AddJobScreen(vm: AppViewModel, nav: Nav, editId: String?) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val config by vm.config.collectAsStateWithLifecycle()
    val shared by vm.shared.collectAsStateWithLifecycle()
    val editing = editId?.let { id -> jobs.firstOrNull { it.id == id } }
    val context = LocalContext.current

    var company by rememberSaveable { mutableStateOf(editing?.company.orEmpty()) }
    var role by rememberSaveable { mutableStateOf(editing?.role.orEmpty()) }
    var location by rememberSaveable { mutableStateOf(editing?.location.orEmpty()) }
    var emails by rememberSaveable { mutableStateOf(editing?.emailsRaw.orEmpty()) }
    var contact by rememberSaveable { mutableStateOf(editing?.contactName.orEmpty()) }
    var link by rememberSaveable { mutableStateOf(editing?.applyLink.orEmpty()) }
    var source by rememberSaveable { mutableStateOf(editing?.source.orEmpty()) }
    var priority by rememberSaveable { mutableStateOf(editing?.priority.orEmpty()) }
    var salary by rememberSaveable { mutableStateOf(editing?.extras?.get("salary").orEmpty()) }
    var workMode by rememberSaveable { mutableStateOf(editing?.extras?.get("work_mode").orEmpty()) }
    var jd by rememberSaveable { mutableStateOf(editing?.jd.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(editing?.notes.orEmpty()) }
    var coverLetter by rememberSaveable { mutableStateOf(editing?.coverLetter.orEmpty()) }
    var post by rememberSaveable { mutableStateOf("") }

    fun fill(input: Pipeline.NewJob) {
        if (company.isBlank()) company = input.company
        if (role.isBlank()) role = input.role
        if (location.isBlank()) location = input.location
        if (emails.isBlank()) emails = input.emails
        if (link.isBlank()) link = input.applyLink
        if (source.isBlank()) source = input.source
        if (salary.isBlank()) salary = input.salary
        if (workMode.isBlank()) workMode = input.workMode
        if (jd.isBlank()) jd = input.jd
    }

    LaunchedEffect(shared) {
        val s = shared ?: return@LaunchedEffect
        if (editId == null) fill(s)
        vm.consumeShared()
    }

    fun input() = Pipeline.NewJob(
        company = company.trim(), role = role.trim(), location = location.trim(), jd = jd.trim(), contactName = contact.trim(),
        emails = emails.trim(), applyLink = link.trim(), source = source.trim(), priority = priority.trim(), notes = notes.trim(),
        salary = salary.trim(), workMode = workMode.trim(),
    )

    Scaffold(topBar = { BackBar(if (editing != null) "Edit job" else "Add a job", nav::back) }) { inner ->
        Column(
            Modifier.fillMaxSize().padding(inner).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (editing == null) {
                Section("Quick fill", subtitle = "Paste a job post (LinkedIn, WhatsApp, email). Boss Guide picks out the company, role, emails and link.") {
                    Field(post, { post = it }, "Job post", singleLine = false, minLines = 3)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                            post = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        }) { Text("Paste") }
                        FilledTonalButton(onClick = {
                            val g = guessFromPost("", post)
                            fill(Pipeline.NewJob(g.company, g.role, g.location, g.jd, emails = g.emails, applyLink = g.applyLink, source = g.source, salary = g.salary, workMode = g.workMode))
                            vm.say(if (g.emails.isBlank()) "Filled what could be found. No email in the post: add one to apply." else "Filled from the post. Check the fields below.")
                        }, enabled = post.isNotBlank()) { Text("Fill the form") }
                    }
                    Hint("Tip: in any app, Share a job post → Boss Guide does the same.")
                }
            }

            Section("The job") {
                Field(company, { company = it }, "Company")
                Field(role, { role = it }, "Role")
                Field(location, { location = it }, "Location")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(workMode, { workMode = it }, "Work mode", Modifier.weight(1f))
                    Field(salary, { salary = it }, "Salary", Modifier.weight(1f))
                }
                Field(jd, { jd = it }, "Job description", hint = "Used for the cover letter, a tailored resume and interview prep.", singleLine = false, minLines = 4)
            }

            Section("Who to email") {
                Field(
                    emails, { emails = it }, "Emails", keyboard = KeyboardType.Email,
                    hint = parseEmails(emails).let { list ->
                        when {
                            emails.isBlank() -> "Separate several with commas. The first is To, the rest are CC."
                            list.isEmpty() -> "No valid email address yet."
                            else -> "To ${list.first()}" + if (list.size > 1) ", CC ${list.drop(1).joinToString(", ")}" else ""
                        }
                    },
                )
                Field(contact, { contact = it }, "Contact name", hint = "For the greeting. Leave blank for “Sir/Ma'am”.")
                Field(link, { link = it }, "Apply link", keyboard = KeyboardType.Uri)
            }

            Section("Extra") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(source, { source = it }, "Source", Modifier.weight(1f))
                    Field(priority, { priority = it }, "Priority", Modifier.weight(1f), hint = "High goes first")
                }
                Field(notes, { notes = it }, "Private notes", singleLine = false, minLines = 2)
                if (editing != null) {
                    Field(coverLetter, { coverLetter = it }, "Own cover letter (optional)", hint = "If filled, sent instead of the template.", singleLine = false, minLines = 3)
                }
            }

            if (editing == null) {
                Hint(
                    if (config.sheet.spreadsheetId.isBlank()) "No sheet is connected, so the job stays on the phone for now. It goes onto your sheet once you connect one."
                    else "The job is also added as a new row on “${config.meta.spreadsheetTitle.ifBlank { "your sheet" }}”.",
                )
                Button(
                    onClick = { vm.addJob(input(), applyNow = true) { id -> nav.back(); nav.job(id) } },
                    enabled = (company.isNotBlank() || role.isNotBlank()) && parseEmails(emails).isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (config.schedule.dryRun) "Save and preview the application" else "Save and apply") }
                OutlinedButton(
                    onClick = { vm.addJob(input(), applyNow = false) { id -> nav.back(); nav.job(id) } },
                    enabled = company.isNotBlank() || role.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Save for later") }
            } else {
                Button(
                    onClick = {
                        vm.updateJob(
                            editing.id,
                            Pipeline.Patch(
                                company = company.trim(), role = role.trim(), location = location.trim(), jd = jd.trim(),
                                contactName = contact.trim(), emailsRaw = emails.trim(), applyLink = link.trim(), source = source.trim(),
                                priority = priority.trim(), notes = notes.trim(), coverLetter = coverLetter.trim(),
                            ),
                        )
                        nav.back()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Save changes") }
                Hint("Changes are written to the sheet row too. Salary and work mode are edited on the sheet.")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
