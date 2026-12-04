package app.drillbook.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.drillbook.core.SetLog
import app.drillbook.core.WorkoutDay
import kotlinx.coroutines.delay

private fun HashMap<String, String>.with(k: String, v: String) = HashMap(this).also { it[k] = v }
private fun mmss(sec: Long) = "%d:%02d".format(sec / 60, sec % 60)

/**
 * The in-gym logger. Everything typed is kept in saved state, so rotating the phone or Android
 * closing the app in the background doesn't lose the workout. Back asks before discarding.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(day: WorkoutDay, onDone: (Map<String, List<SetLog>>, Int) -> Unit, onDiscard: () -> Unit) {
    val started by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    // Prefilled with the targets, so what is on screen is exactly what gets logged.
    var reps by rememberSaveable { mutableStateOf(HashMap(day.exercises.flatMap { e -> (0 until e.sets).map { "${e.id}:$it" to "${e.repsMax}" } }.toMap())) }
    var kgs by rememberSaveable { mutableStateOf(HashMap(day.exercises.flatMap { e -> (0 until e.sets).map { "${e.id}:$it" to if (e.targetKg > 0) kg(e.targetKg) else "" } }.toMap())) }
    var done by rememberSaveable { mutableStateOf(HashMap<String, String>()) }
    var restEnd by rememberSaveable { mutableLongStateOf(0L) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val view = LocalView.current
    val ok = Extra.current
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    val total = day.exercises.sumOf { it.sets }
    val doneCount = done.count { it.value == "1" }
    BackHandler { if (doneCount > 0) confirmDiscard = true else onDiscard() }

    fun finish() {
        val sets = day.exercises.associate { e ->
            e.id to (0 until e.sets).filter { done["${e.id}:$it"] == "1" }.map { i ->
                val k = "${e.id}:$i"
                SetLog(reps[k]?.toIntOrNull() ?: e.repsMax, kgs[k]?.replace(',', '.')?.toDoubleOrNull() ?: e.targetKg)
            }
        }.filterValues { it.isNotEmpty() }
        onDone(sets, ((System.currentTimeMillis() - started) / 60000).toInt().coerceAtLeast(1))
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(day.name, style = Type.title)
                        Text("${mmss((now - started) / 1000)} elapsed", style = Type.caption, color = muted)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (doneCount > 0) confirmDiscard = true else onDiscard() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Leave session")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
                Column(Modifier.navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val left = (restEnd - now) / 1000
                    if (left > 0) {
                        Row(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("Rest ${mmss(left)}", style = Type.title, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(start = 8.dp).weight(1f))
                            TextButton(onClick = { restEnd = 0 }) { Text("Skip") }
                        }
                    }
                    LinearProgressIndicator(progress = { if (total == 0) 0f else doneCount.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = ::finish, enabled = doneCount > 0, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        Text(if (doneCount == 0) "Tick a set to finish" else "Finish · $doneCount of $total sets")
                    }
                }
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (day.focus.isNotBlank()) item { Text(day.focus, style = Type.caption, color = muted) }
            day.exercises.forEach { e ->
                item(key = e.id) {
                    Panel {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(e.name, style = Type.title)
                            Text(target(e.sets, e.repsMin, e.repsMax, e.targetKg) + " · rest ${e.restSec}s", style = Type.caption, color = MaterialTheme.colorScheme.primary)
                            if (e.cue.isNotBlank()) Text(e.cue, style = Type.caption, color = muted)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Set", style = Type.caption, color = muted, modifier = Modifier.width(40.dp))
                            Text("Reps", style = Type.caption, color = muted, modifier = Modifier.weight(1f))
                            Text(if (e.targetKg > 0) "Kg" else "Added kg", style = Type.caption, color = muted, modifier = Modifier.weight(1f).padding(start = 8.dp))
                            Text("Done", style = Type.caption, color = muted, modifier = Modifier.width(56.dp), textAlign = TextAlign.Center)
                        }
                        for (i in 0 until e.sets) {
                            val k = "${e.id}:$i"
                            val isDone = done[k] == "1"
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${i + 1}", style = Type.number.copy(fontSize = Type.body.fontSize), color = muted, modifier = Modifier.width(40.dp))
                                OutlinedTextField(
                                    reps[k] ?: "", { reps = reps.with(k, it.filter(Char::isDigit).take(3)) },
                                    label = null, singleLine = true, textStyle = Type.body,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    kgs[k] ?: "", { kgs = kgs.with(k, it.take(6)) },
                                    placeholder = { Text("0") }, singleLine = true, textStyle = Type.body,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).padding(start = 8.dp),
                                )
                                Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                                    Box(
                                        Modifier.size(44.dp)
                                            .background(if (isDone) ok.success else MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                                            .border(1.dp, if (isDone) ok.success else MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                                            .clickable(role = Role.Checkbox) {
                                                done = done.with(k, if (isDone) "0" else "1")
                                                if (!isDone) {
                                                    // A changed weight carries to the next set if that one is still at the target. Then rest.
                                                    val next = "${e.id}:${i + 1}"
                                                    val planned = if (e.targetKg > 0) kg(e.targetKg) else ""
                                                    if (i + 1 < e.sets && kgs[next] == planned && kgs[k] != planned && !kgs[k].isNullOrBlank()) kgs = kgs.with(next, kgs[k]!!)
                                                    restEnd = System.currentTimeMillis() + e.restSec * 1000L
                                                    view.confirmHaptic()
                                                }
                                            }
                                            .semantics { contentDescription = "Set ${i + 1} of ${e.name}" + if (isDone) ", done" else ", not done" },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isDone) Icon(Icons.Filled.Check, contentDescription = null, tint = ok.onSuccess)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TextButton(onClick = { confirmDiscard = true }, modifier = Modifier.fillMaxWidth()) { Text("Discard this session", color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    if (confirmDiscard) AlertDialog(
        onDismissRequest = { confirmDiscard = false },
        title = { Text("Discard this session?") },
        text = { Text("$doneCount ticked set(s) won't be saved.") },
        confirmButton = { TextButton(onClick = { confirmDiscard = false; onDiscard() }) { Text("Discard", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep going") } },
    )
}
