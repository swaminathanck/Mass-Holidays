package app.drillbook.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import app.drillbook.HealthSync
import app.drillbook.core.AppState
import app.drillbook.core.Engine
import app.drillbook.core.SessionLog
import app.drillbook.core.Source
import java.time.LocalDate

/** A text link to another screen, with a chevron. */
@Composable
fun LinkRow(text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Type.body, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun PlanScreen(state: AppState, onUndo: () -> Unit, focus: String?, onFocused: () -> Unit) {
    val nav = LocalNav.current
    val p = state.plan
    var confirmUndo by remember { mutableStateOf(false) }
    val changed = Engine.changedExercises(state)
    val before = state.planHistory.lastOrNull()?.rotation?.flatMap { it.exercises }?.associateBy { it.id }.orEmpty()
    val lastReview = state.coachNotes.lastOrNull { it.planVersion == p.version }
    Screen(focus, onFocused) {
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
                if (lastReview != null) LinkRow("Why your coach set it this way") { nav.to(Tab.Coach, Focus.review(lastReview.at)) }
                if (state.planHistory.isNotEmpty()) OutlinedButton(onClick = { confirmUndo = true }) { Text("Undo last change") }
            }
        }
        p.rotation.forEachIndexed { i, d ->
            val next = i == state.nextIndex % p.rotation.size
            item(key = Focus.day(d.id)) {
                Panel(title = d.name, trailing = { if (next) Tag("Next") }) {
                    Text(d.focus, style = Type.caption, color = muted)
                    d.exercises.forEachIndexed { j, e ->
                        if (j > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(e.name, style = Type.body)
                                if (e.id in changed) {
                                    val b = before[e.id]
                                    Text(b?.let { "Was " + target(it.sets, it.repsMin, it.repsMax, it.targetKg) } ?: "New this version", style = Type.caption, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            Text(target(e.sets, e.repsMin, e.repsMax, e.targetKg), style = Type.caption, color = if (e.id in changed) MaterialTheme.colorScheme.onSurface else muted)
                        }
                    }
                    if (next) Button(onClick = { nav.startSession(d.id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Start ${d.name}") }
                }
            }
        }
        val changes = state.coachNotes.reversed().filter { it.changes.isNotEmpty() }.take(6)
        if (changes.isNotEmpty()) item(Focus.CHANGES) {
            Panel(title = "Recent changes") {
                changes.forEachIndexed { i, n ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("v${n.planVersion} · ${shortDate(n.at)}", style = Type.caption, color = muted)
                    n.changes.forEach { Text(it, style = Type.body) }
                    LinkRow("Read the review") { nav.to(Tab.Coach, Focus.review(n.at)) }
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
fun ProgressScreen(state: AppState, focus: String?, onFocused: () -> Unit, onDelete: (String) -> Unit, onClearAll: () -> Unit) {
    val nav = LocalNav.current
    val today = LocalDate.now()
    val sessionsMonth = state.sessions.count { it.date.startsWith(today.toString().take(7)) }
    val weights = state.metrics.filter { it.weightKg != null }
    // Three views; a link picks the one that holds its target.
    val views = listOf("Activity", "Body", "Recovery")
    var view by rememberSaveable { mutableStateOf(0) }
    val linked = when {
        focus == null -> null
        focus == Focus.BODY -> 1
        focus == Focus.RECOVERY -> 2
        else -> 0
    }
    LaunchedEffect(linked) { linked?.let { view = it } }
    val shown = linked ?: view
    Screen(focus, onFocused) {
        item { Text("Progress", style = Type.headline) }
        item {
            Panel {
                Row {
                    Stat("${state.sessions.size}", "workouts", Modifier.weight(1f))
                    Stat("$sessionsMonth", "this month", Modifier.weight(1f))
                    Stat("${Engine.weekStreak(state)}", "week streak", Modifier.weight(1f))
                }
            }
        }
        item("views") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                views.forEachIndexed { i, label ->
                    SegmentedButton(selected = shown == i, onClick = { view = i }, shape = SegmentedButtonDefaults.itemShape(i, views.size)) { Text(label) }
                }
            }
        }
        if (shown == 0) activityTimeline(state, focus, onDelete, onClearAll)
        if (shown == 1) item(Focus.BODY) {
            val latest = weights.lastOrNull()
            val first = weights.firstOrNull { runCatching { !LocalDate.parse(it.date).isBefore(today.minusDays(30)) }.getOrDefault(false) }
            Panel(title = "Body") {
                if (latest == null) {
                    Text("No weigh-ins yet.", style = Type.body, color = muted)
                    LinkRow("Log today's weight") { nav.to(Tab.Today, Focus.WEIGH) }
                    LinkRow("Connect InBody") { nav.to(Tab.Connect, Focus.INBODY) }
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
                    LinkRow("Log today's weight") { nav.to(Tab.Today, Focus.WEIGH) }
                }
            }
        }
        if (shown == 2) item(Focus.RECOVERY) {
            Panel(title = "Recovery") {
                val d = state.dailies.takeLast(7).reversed()
                if (d.isEmpty()) {
                    Text("Sleep, resting heart rate and HRV come from your Galaxy Watch.", style = Type.body, color = muted)
                    LinkRow("Connect your Galaxy Watch") { nav.to(Tab.Connect, Focus.WATCH) }
                }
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
    focus: String?,
    onFocused: () -> Unit,
) {
    val nav = LocalNav.current
    val context = LocalContext.current
    var granted by remember { mutableStateOf<Set<String>?>(null) }
    // Health Connect stops showing its request after two refusals; then only its own settings can change them.
    var askedOnce by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted = it; askedOnce = true; onSync() }
    val scope = rememberCoroutineScope()
    // Re-read on every return to the screen, e.g. after changing permissions in Health Connect.
    LifecycleResumeEffect(Unit) {
        val job = scope.launch {
            val before = granted
            granted = runCatching { health.granted() }.getOrDefault(emptySet())
            if (before != null && granted != before) onSync()
        }
        onPauseOrDispose { job.cancel() }
    }
    var key by remember { mutableStateOf(apiKey) }
    var showKey by remember { mutableStateOf(false) }
    val ok = Extra.current

    Screen(focus, onFocused) {
        item { Text("Connect", style = Type.headline) }
        item(Focus.HEALTH) {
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
                    val missing = health.readPermissions.size - (granted?.count { it in health.readPermissions } ?: 0)
                    Text(
                        when {
                            connected -> "Drill Book reads your watch and InBody data every hour."
                            askedOnce && missing > 0 -> "$missing permission(s) are still off. Turn them on in Health Connect: App permissions › Drill Book › Allow all."
                            else -> "Allow Drill Book to read workouts, distance, calories, heart rate, sleep and body measurements."
                        },
                        style = Type.body, color = muted,
                    )
                    if (!connected && !askedOnce) Button(onClick = { launcher.launch(health.allPermissions) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Allow access") }
                    // Review always opens Health Connect itself: the request screen shows nothing once everything is granted.
                    OutlinedButton(onClick = { openHealthConnect(context) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(if (connected) "Review permissions" else "Open Health Connect settings")
                    }
                }
            }
        }
        item(Focus.WATCH) {
            val lastWatch = state.sessions.lastOrNull { it.source == Source.SAMSUNG_HEALTH }
            val lastSleep = state.dailies.lastOrNull { it.sleepMinutes != null }
            Panel(title = "Galaxy Watch", trailing = { if (lastWatch != null || lastSleep != null) Tag("Receiving", ok.success, ok.successContainer) }) {
                Text(
                    listOfNotNull(lastWatch?.let { "Last workout ${shortDate(it.date)}, ${it.dayName}" }, lastSleep?.let { "Last sleep ${shortDate(it.date)}" }).joinToString("\n").ifBlank { "Nothing received yet." },
                    style = Type.body,
                )
                Text("In Samsung Health: Settings › Health Connect › allow Exercise, Heart rate, Sleep and Steps.", style = Type.caption, color = muted)
                if (lastWatch != null) LinkRow("See watch workouts") { nav.to(Tab.Progress, Focus.session(lastWatch.id)) }
                if (lastSleep != null) LinkRow("See recovery") { nav.to(Tab.Progress, Focus.RECOVERY) }
            }
        }
        item(Focus.INBODY) {
            val lastScan = state.metrics.lastOrNull { it.source == Source.INBODY }
            Panel(title = "InBody", trailing = { if (lastScan != null) Tag("Receiving", ok.success, ok.successContainer) }) {
                Text(lastScan?.let { "Last scan ${shortDate(it.date)}: ${it.weightKg?.let(::kg) ?: "–"} kg, ${it.bodyFatPct?.let(::kg) ?: "–"}% fat" } ?: "Nothing received yet.", style = Type.body)
                Text("In the InBody app: Settings › Health Connect (or Samsung Health) › allow weight, body fat and lean mass.", style = Type.caption, color = muted)
                if (lastScan != null) LinkRow("See body trend") { nav.to(Tab.Progress, Focus.BODY) }
            }
        }
        item(Focus.MENTOR) {
            Panel(title = "Claude API mentor", trailing = { Tag(if (apiKey.isNotBlank()) "On" else "Optional") }) {
                Text("Reviews every new input automatically, even when the app is closed. Billed separately from a Claude Pro plan.", style = Type.body, color = muted)
                if (apiKey.isBlank()) LinkRow("Or review with your Claude plan, no key") { nav.to(Tab.Coach, Focus.ASK) }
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

/** Health Connect's own screen for this app's permissions and data, with fallbacks for older setups. */
fun openHealthConnect(context: android.content.Context) {
    val tries = listOf(
        { HealthConnectClient.getHealthConnectManageDataIntent(context) },
        { Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS) },
        { Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)) },
    )
    for (make in tries) {
        val ok = runCatching { context.startActivity(make().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (ok) return
    }
}

fun sourceName(s: String) = when (s) {
    Source.INBODY -> "InBody"
    Source.SAMSUNG_HEALTH -> "Galaxy Watch"
    Source.HEALTH_CONNECT -> "Health Connect"
    else -> "Logged in Drill Book"
}
