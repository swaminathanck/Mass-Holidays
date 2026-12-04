package app.drillbook.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pool
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.drillbook.core.AppState
import app.drillbook.core.Engine
import app.drillbook.core.SessionLog
import app.drillbook.core.Source
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/* ---------- formatting ---------- */

private val CLOCK = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

fun clock(iso: String?): String? = iso?.let { runCatching { ZonedDateTime.parse(it).toLocalTime().format(CLOCK) }.getOrNull() }

/** "7:12 – 7:58", or just the start, or null for old logs without times. */
fun timeRange(s: SessionLog): String? {
    val a = clock(s.startTime) ?: return null
    val b = clock(s.endTime)
    return if (b != null && b != a) "$a – $b" else a
}

fun distanceText(m: Double): String = if (m >= 1000) "%.2f km".format(m / 1000) else "${m.toInt()} m"

fun duration(min: Int): String = if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"

private fun isRun(name: String) = name.contains("run", ignoreCase = true)

/** Minutes per km for runs and walks with a distance. */
fun pace(s: SessionLog): String? {
    val m = s.distanceM ?: return null
    if (m < 200 || s.minutes <= 0) return null
    val secPerKm = s.minutes * 60.0 / (m / 1000)
    return "%d:%02d /km".format((secPerKm / 60).toInt(), (secPerKm % 60).toInt())
}

fun activityIcon(s: SessionLog): ImageVector {
    val n = s.dayName.lowercase()
    return when {
        s.source == Source.MANUAL -> Icons.Filled.FitnessCenter
        "run" in n || "jog" in n -> Icons.AutoMirrored.Filled.DirectionsRun
        "walk" in n -> Icons.AutoMirrored.Filled.DirectionsWalk
        "cycl" in n || "bike" in n || "biking" in n -> Icons.AutoMirrored.Filled.DirectionsBike
        "swim" in n -> Icons.Filled.Pool
        "hik" in n -> Icons.Filled.Hiking
        "yoga" in n || "pilates" in n || "stretch" in n -> Icons.Filled.SelfImprovement
        else -> Icons.Filled.FitnessCenter
    }
}

fun volume(s: SessionLog) = s.sets.values.flatten().sumOf { it.reps * it.kg }

/** One line of the facts that exist for this activity. */
fun activityFacts(s: SessionLog): String = listOfNotNull(
    duration(s.minutes),
    s.distanceM?.let(::distanceText),
    pace(s)?.takeIf { isRun(s.dayName) },
    s.sets.values.sumOf { it.size }.takeIf { it > 0 }?.let { "$it sets" },
    volume(s).takeIf { it > 0 }?.let { "${thousands(it)} kg" },
    s.avgHr?.let { "$it bpm" },
    s.kcal?.let { "$it kcal" },
).joinToString(" · ")

/** The headline numbers for a card: up to three, the most telling first. */
@Composable
fun ActivityStats(s: SessionLog) {
    val stats = buildList {
        add(if (s.minutes >= 60) "%d:%02d".format(s.minutes / 60, s.minutes % 60) to "hours" else "${s.minutes}" to "minutes")
        s.distanceM?.let { add(distanceText(it).substringBefore(" ") to distanceText(it).substringAfter(" ")) }
        if (s.sets.isNotEmpty()) {
            add("${s.sets.values.sumOf { it.size }}" to "sets")
            add(thousands(volume(s)) to "kg moved")
        }
        s.avgHr?.let { add("$it" to "avg bpm") }
        s.kcal?.let { add("$it" to "kcal") }
    }.take(3)
    Row { stats.forEach { (v, l) -> Stat(v, l, Modifier.weight(1f)) } }
}

/* ---------- timeline ---------- */

private fun dayLabel(d: LocalDate, today: LocalDate) = when (d) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> d.format(DateTimeFormatter.ofPattern("EEEE d MMMM"))
}

