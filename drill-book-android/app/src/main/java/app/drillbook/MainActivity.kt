package app.drillbook

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import app.drillbook.core.AppState
import app.drillbook.core.ChatCoach
import app.drillbook.core.ContextBuilder
import app.drillbook.core.Engine
import app.drillbook.core.FeedbackRequest
import app.drillbook.core.SetLog
import app.drillbook.core.Source
import app.drillbook.core.WorkoutDay
import kotlinx.coroutines.launch
import java.time.LocalDate

private val Cobalt = Color(0xFF006AFF)
private val Canvas = Color(0xFFEBF4FF)
private val Ink = Color(0xFF15181E)
private val Muted = Color(0xFF55607A)
private val Fern = Color(0xFF0A7138)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Repo.init(this)
        Repo.schedule(this)
        // Android 13+: allow "How did it go?" notifications for watch workouts.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Cobalt, background = Canvas, surface = Color.White, onSurface = Ink)) {
                App()
            }
        }
    }
}

@Composable
private fun App() {
    val state by Repo.state.collectAsState()
    val status by Repo.status.collectAsState()
    val busy by Repo.busy.collectAsState()
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(Unit) { Repo.syncAndCoach() }

    Scaffold(
        containerColor = Canvas,
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                listOf("Today", "Plan", "Progress", "Connect").forEachIndexed { i, label ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(label.take(1), fontWeight = FontWeight.Bold) }, label = { Text(label) })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val refresh: () -> Unit = { scope.launch { Repo.syncAndCoach() } }
            when (tab) {
                0 -> TodayScreen(state, status, busy, refresh)
                1 -> PlanScreen(state)
                2 -> ProgressScreen(state)
                else -> ConnectScreen(state, status, busy, refresh)
            }
        }
    }
}

@Composable
private fun Section(title: String? = null, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            content()
        }
    }
}

