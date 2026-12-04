package app.drillbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.drillbook.core.AppState
import app.drillbook.core.ContextBuilder
import app.drillbook.core.Engine
import app.drillbook.core.FeedbackRequest
import app.drillbook.core.Source
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun TodayScreen(
    state: AppState,
    busy: Boolean,
    status: String?,
    hasApiKey: Boolean,
    focus: String?,
    onFocused: () -> Unit,
    onFeedback: (String, String, Int?) -> Unit,
    onSkipFeedback: (String) -> Unit,
    onLogWeight: (Double) -> Unit,
) {
    val nav = LocalNav.current
    val today = LocalDate.now()
    val day = Engine.nextDay(state)
    val note = state.coachNotes.lastOrNull()
    Screen(focus, onFocused) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(today.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), style = Type.headline, modifier = Modifier.weight(1f))
                val streak = Engine.weekStreak(state)
                if (streak > 0) Tag("$streak-week streak", Extra.current.success, Extra.current.successContainer)
            }
        }
        // Answering how the last workout went comes first: the coach waits for it.
        state.awaitingFeedback.forEach { req ->
            item(key = Focus.feedback(req.sessionId)) {
                FeedbackCard(state, req, onSend = { t, e -> onFeedback(req.sessionId, t, e) }, onSkip = { onSkipFeedback(req.sessionId) })
            }
        }
        // Nothing has ever arrived from Health Connect: point at the fix instead of empty charts later.
        if (state.seenRecordIds.isEmpty()) item(key = "connect") {
            Panel(modifier = Modifier.clickable { nav.to(Tab.Connect, Focus.HEALTH) }, title = "Connect your Galaxy Watch and InBody",
                trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = muted) }) {
                Text("Workouts, sleep, heart rate and body scans then reach your coach on their own.", style = Type.body, color = muted)
            }
        }
        if (day != null) item(key = Focus.NEXT) {
            NextSession(state, day, note?.takeIf { it.nextDayId == day.id }?.nextAdvice, onStart = { nav.startSession(day.id) }, onSeePlan = { nav.to(Tab.Plan, Focus.day(day.id)) })
        }
        item(key = "week") { WeekStrip(state, today) }
        item(key = "coach") {
            val waiting = state.pendingEventIds.size
            Panel(
                modifier = Modifier.clickable { nav.to(Tab.Coach, note?.let { Focus.review(it.at) }) },
                title = "Coach",
                trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Open coach", tint = muted) },
            ) {
                when {
                    busy -> { Text(status ?: "Reviewing your latest inputs…", style = Type.body, color = muted); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    note != null -> Text(note.motivation, style = Type.body)
                    else -> Text("Finish a session and say how it went. Your coach reviews it and adjusts the plan.", style = Type.body, color = muted)
                }
                if (!busy && waiting > 0) {
                    if (hasApiKey) Text("$waiting new input(s) queued for the API mentor", style = Type.caption, color = muted)
                    else OutlinedButton(onClick = { nav.to(Tab.Coach, Focus.ASK) }, modifier = Modifier.fillMaxWidth()) { Text("Review $waiting new input(s) with Claude") }
                }
            }
        }
        item(key = Focus.WEIGH) { WeighIn(state, onLogWeight, onSeeTrend = { nav.to(Tab.Progress, Focus.BODY) }) }
    }
}

/** The one primary action on the screen, in the brand color. */
@Composable
private fun NextSession(state: AppState, day: app.drillbook.core.WorkoutDay, advice: String?, onStart: () -> Unit, onSeePlan: () -> Unit) {
    val on = MaterialTheme.colorScheme.onPrimary
    val trainingToday = LocalDate.now().dayOfWeek.value in state.profile.trainingDays
    Panel(container = MaterialTheme.colorScheme.primary) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (trainingToday) "Today's session" else "Next session", style = Type.caption, color = on.copy(alpha = 0.8f))
            Text(day.name, style = Type.headline, color = on)
            Text("${day.exercises.size} exercises · ${day.exercises.sumOf { it.sets }} sets · ${day.focus}", style = Type.caption, color = on.copy(alpha = 0.8f))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            day.exercises.forEach { e ->
                Row {
                    Text(e.name, style = Type.body, color = on, modifier = Modifier.weight(1f))
                    Text(target(e.sets, e.repsMin, e.repsMax, e.targetKg), style = Type.caption, color = on.copy(alpha = 0.85f))
                }
            }
        }
        if (!advice.isNullOrBlank()) {
            Text("Coach: $advice", style = Type.caption, color = on, modifier = Modifier.fillMaxWidth().background(on.copy(alpha = 0.12f), RoundedCornerShape(12.dp)).padding(12.dp))
        }
        Button(
            onClick = onStart,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary),
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Text(if (trainingToday) "Start session" else "Train anyway", style = Type.title, modifier = Modifier.padding(start = 8.dp))
        }
        TextButton(onClick = onSeePlan, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColors(contentColor = on)) { Text("See the whole plan") }
    }
}

