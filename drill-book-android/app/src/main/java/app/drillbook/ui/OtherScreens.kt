package app.drillbook.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import app.drillbook.HealthSync
import app.drillbook.core.AppState
import app.drillbook.core.Source
import java.time.LocalDate

@Composable
fun PlanScreen(state: AppState, onUndo: () -> Unit) {
    val p = state.plan
    var confirmUndo by remember { mutableStateOf(false) }
    Screen {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Plan", style = Type.headline)
                Text("Version ${p.version}" + (p.updatedAt.takeIf { it.isNotBlank() }?.let { " · updated ${shortDate(it)}" } ?: ""), style = Type.caption, color = muted)
            }
        }
        item {
            Panel {
                listOf(
                    "Training" to "${p.weeklyTarget} sessions a week",
                    "Calories" to "%,d–%,d kcal a day".format(p.nutrition.kcalMin, p.nutrition.kcalMax),
                    "Protein" to "${p.nutrition.proteinG} g a day",
                ).forEach { (k, v) ->
                    Row {
                        Text(k, style = Type.body, color = muted, modifier = Modifier.weight(1f))
                        Text(v, style = Type.title)
                    }
                }
                if (p.rationale.isNotBlank()) Text(p.rationale, style = Type.body, color = muted)
                if (state.planHistory.isNotEmpty()) OutlinedButton(onClick = { confirmUndo = true }) { Text("Undo last change") }
            }
        }
        p.rotation.forEachIndexed { i, d ->
            val next = i == state.nextIndex % p.rotation.size
            item(key = d.id) {
                Panel(title = d.name, trailing = { if (next) Tag("Next") }) {
                    Text(d.focus, style = Type.caption, color = muted)
                    d.exercises.forEachIndexed { j, e ->
                        if (j > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(e.name, style = Type.body, modifier = Modifier.weight(1f))
                            Text(target(e.sets, e.repsMin, e.repsMax, e.targetKg), style = Type.caption, color = muted)
                        }
                    }
                }
            }
        }
        val changes = state.coachNotes.reversed().filter { it.changes.isNotEmpty() }.take(6)
        if (changes.isNotEmpty()) item {
            Panel(title = "Recent changes") {
                changes.forEachIndexed { i, n ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("v${n.planVersion} · ${shortDate(n.at)}", style = Type.caption, color = muted)
                    n.changes.forEach { Text(it, style = Type.body) }
                }
            }
        }
    }
    if (confirmUndo) {
        val prev = state.planHistory.lastOrNull()
        AlertDialog(
            onDismissRequest = { confirmUndo = false },
            title = { Text("Go back to version ${prev?.version ?: p.version - 1}?") },
            text = { Text("Your coach's latest changes to sets, reps and weights will be undone.") },
            confirmButton = { TextButton(onClick = { confirmUndo = false; onUndo() }) { Text("Undo change") } },
            dismissButton = { TextButton(onClick = { confirmUndo = false }) { Text("Keep plan") } },
        )
    }
}

@Composable
fun ProgressScreen(state: AppState) {
    val today = LocalDate.now()
    val sessionsMonth = state.sessions.count { it.date.startsWith(today.toString().take(7)) }
    val weights = state.metrics.filter { it.weightKg != null }
    Screen {
        item { Text("Progress", style = Type.headline) }
        item {
            Panel {
                Row {
                    Stat("${state.sessions.size}", "sessions", Modifier.weight(1f))
                    Stat("$sessionsMonth", "this month", Modifier.weight(1f))
                    Stat("${app.drillbook.core.Engine.weekStreak(state)}", "week streak", Modifier.weight(1f))
                }
            }
        }
        item {
            val latest = weights.lastOrNull()
            val first = weights.firstOrNull { runCatching { !LocalDate.parse(it.date).isBefore(today.minusDays(30)) }.getOrDefault(false) }
            Panel(title = "Body") {
                if (latest == null) {
                    Text("Log a weigh-in on Today, or let InBody share with Health Connect, to see your trend here.", style = Type.body, color = muted)
                } else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Stat("${kg(latest.weightKg!!)} kg", "latest, ${shortDate(latest.date)}", Modifier.weight(1f))
                        if (first != null && first !== latest) {
                            val delta = latest.weightKg!! - first.weightKg!!
                            Text(
                                (if (delta > 0) "+" else "") + kg(delta) + " kg in 30 days",
                                style = Type.body,
                                color = if (delta <= 0) Extra.current.success else Extra.current.warning,
                            )
                        }
                    }
                    state.metrics.takeLast(6).reversed().forEach {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row {
                            Text(shortDate(it.date), style = Type.body, modifier = Modifier.weight(1f))
                            Text(
                                listOfNotNull(it.weightKg?.let { w -> "${kg(w)} kg" }, it.bodyFatPct?.let { f -> "${kg(f)}% fat" }, it.leanMassKg?.let { l -> "lean ${kg(l)}" }).joinToString(" · "),
                                style = Type.body,
                            )
                        }
                        Text(sourceName(it.source), style = Type.caption, color = muted)
                    }
                }
            }
        }
        item {
            Panel(title = "Recovery") {
                val d = state.dailies.takeLast(7).reversed()
                if (d.isEmpty()) Text("Sleep, resting heart rate and HRV from your Galaxy Watch show up here once Samsung Health shares with Health Connect.", style = Type.body, color = muted)
                d.forEachIndexed { i, it ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row {
                        Text(shortDate(it.date), style = Type.body, modifier = Modifier.weight(0.8f))
                        Text(
                            listOfNotNull(it.sleepMinutes?.let { s -> "${s / 60}h ${s % 60}m sleep" }, it.restingHr?.let { r -> "$r bpm" }, it.hrvMs?.let { h -> "HRV ${h.toInt()}" }).joinToString(" · ").ifBlank { "${it.steps ?: 0} steps" },
                            style = Type.body, modifier = Modifier.weight(2f),
                        )
                    }
                }
            }
        }
        item {
            Panel(title = "Sessions") {
                val s = state.sessions.takeLast(10).reversed()
                if (s.isEmpty()) Text("Your logged and watch-recorded workouts show up here.", style = Type.body, color = muted)
                s.forEachIndexed { i, it ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(it.dayName, style = Type.title, modifier = Modifier.weight(1f))
                            it.effort?.let { e -> Tag("Effort $e") }
                        }
                        Text("${shortDate(it.date)} · ${it.minutes} min" + (it.avgHr?.let { h -> " · $h bpm" } ?: "") + " · ${sourceName(it.source)}", style = Type.caption, color = muted)
                        it.feedback?.takeIf { f -> f.isNotBlank() }?.let { f -> Text("“$f”", style = Type.body) }
                    }
                }
            }
        }
    }
}