@Composable
private fun Screen(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
private fun TodayScreen(state: AppState, status: String?, busy: Boolean, refresh: () -> Unit) {
    var active by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val day = Engine.nextDay(state)
    val note = state.coachNotes.lastOrNull()
    val week = ContextBuilder.sessionsThisWeek(state, LocalDate.now())

    if (active && day != null) {
        SessionScreen(day, onDone = { sets, minutes ->
            // The session waits for feedback (the card below) before it goes to the coach.
            Repo.update { Engine.logSession(it, day, sets, minutes) }
            active = false
        }, onCancel = { active = false })
        return
    }

    Screen {
        state.awaitingFeedback.forEach { req ->
            item(key = "feedback-${req.sessionId}") {
                FeedbackCard(req,
                    onSend = { text, effort ->
                        Repo.giveFeedback(req.sessionId, text, effort)
                        scope.launch { Repo.syncAndCoach(pullHealth = false) }
                    },
                    onSkip = {
                        Repo.skipFeedback(req.sessionId)
                        scope.launch { Repo.syncAndCoach(pullHealth = false) }
                    },
                )
            }
        }
        item {
            Section("Coach") {
                if (busy || status != null) Text(status ?: "Syncing…", color = Muted, fontSize = 13.sp)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (note != null) {
                    Text(note.motivation, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text(note.analysis, color = Muted, fontSize = 14.sp)
                    if (note.nextAdvice.isNotBlank()) Text("Today: ${note.nextAdvice}", fontSize = 14.sp)
                } else {
                    Text("Log a session, a weigh-in or a note and Claude will review it and adjust your plan.", color = Muted)
                }
            }
        }
        item {
            Section("This week") {
                Text("$week of ${state.plan.weeklyTarget} sessions · ${Engine.weekStreak(state)}-week streak", fontSize = 14.sp)
                LinearProgressIndicator(progress = { (week.toFloat() / maxOf(1, state.plan.weeklyTarget)).coerceAtMost(1f) }, modifier = Modifier.fillMaxWidth())
            }
        }
        if (day != null) item {
            Section("Next session: ${day.name}") {
                Text(day.focus, color = Muted, fontSize = 13.sp)
                day.exercises.forEach { e ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(e.name, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text("${e.sets} × ${e.repsMin}–${e.repsMax}" + if (e.targetKg > 0) " @ ${e.targetKg} kg" else "", color = Muted, fontSize = 13.sp)
                    }
                }
                Button(onClick = { active = true }, modifier = Modifier.fillMaxWidth()) { Text("Start session") }
            }
        }
        item { QuickInputs(refresh) }
        item { AskClaude(state) }
    }
}

/**
 * Coaching through the athlete's own Claude plan (Pro), no API key: copy a ready-made message
 * into a Claude chat, then paste Claude's reply back so the plan updates.
 */
@Composable
private fun AskClaude(state: AppState) {
    val context = LocalContext.current
    var reply by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    val waiting = state.pendingEventIds.size
    Section("Ask Claude (your Claude plan)") {
        Text(
            if (Repo.hasApiKey) "The API mentor reviews automatically. You can also ask Claude in your own chat for a second opinion."
            else "Uses your Claude subscription, no API key. $waiting new input(s) since the last review.",
            color = Muted, fontSize = 13.sp,
        )
        Button(onClick = {
            val text = ChatCoach.prompt(state)
            val clip = context.getSystemService(ClipboardManager::class.java)
            clip.setPrimaryClip(ClipData.newPlainText("Drill Book review", text))
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setPackage(CLAUDE_APP)
            try {
                context.startActivity(send)
                result = "Sent to the Claude app. Send the message, then copy Claude's whole reply."
            } catch (e: ActivityNotFoundException) {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/new")))
                result = "Copied. Paste it into the new Claude chat, send it, then copy Claude's whole reply."
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("1. Send my data to Claude") }
        OutlinedTextField(reply, { reply = it }, label = { Text("2. Paste Claude's reply here") }, minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.let { reply = it.toString() }
            }) { Text("Paste") }
            Button(onClick = {
                val error = Repo.applyChatReply(reply)
                result = error ?: "Plan updated from Claude's reply. See the Plan tab for the changes."
                if (error == null) reply = ""
            }, enabled = reply.isNotBlank(), modifier = Modifier.weight(1f)) { Text("3. Update my plan") }
        }
        result?.let { Text(it, fontSize = 13.sp, color = Muted) }
    }
}

private const val CLAUDE_APP = "com.anthropic.claude"

@Composable
private fun QuickInputs(refresh: () -> Unit) {
    var weight by rememberSaveable { mutableStateOf("") }
    var noteText by rememberSaveable { mutableStateOf("") }
    Section("Tell your coach") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(weight, { weight = it }, label = { Text("Weight (kg)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                weight.replace(',', '.').toDoubleOrNull()?.takeIf { it in 30.0..300.0 }?.let { kg ->
                    Repo.update { Engine.logWeight(it, kg) }; weight = ""; refresh()
                }
            }) { Text("Log") }
        }
        OutlinedTextField(noteText, { noteText = it }, label = { Text("Note, e.g. left shoulder sore, gym closed Friday") }, modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = {
            if (noteText.isNotBlank()) { Repo.update { Engine.addNote(it, noteText) }; noteText = ""; refresh() }
        }, modifier = Modifier.fillMaxWidth()) { Text("Send note") }
    }
}

/** Asks how a workout went, typed or dictated, plus an effort score. Shown until answered or skipped. */
@Composable
private fun FeedbackCard(req: FeedbackRequest, onSend: (String, Int?) -> Unit, onSkip: () -> Unit) {
    var text by rememberSaveable(req.sessionId) { mutableStateOf("") }
    var effort by rememberSaveable(req.sessionId) { mutableStateOf<Int?>(null) }
    var micError by remember { mutableStateOf<String?>(null) }
    val dictate = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!heard.isNullOrBlank()) text = if (text.isBlank()) heard else "${text.trimEnd()} $heard"
    }
    Section("How did ${req.title} go?") {
        Text("Your coach reads this before changing the plan. Say what felt easy, hard, painful or boring.", color = Muted, fontSize = 13.sp)
        Text("Effort (1 easy, 10 all-out)", fontSize = 13.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..10).forEach { n ->
                FilterChip(selected = effort == n, onClick = { effort = if (effort == n) null else n }, label = { Text("$n") })
            }
        }
        OutlinedTextField(text, { text = it }, label = { Text("How it felt") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = {
            micError = null
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "How did ${req.title} go?")
            try { dictate.launch(intent) } catch (e: ActivityNotFoundException) { micError = "No speech-to-text on this phone. Install Google app or type instead." }
        }, modifier = Modifier.fillMaxWidth()) { Text("🎤  Speak instead") }
        micError?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSend(text.trim(), effort) }, enabled = text.isNotBlank() || effort != null, modifier = Modifier.weight(1f)) { Text("Send to coach") }
            TextButton(onClick = onSkip) { Text("Skip") }
        }
    }
}