/** Workouts newest first, grouped by day, each pinned to its time on a vertical line. */
fun ScreenItems.activityTimeline(
    state: AppState,
    focus: String?,
    onDelete: (String) -> Unit,
    onClearAll: () -> Unit,
) {
    val today = LocalDate.now()
    val sorted = state.sessions.sortedWith(compareByDescending<SessionLog> { it.date }.thenByDescending { it.startTime ?: "" })
    item(Focus.SESSIONS) {
        var confirm by remember { mutableStateOf(false) }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Activity", style = Type.title)
                Text("${state.sessions.size} workouts, newest first", style = Type.caption, color = muted)
            }
            if (state.sessions.isNotEmpty()) TextButton(onClick = { confirm = true }) { Text("Clear history", color = MaterialTheme.colorScheme.error) }
        }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Clear all ${state.sessions.size} workouts?") },
            text = { Text("Logged sessions and watch workouts, with their feedback, are removed from this phone. Your plan, weigh-ins, sleep data and coach reviews stay. Watch workouts already imported won't come back.") },
            confirmButton = { TextButton(onClick = { confirm = false; onClearAll() }) { Text("Clear history", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep") } },
        )
    }
    if (sorted.isEmpty()) item("no-sessions") {
        val nav = LocalNav.current
        Panel {
            Text("Your logged sessions and Galaxy Watch workouts show up here, by day and time.", style = Type.body, color = muted)
            LinkRow("Start your next session") { nav.to(Tab.Today, Focus.NEXT) }
            LinkRow("Connect your Galaxy Watch") { nav.to(Tab.Connect, Focus.WATCH) }
        }
    }
    sorted.groupBy { it.date }.forEach { (date, list) ->
        val d = runCatching { LocalDate.parse(date) }.getOrNull()
        item("day-$date") {
            Text(d?.let { dayLabel(it, today) } ?: date, style = Type.caption.copy(fontWeight = Type.title.fontWeight), color = muted, modifier = Modifier.padding(top = 8.dp))
        }
        list.forEachIndexed { i, s ->
            item(Focus.session(s.id)) { TimelineItem(state, s, last = i == list.lastIndex, expanded = focus == Focus.session(s.id), onDelete = { onDelete(s.id) }) }
        }
    }
}

@Composable
private fun TimelineItem(state: AppState, s: SessionLog, last: Boolean, expanded: Boolean, onDelete: () -> Unit) {
    val nav = LocalNav.current
    var open by rememberSaveable(s.id, expanded) { mutableStateOf(expanded) }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val awaiting = state.awaitingFeedback.any { it.sessionId == s.id }
    val review = Engine.reviewFor(state, s.id)
    val names = state.plan.rotation.flatMap { it.exercises }.associate { it.id to it.name }
    val line = MaterialTheme.colorScheme.outline

    Row(Modifier.height(IntrinsicSize.Min)) {
        // Time and the line that joins the day's activities.
        Column(Modifier.width(56.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(clock(s.startTime) ?: "–", style = Type.caption, color = muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp))
            // unslop-anything-ignore status-dot: the node marking this activity on the timeline
            Box(Modifier.padding(top = 4.dp).size(10.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            if (!last) Box(Modifier.width(2.dp).weight(1f).background(line))
        }
        Card(
            modifier = Modifier.weight(1f).animateContentSize().clickable { open = !open },
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(activityIcon(s), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(s.dayName, style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(timeRange(s) ?: shortDate(s.date), style = Type.caption, color = muted)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More for ${s.dayName}", tint = muted) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Delete activity") },
                                leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) },
                                onClick = { menu = false; confirm = true },
                            )
                        }
                    }
                }
                Text(activityFacts(s), style = Type.body)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(sourceName(s.source), style = Type.caption, color = muted, modifier = Modifier.weight(1f))
                    when {
                        awaiting -> Tag("Needs feedback", Extra.current.warning, MaterialTheme.colorScheme.surfaceContainer)
                        s.effort != null -> Tag("Effort ${s.effort}")
                    }
                }
                s.feedback?.takeIf { it.isNotBlank() }?.let { Text("“$it”", style = Type.body, color = muted) }
                if (open) {
                    s.sets.forEach { (id, sets) ->
                        Row {
                            Text(names[id] ?: id, style = Type.body, modifier = Modifier.weight(1f))
                            Text(sets.joinToString("  ") { "${it.reps}×${kg(it.kg)}" }, style = Type.caption, color = muted)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        when {
                            awaiting -> Button(onClick = { nav.to(Tab.Today, Focus.feedback(s.id)) }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Say how it went") }
                            review != null -> TextButton(onClick = { nav.to(Tab.Coach, Focus.review(review.at)) }) { Text("Coach's review, ${shortDate(review.at)}") }
                            state.events.any { it.ref == s.id && it.id in state.pendingEventIds } -> TextButton(onClick = { nav.to(Tab.Coach, Focus.ASK) }) { Text("Waiting for a review") }
                        }
                    }
                    if (s.sets.isNotEmpty()) Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = if (open) "Hide sets" else "Show sets", tint = muted)
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete ${s.dayName}?") },
        text = { Text(listOfNotNull(shortDate(s.date), timeRange(s)).joinToString(", ") + ". Its sets and feedback are removed. Coach reviews already made stay.") },
        confirmButton = { TextButton(onClick = { confirm = false; onDelete() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep") } },
    )
}