/** Monday to Sunday: planned days outlined, trained days filled, today ringed. */
@Composable
private fun WeekStrip(state: AppState, today: LocalDate) {
    val nav = LocalNav.current
    val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
    val trained = state.sessions.mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }.toSet()
    val done = ContextBuilder.sessionsThisWeek(state, today)
    val target = state.plan.weeklyTarget
    val ok = Extra.current
    Panel(title = "This week", trailing = { Text("$done of $target", style = Type.title, color = if (done >= target) ok.success else MaterialTheme.colorScheme.onSurface) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (0..6).forEach { i ->
                val d = monday.plusDays(i.toLong())
                val isDone = d in trained
                val planned = d.dayOfWeek.value in state.profile.trainingDays
                val missed = planned && !isDone && d.isBefore(today)
                val label = d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault())
                val desc = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + when {
                    isDone -> ", trained"; missed -> ", missed"; planned -> ", planned"; else -> ", rest day"
                }
                val sessionThatDay = state.sessions.lastOrNull { it.date == d.toString() }
                Column(Modifier.weight(1f)
                    .then(if (sessionThatDay != null) Modifier.clickable { nav.to(Tab.Progress, Focus.session(sessionThatDay.id)) } else Modifier)
                    .semantics(mergeDescendants = true) { contentDescription = desc }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f)
                            .background(if (isDone) ok.success else MaterialTheme.colorScheme.surface, CircleShape)
                            .border(
                                width = if (d == today) 2.dp else 1.dp,
                                color = when { d == today -> MaterialTheme.colorScheme.primary; isDone -> ok.success; missed -> MaterialTheme.colorScheme.error; planned -> MaterialTheme.colorScheme.onSurfaceVariant; else -> MaterialTheme.colorScheme.outlineVariant },
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isDone) Icon(Icons.Filled.Check, contentDescription = null, tint = ok.onSuccess)
                        else Text("${d.dayOfMonth}", style = Type.caption, color = if (planned) MaterialTheme.colorScheme.onSurface else muted)
                    }
                    Text(label, style = Type.caption, color = if (d == today) MaterialTheme.colorScheme.primary else muted)
                }
            }
        }
    }
}

@Composable
private fun WeighIn(state: AppState, onLog: (Double) -> Unit, onSeeTrend: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val last = state.metrics.lastOrNull { it.weightKg != null }
    fun submit() {
        val v = text.replace(',', '.').toDoubleOrNull()
        if (v == null || v !in 30.0..300.0) { error = "Enter your weight in kg, e.g. 69.6"; return }
        error = null; text = ""; onLog(v)
    }
    Panel(title = "Weigh-in", trailing = { last?.let { Text("Last ${kg(it.weightKg!!)} kg · ${shortDate(it.date)}", style = Type.caption, color = muted) } }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                text, { text = it.take(6); error = null }, label = { Text("Today's weight (kg)") }, singleLine = true,
                isError = error != null, supportingText = error?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = ::submit, modifier = Modifier.heightIn(min = 48.dp)) { Text("Log weight") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("InBody scans arrive on their own through Health Connect.", style = Type.caption, color = muted, modifier = Modifier.weight(1f))
            if (last != null) TextButton(onClick = onSeeTrend) { Text("See trend") }
        }
    }
}

private val effortWords = mapOf(1 to "Very easy", 2 to "Easy", 3 to "Easy", 4 to "Moderate", 5 to "Moderate", 6 to "Moderate", 7 to "Hard", 8 to "Hard", 9 to "Very hard", 10 to "All-out")

/**
 * The end of a workout: what was done (the moment worth marking), then how it felt.
 * Typed or spoken; the coach reviews nothing until this is sent or skipped.
 */
@Composable
private fun FeedbackCard(state: AppState, req: FeedbackRequest, onSend: (String, Int?) -> Unit, onSkip: () -> Unit) {
    var text by rememberSaveable(req.sessionId) { mutableStateOf("") }
    var effort by rememberSaveable(req.sessionId) { mutableStateOf<Int?>(null) }
    var micError by remember { mutableStateOf<String?>(null) }
    val view = LocalView.current
    val ok = Extra.current
    val mic = rememberMic("How did ${req.title} go?", onText = { text = appendText(text, it) }, onError = { micError = it })
    val session = state.sessions.firstOrNull { it.id == req.sessionId }
    val count = state.sessions.size

    Panel(container = MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.background(ok.success, CircleShape).padding(8.dp)) { Icon(Icons.Filled.Check, contentDescription = null, tint = ok.onSuccess) }
            Column(Modifier.weight(1f)) {
                Text(if (req.source == Source.MANUAL) "${req.title} done" else req.title, style = Type.title)
                Text(if (req.source == Source.MANUAL) "Session $count logged" else "From your Galaxy Watch", style = Type.caption, color = muted)
            }
        }
        if (session != null && session.sets.isNotEmpty()) {
            val sets = session.sets.values.sumOf { it.size }
            val volume = session.sets.values.flatten().sumOf { it.reps * it.kg }
            Row {
                Stat("$sets", "sets", Modifier.weight(1f))
                Stat(thousands(volume), "kg moved", Modifier.weight(1f))
                Stat("${session.minutes}", "minutes", Modifier.weight(1f))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text("How hard was it?", style = Type.title)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1..5, 6..10).forEach { range ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    range.forEach { n ->
                        FilterChip(
                            selected = effort == n,
                            onClick = { effort = if (effort == n) null else n },
                            label = { Text("$n", style = Type.body, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "Effort $n of 10, ${effortWords[n]}" },
                        )
                    }
                }
            }
            Text(effort?.let { "$it of 10 · ${effortWords[it]}" } ?: "1 is very easy, 10 is all-out", style = Type.caption, color = muted)
        }
        OutlinedTextField(
            text, { text = it }, label = { Text("How it felt (type or tap the mic)") },
            placeholder = { Text("e.g. bench felt light, shoulder a bit tight on dips") },
            trailingIcon = mic, minLines = 3, modifier = Modifier.fillMaxWidth(),
        )
        micError?.let { Text(it, style = Type.caption, color = MaterialTheme.colorScheme.error) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onSkip) { Text("Skip") }
            Button(
                onClick = { view.confirmHaptic(); onSend(text.trim(), effort) },
                enabled = text.isNotBlank() || effort != null,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Send to coach") }
        }
    }
}