@Composable
private fun SessionScreen(day: WorkoutDay, onDone: (Map<String, List<SetLog>>, Int) -> Unit, onCancel: () -> Unit) {
    val started = remember { System.currentTimeMillis() }
    // key "exerciseId:setIndex" -> reps, kg, done
    val reps = remember { mutableStateMapOf<String, String>() }
    val kgs = remember { mutableStateMapOf<String, String>() }
    val done = remember { mutableStateMapOf<String, Boolean>() }
    Screen {
        item { Text(day.name, fontSize = 22.sp, fontWeight = FontWeight.SemiBold) }
        day.exercises.forEach { e ->
            item {
                Section(e.name) {
                    Text("${e.sets} × ${e.repsMin}–${e.repsMax}" + (if (e.targetKg > 0) " @ ${e.targetKg} kg" else "") + " · rest ${e.restSec}s", color = Cobalt, fontSize = 13.sp)
                    if (e.cue.isNotBlank()) Text(e.cue, color = Muted, fontSize = 12.sp)
                    for (i in 0 until e.sets) {
                        val k = "${e.id}:$i"
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", color = Muted, modifier = Modifier.width(20.dp))
                            OutlinedTextField(reps[k] ?: "${e.repsMax}", { reps[k] = it }, label = { Text("reps") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(kgs[k] ?: "${e.targetKg}", { kgs[k] = it }, label = { Text("kg") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                            Checkbox(done[k] == true, { done[k] = it })
                        }
                    }
                }
            }
        }
        item {
            Button(onClick = {
                val sets = day.exercises.associate { e ->
                    e.id to (0 until e.sets).filter { done["${e.id}:$it"] == true }.map { i ->
                        val k = "${e.id}:$i"
                        SetLog((reps[k] ?: "${e.repsMax}").toIntOrNull() ?: e.repsMax, (kgs[k] ?: "${e.targetKg}").replace(',', '.').toDoubleOrNull() ?: e.targetKg)
                    }
                }
                onDone(sets, ((System.currentTimeMillis() - started) / 60000).toInt().coerceAtLeast(1))
            }, enabled = done.values.any { it }, modifier = Modifier.fillMaxWidth()) { Text("Finish session") }
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Discard session") }
        }
    }
}

@Composable
private fun PlanScreen(state: AppState) {
    val p = state.plan
    Screen {
        item {
            Section("Plan version ${p.version}") {
                if (p.rationale.isNotBlank()) Text(p.rationale, color = Muted, fontSize = 14.sp)
                Text("${p.weeklyTarget} sessions a week · ${p.nutrition.kcalMin}–${p.nutrition.kcalMax} kcal · ${p.nutrition.proteinG} g protein", fontSize = 14.sp)
                if (state.planHistory.isNotEmpty()) OutlinedButton(onClick = { Repo.update { Engine.undoPlan(it) } }) { Text("Undo last plan change") }
            }
        }
        p.rotation.forEachIndexed { i, d ->
            item {
                Section((if (i == state.nextIndex % p.rotation.size) "Next · " else "") + d.name) {
                    Text(d.focus, color = Muted, fontSize = 13.sp)
                    d.exercises.forEach { e ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(e.name, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text("${e.sets} × ${e.repsMin}–${e.repsMax}" + if (e.targetKg > 0) " @ ${e.targetKg}" else "", color = Muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        item {
            Section("Changes from your coach") {
                val notes = state.coachNotes.reversed().filter { it.changes.isNotEmpty() }.take(10)
                if (notes.isEmpty()) Text("No changes yet.", color = Muted)
                notes.forEach { n ->
                    Text("Version ${n.planVersion} · ${n.at.take(10)}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    n.changes.forEach { Text("• $it", fontSize = 13.sp) }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun ProgressScreen(state: AppState) {
    Screen {
        item {
            Section("Body composition") {
                val m = state.metrics.takeLast(8).reversed()
                if (m.isEmpty()) Text("Weigh in, or connect InBody in Connect.", color = Muted)
                m.forEach {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${it.date} · ${sourceName(it.source)}", fontSize = 13.sp, color = Muted)
                        Text(listOfNotNull(it.weightKg?.let { w -> "$w kg" }, it.bodyFatPct?.let { f -> "$f%" }, it.leanMassKg?.let { l -> "lean $l" }).joinToString(" · "), fontSize = 13.sp)
                    }
                }
            }
        }
        item {
            Section("Recovery from your watch") {
                val d = state.dailies.takeLast(7).reversed()
                if (d.isEmpty()) Text("Connect Samsung Health in Connect to see sleep and heart rate.", color = Muted)
                d.forEach {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(it.date, fontSize = 13.sp, color = Muted)
                        Text(listOfNotNull(it.sleepMinutes?.let { s -> "${s / 60}h${s % 60}m" }, it.restingHr?.let { r -> "$r bpm" }, it.hrvMs?.let { h -> "HRV $h" }, it.steps?.let { st -> "$st steps" }).joinToString(" · "), fontSize = 13.sp)
                    }
                }
            }
        }
        item {
            Section("Recent sessions") {
                val s = state.sessions.takeLast(10).reversed()
                if (s.isEmpty()) Text("No sessions yet.", color = Muted)
                s.forEach {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${it.date} · ${it.dayName}", fontSize = 13.sp)
                        Text("${it.minutes} min" + (it.avgHr?.let { h -> " · $h bpm" } ?: "") + " · ${sourceName(it.source)}", fontSize = 13.sp, color = Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectScreen(state: AppState, status: String?, busy: Boolean, refresh: () -> Unit) {
    val health = Repo.health()
    var granted by remember { mutableStateOf<Set<String>>(emptySet()) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { result ->
        granted = result
        refresh()
    }
    LaunchedEffect(Unit) { granted = runCatching { health.granted() }.getOrDefault(emptySet()) }
    var key by remember { mutableStateOf(Repo.apiKey) }
    val lastInBody = state.metrics.lastOrNull { it.source == Source.INBODY }
    val lastWatch = state.sessions.lastOrNull { it.source == Source.SAMSUNG_HEALTH }

    Screen {
        item {
            Section("Health Connect") {
                if (!health.isAvailable()) {
                    Text("Health Connect isn't installed. It's built into Android 14 and later; on older phones install it from the Play Store.", color = Muted)
                    Button(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata"))) }) { Text("Get Health Connect") }
                } else {
                    val ok = granted.containsAll(health.readPermissions)
                    Text(if (ok) "Connected. ${granted.size} permissions granted." else "Drill Book needs permission to read your watch and InBody data.",
                        color = if (ok) Fern else Muted, fontWeight = FontWeight.Medium)
                    Button(onClick = { launcher.launch(health.allPermissions) }, modifier = Modifier.fillMaxWidth()) { Text(if (ok) "Review permissions" else "Connect") }
                }
            }
        }
        item {
            Section("Galaxy Watch (Samsung Health)") {
                Text("In Samsung Health: Settings › Health Connect › allow Exercise, Heart rate, Sleep, Steps.", color = Muted, fontSize = 13.sp)
                Text(lastWatch?.let { "Last workout: ${it.date}, ${it.dayName}" } ?: "No watch workouts received yet.", fontSize = 13.sp)
            }
        }
        item {
            Section("InBody") {
                Text("In the InBody app: Settings › Health Connect (or Samsung Health) › allow weight, body fat and lean mass.", color = Muted, fontSize = 13.sp)
                Text(lastInBody?.let { "Last scan: ${it.date}, ${it.weightKg ?: "–"} kg, ${it.bodyFatPct ?: "–"}% fat" } ?: "No InBody scans received yet.", fontSize = 13.sp)
            }
        }
        item {
            Section("Claude API mentor (optional)") {
                Text("Optional extra on top of Ask Claude: with an API key, Claude reviews every new input automatically, even in the background. API use is billed separately from a Claude Pro plan. The key stays encrypted on this phone.", color = Muted, fontSize = 13.sp)
                OutlinedTextField(key, { key = it }, label = { Text("Anthropic API key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { Repo.apiKey = key; refresh() }) { Text("Save key") }
                    OutlinedButton(onClick = refresh, enabled = !busy) { Text("Sync and analyse now") }
                }
                Text("${state.pendingEventIds.size} input(s) waiting for review", fontSize = 13.sp, color = Muted)
                status?.let { Text(it, fontSize = 13.sp, color = Muted) }
            }
        }
    }
}

private fun sourceName(s: String) = when (s) {
    Source.INBODY -> "InBody"
    Source.SAMSUNG_HEALTH -> "Galaxy Watch"
    Source.HEALTH_CONNECT -> "Health Connect"
    else -> "Drill Book"
}
