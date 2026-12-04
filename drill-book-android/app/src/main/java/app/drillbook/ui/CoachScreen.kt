package app.drillbook.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.drillbook.core.AppState
import app.drillbook.core.ChatCoach
import app.drillbook.core.CoachNote

private const val CLAUDE_APP = "com.anthropic.claude"

@Composable
fun CoachScreen(
    state: AppState,
    busy: Boolean,
    status: String?,
    hasApiKey: Boolean,
    onNote: (String) -> Unit,
    onApplyReply: (String) -> String?,
    onReviewNow: () -> Unit,
) {
    val latest = state.coachNotes.lastOrNull()
    val waiting = state.pendingEventIds.size
    Screen {
        item { Text("Coach", style = Type.headline) }
        if (busy || status != null) item {
            Panel {
                Text(status ?: "Reviewing…", style = Type.body, color = muted)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        item {
            if (latest == null) Panel(title = "No review yet") {
                Text("Finish a session and say how it went, or send a note below. Then review it with Claude.", style = Type.body, color = muted)
            } else Review(latest, expandedByDefault = true)
        }
        item { NoteToCoach(onNote) }
        item { AskClaude(state, waiting, hasApiKey, onApplyReply, onReviewNow, busy) }
        val earlier = state.coachNotes.dropLast(1).reversed().take(8)
        if (earlier.isNotEmpty()) {
            item { Text("Earlier reviews", style = Type.title, modifier = Modifier.padding(top = 8.dp)) }
            earlier.forEach { n -> item(key = n.at) { Review(n, expandedByDefault = false) } }
        }
    }
}

@Composable
private fun Review(n: CoachNote, expandedByDefault: Boolean) {
    var open by rememberSaveable(n.at) { mutableStateOf(expandedByDefault) }
    Panel(
        modifier = Modifier.animateContentSize().clickable { open = !open },
        title = if (open) n.motivation else n.motivation.take(80) + if (n.motivation.length > 80) "…" else "",
        trailing = { Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = if (open) "Collapse" else "Expand", tint = muted) },
    ) {
        Text("${shortDate(n.at)} · plan v${n.planVersion}", style = Type.caption, color = muted)
        if (open) {
            Text(n.analysis, style = Type.body)
            if (n.nextAdvice.isNotBlank()) {
                Text("Next session", style = Type.title)
                Text(n.nextAdvice, style = Type.body)
            }
            if (n.changes.isNotEmpty()) {
                Text("What changed", style = Type.title)
                n.changes.forEach { c ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•", style = Type.body, color = muted)
                        Text(c, style = Type.body, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteToCoach(onNote: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var micError by remember { mutableStateOf<String?>(null) }
    val view = LocalView.current
    val mic = rememberMic("What should your coach know?", onText = { text = appendText(text, it) }, onError = { micError = it })
    Panel(title = "Tell your coach") {
        OutlinedTextField(
            text, { text = it }, label = { Text("Type or tap the mic") },
            placeholder = { Text("e.g. left knee sore, gym closed Friday, slept 5 hours") },
            trailingIcon = mic, minLines = 2, modifier = Modifier.fillMaxWidth(),
        )
        micError?.let { Text(it, style = Type.caption, color = MaterialTheme.colorScheme.error) }
        FilledTonalButton(
            onClick = { view.confirmHaptic(); onNote(text.trim()); text = "" },
            enabled = text.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Send note") }
    }
}

/**
 * Review with the athlete's own Claude plan, no API key: send the data into a Claude chat,
 * paste the reply back. Laid out as three numbered steps, in the order they happen.
 */
@Composable
private fun AskClaude(state: AppState, waiting: Int, hasApiKey: Boolean, onApply: (String) -> String?, onReviewNow: () -> Unit, busy: Boolean) {
    val context = LocalContext.current
    var reply by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val clipboard = context.getSystemService(ClipboardManager::class.java)

    Panel(
        title = "Review with Claude",
        trailing = { if (waiting > 0) Tag("$waiting waiting") },
    ) {
        if (hasApiKey) {
            Text("The API mentor reviews new inputs automatically. You can also ask in your own Claude chat for a second opinion.", style = Type.body, color = muted)
            FilledTonalButton(onClick = onReviewNow, enabled = waiting > 0 && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (waiting > 0) "Review now with the API mentor" else "Nothing new to review")
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        } else {
            Text("Uses your Claude subscription. No API key needed.", style = Type.body, color = muted)
        }
        Step(1, "Send your data to Claude") {
            Button(onClick = {
                val text = ChatCoach.prompt(state)
                clipboard.setPrimaryClip(ClipData.newPlainText("Drill Book review", text))
                failed = false
                try {
                    context.startActivity(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setPackage(CLAUDE_APP))
                    result = "Opened the Claude app. Send the message, then copy Claude's whole reply."
                } catch (e: ActivityNotFoundException) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/new")))
                    result = "Copied. Paste it into the new chat, send it, then copy Claude's whole reply."
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Open Claude with my data") }
        }
        Step(2, "Paste Claude's reply") {
            OutlinedTextField(
                reply, { reply = it }, label = { Text("Claude's reply") }, minLines = 3, maxLines = 6,
                trailingIcon = {
                    IconButton(onClick = { clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.let { reply = it.toString() } }) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = "Paste from clipboard", tint = MaterialTheme.colorScheme.primary)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Step(3, "Update your plan") {
            Button(onClick = {
                val error = onApply(reply)
                failed = error != null
                result = error ?: "Plan updated. The changes are on the Plan tab."
                if (error == null) reply = ""
            }, enabled = reply.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Apply Claude's plan") }
        }
        result?.let { Text(it, style = Type.caption, color = if (failed) MaterialTheme.colorScheme.error else muted) }
    }
}

@Composable
private fun Step(n: Int, title: String, content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(28.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", style = Type.caption, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = Type.title)
            content()
        }
    }
}
