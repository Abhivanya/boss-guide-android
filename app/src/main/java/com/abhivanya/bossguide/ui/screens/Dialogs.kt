package com.abhivanya.bossguide.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.abhivanya.bossguide.data.RunRecord
import com.abhivanya.bossguide.domain.SendKind
import com.abhivanya.bossguide.ui.AppViewModel
import com.abhivanya.bossguide.ui.PreviewState
import com.abhivanya.bossguide.ui.components.Hint
import com.abhivanya.bossguide.ui.components.formatTime
import com.abhivanya.bossguide.ui.theme.Mono
import com.abhivanya.bossguide.ui.theme.toneColor

/** Shows every letter before anything is sent, and the jobs held back with the reason. */
@Composable
fun PreviewDialog(vm: AppViewModel, state: PreviewState) {
    Dialog(onDismissRequest = vm::closePreview, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.94f).heightIn(max = 720.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val result = state.result
                val following = state.kind == SendKind.FOLLOW_UP
                Text(
                    when {
                        result == null -> if (following) "Preparing follow-ups" else "Preparing applications"
                        result.dryRun -> "Dry run preview"
                        else -> "Check before sending"
                    },
                    style = MaterialTheme.typography.titleLarge,
                )
                when {
                    state.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Writing ${state.ids.size} letter${if (state.ids.size == 1) "" else "s"}…")
                    }
                    state.error.isNotBlank() -> Hint(state.error, "bad")
                    result != null -> {
                        Hint(
                            if (result.dryRun) "Dry run is on: nothing is emailed and statuses do not change. The letters are saved to the activity log."
                            else "${result.letters.size} email${if (result.letters.size == 1) "" else "s"} will be sent from your account.",
                            if (result.dryRun) "warn" else "muted",
                        )
                        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                            items(result.letters, key = { it.job.id }) { prepared ->
                                var open by remember { mutableStateOf(result.letters.size == 1) }
                                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { open = !open }.padding(12.dp)) {
                                        Text(prepared.job.label, style = MaterialTheme.typography.titleSmall)
                                        Text("To ${prepared.letter.to.joinToString(", ")}" + if (prepared.letter.cc.isNotEmpty()) " · CC ${prepared.letter.cc.size}" else "",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(prepared.letter.subject, style = MaterialTheme.typography.bodyMedium)
                                        Hint(prepared.letter.attachment?.let { "Attached: ${it.filename}" } ?: "No attachment")
                                        prepared.letter.notes.forEach { Hint(it, "warn") }
                                        if (open) {
                                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                            SelectionContainer { Text(prepared.letter.text, style = MaterialTheme.typography.bodySmall) }
                                        } else Hint("Tap to read the letter")
                                    }
                                }
                            }
                            if (result.held.isNotEmpty()) {
                                item { Text("Not sent (${result.held.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
                                items(result.held, key = { "held-" + it.job.id }) { held ->
                                    Column {
                                        Text(held.job.label, style = MaterialTheme.typography.bodyMedium)
                                        Hint(held.reason, "warn")
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = vm::closePreview) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    val count = result?.letters?.size ?: 0
                    Button(onClick = vm::confirmPreview, enabled = count > 0) {
                        Text(
                            when {
                                result?.dryRun == true -> "Save $count to log"
                                following -> "Send $count follow-up${if (count == 1) "" else "s"}"
                                else -> "Send $count"
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunSheet(vm: AppViewModel, run: RunRecord) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val running = run.finishedAt == null && run.status == "running"
    ModalBottomSheet(onDismissRequest = { vm.showRun(null) }, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(runTitle(run.kind), style = MaterialTheme.typography.titleLarge)
                    Hint("${formatTime(run.startedAt)} · ${run.trigger}")
                }
                if (running) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else Text(
                    when (run.status) { "ok" -> "Done"; "attention" -> "Needs a look"; "error" -> "Failed"; else -> run.status },
                    color = toneColor(runTone(run.status)), style = MaterialTheme.typography.labelLarge,
                )
            }
            Text(run.summary, style = MaterialTheme.typography.bodyMedium)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(run.steps, key = { it.id }) { step ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 6.dp)) {
                            Surface(Modifier.size(10.dp), shape = RoundedCornerShape(50), color = toneColor(stepTone(step.state))) {}
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(step.label, style = MaterialTheme.typography.bodyLarge)
                            if (step.message.isNotBlank()) Text(step.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.End) {
                if (running) OutlinedButton(onClick = vm::stopRun) { Text("Stop") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { vm.showRun(null) }) { Text(if (running) "Hide" else "Close") }
            }
            if (running) Hint("You can leave this screen. The run keeps going.")
        }
    }
}