@Composable
fun ConnectScreen(
    state: AppState,
    health: HealthSync,
    apiKey: String,
    busy: Boolean,
    status: String?,
    onSaveKey: (String) -> Unit,
    onSync: () -> Unit,
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf<Set<String>?>(null) }
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted = it; onSync() }
    LaunchedEffect(Unit) { granted = runCatching { health.granted() }.getOrDefault(emptySet()) }
    var key by remember { mutableStateOf(apiKey) }
    var showKey by remember { mutableStateOf(false) }
    val ok = Extra.current

    Screen {
        item { Text("Connect", style = Type.headline) }
        item {
            val connected = granted?.containsAll(health.readPermissions) == true
            Panel(title = "Health Connect", trailing = {
                when {
                    !health.isAvailable() -> Tag("Not installed", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.surfaceContainer)
                    connected -> Tag("Connected", ok.success, ok.successContainer)
                    granted != null -> Tag("Not connected", ok.warning, MaterialTheme.colorScheme.surfaceContainer)
                }
            }) {
                if (!health.isAvailable()) {
                    Text("Health Connect is built into Android 14 and later. On older phones, install it from the Play Store.", style = Type.body, color = muted)
                    Button(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata"))) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Get Health Connect") }
                } else {
                    Text(if (connected) "Drill Book reads your watch and InBody data every hour." else "Allow Drill Book to read workouts, heart rate, sleep and body measurements.", style = Type.body, color = muted)
                    if (connected) OutlinedButton(onClick = { launcher.launch(health.allPermissions) }, modifier = Modifier.fillMaxWidth()) { Text("Review permissions") }
                    else Button(onClick = { launcher.launch(health.allPermissions) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Allow access") }
                }
            }
        }
        item {
            val lastWatch = state.sessions.lastOrNull { it.source == Source.SAMSUNG_HEALTH }
            val lastSleep = state.dailies.lastOrNull { it.sleepMinutes != null }
            Panel(title = "Galaxy Watch", trailing = { if (lastWatch != null || lastSleep != null) Tag("Receiving", ok.success, ok.successContainer) }) {
                Text(
                    listOfNotNull(lastWatch?.let { "Last workout ${shortDate(it.date)}, ${it.dayName}" }, lastSleep?.let { "Last sleep ${shortDate(it.date)}" }).joinToString("\n").ifBlank { "Nothing received yet." },
                    style = Type.body,
                )
                Text("In Samsung Health: Settings › Health Connect › allow Exercise, Heart rate, Sleep and Steps.", style = Type.caption, color = muted)
            }
        }
        item {
            val lastScan = state.metrics.lastOrNull { it.source == Source.INBODY }
            Panel(title = "InBody", trailing = { if (lastScan != null) Tag("Receiving", ok.success, ok.successContainer) }) {
                Text(lastScan?.let { "Last scan ${shortDate(it.date)}: ${it.weightKg?.let(::kg) ?: "–"} kg, ${it.bodyFatPct?.let(::kg) ?: "–"}% fat" } ?: "Nothing received yet.", style = Type.body)
                Text("In the InBody app: Settings › Health Connect (or Samsung Health) › allow weight, body fat and lean mass.", style = Type.caption, color = muted)
            }
        }
        item {
            Panel(title = "Claude API mentor", trailing = { Tag(if (apiKey.isNotBlank()) "On" else "Optional") }) {
                Text("Reviews every new input automatically, even when the app is closed. Billed separately from a Claude Pro plan. Without a key, use Review with Claude on the Coach tab.", style = Type.body, color = muted)
                OutlinedTextField(
                    key, { key = it.trim() }, label = { Text("Anthropic API key") }, singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (showKey) "Hide key" else "Show key")
                        }
                    },
                    supportingText = { Text("Stored encrypted on this phone.") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onSaveKey(key) }, enabled = key != apiKey, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(if (key.isBlank() && apiKey.isNotBlank()) "Remove key" else "Save key") }
                    OutlinedButton(onClick = onSync, enabled = !busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(if (busy) "Syncing…" else "Sync now") }
                }
                status?.let { Text(it, style = Type.caption, color = muted) }
            }
        }
    }
}

fun sourceName(s: String) = when (s) {
    Source.INBODY -> "InBody"
    Source.SAMSUNG_HEALTH -> "Galaxy Watch"
    Source.HEALTH_CONNECT -> "Health Connect"
    else -> "Logged in Drill Book"
}
