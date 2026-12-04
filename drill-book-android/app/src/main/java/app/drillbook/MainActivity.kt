package app.drillbook

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.drillbook.core.Engine
import app.drillbook.ui.CoachScreen
import app.drillbook.ui.ConnectScreen
import app.drillbook.ui.DrillTheme
import app.drillbook.ui.Focus
import app.drillbook.ui.LocalNav
import app.drillbook.ui.Nav
import app.drillbook.ui.PlanScreen
import app.drillbook.ui.ProgressScreen
import app.drillbook.ui.SessionScreen
import app.drillbook.ui.Tab
import app.drillbook.ui.TodayScreen
import app.drillbook.ui.kg
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Repo.init(this)
        Repo.schedule(this)
        takeLink(intent)
        // Android 13+: allow "How did it go?" and "plan updated" notifications.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent { DrillTheme { App() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeLink(intent)
    }

    override fun onStart() { super.onStart(); Repo.foreground = true }
    override fun onStop() { Repo.foreground = false; super.onStop() }

    private fun takeLink(intent: Intent?) {
        intent?.getStringExtra(Notifier.EXTRA_LINK)?.let { Repo.pendingLink.value = it }
        intent?.removeExtra(Notifier.EXTRA_LINK)
    }
}

@Composable
private fun App() {
    val state by Repo.state.collectAsState()
    val status by Repo.status.collectAsState()
    val busy by Repo.busy.collectAsState()
    val link by Repo.pendingLink.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(Tab.Today) }
    // Where a link asked to land inside the tab; cleared once the screen has scrolled there.
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    // The day being trained, kept across rotation and process death so a workout is never lost.
    var sessionDayId by rememberSaveable { mutableStateOf<String?>(null) }

    val nav = remember {
        Nav(
            go = { t, f -> tab = t; focus = f },
            startSession = { id -> sessionDayId = id },
            toast = { msg, action, onAction ->
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val r = snackbar.showSnackbar(msg, actionLabel = action, duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short)
                    if (r == SnackbarResult.ActionPerformed) onAction?.invoke()
                }
            },
        )
    }
    val review: () -> Unit = { scope.launch { Repo.syncAndCoach(pullHealth = false) } }

    LaunchedEffect(Unit) { Repo.syncAndCoach() }
    // A notification was tapped: go where it points.
    LaunchedEffect(link) {
        link?.let { Focus.parse(it) }?.let { (t, f) -> sessionDayId = null; nav.to(t, f) }
        if (link != null) Repo.pendingLink.value = null
    }
    // A review arrived while the app is open: say so, with a way to read it.
    val latestReview = state.coachNotes.lastOrNull()?.at
    var seenReview by rememberSaveable { mutableStateOf(latestReview) }
    LaunchedEffect(latestReview) {
        if (latestReview != null && latestReview != seenReview) {
            val n = state.coachNotes.last()
            nav.say(if (n.changes.isEmpty()) "Your coach reviewed your training" else "Coach updated your plan", "See changes") { nav.to(Tab.Coach, Focus.review(n.at)) }
        }
        seenReview = latestReview
    }

    CompositionLocalProvider(LocalNav provides nav) {
        val active = sessionDayId?.let { id -> state.plan.rotation.firstOrNull { it.id == id } }
        if (active != null) {
            SessionScreen(
                active,
                onDone = { sets, minutes ->
                    // The session waits for feedback before it goes to the coach: land on its card.
                    val before = state.awaitingFeedback.map { it.sessionId }.toSet()
                    Repo.update { Engine.logSession(it, active, sets, minutes) }
                    sessionDayId = null
                    val id = Repo.state.value.awaitingFeedback.firstOrNull { it.sessionId !in before }?.sessionId
                    nav.to(Tab.Today, id?.let(Focus::feedback))
                },
                onDiscard = { sessionDayId = null },
            )
            return@CompositionLocalProvider
        }

        // Back from another tab returns to Today before leaving the app.
        BackHandler(enabled = tab != Tab.Today) { nav.to(Tab.Today) }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    Tab.entries.forEach { t ->
                        val badge = when (t) {
                            Tab.Today -> state.awaitingFeedback.size
                            Tab.Coach -> if (!Repo.hasApiKey) state.pendingEventIds.size else 0
                            else -> 0
                        }
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = {
                                // Each tab's badge leads to what it counts.
                                val f = when {
                                    t == Tab.Today && state.awaitingFeedback.isNotEmpty() -> Focus.feedback(state.awaitingFeedback.first().sessionId)
                                    t == Tab.Coach && badge > 0 -> Focus.ASK
                                    else -> null
                                }
                                nav.to(t, f)
                            },
                            icon = { BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) { Icon(t.icon, contentDescription = null) } },
                            label = { Text(t.label) },
                        )
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                val onFocused = { focus = null }
                when (tab) {
                    Tab.Today -> TodayScreen(
                        state, busy, status, Repo.hasApiKey, focus, onFocused,
                        onFeedback = { id, text, effort ->
                            Repo.giveFeedback(id, text, effort)
                            review()
                            if (Repo.hasApiKey) nav.say("Sent to your coach")
                            else nav.say("Saved for your coach", "Review now") { nav.to(Tab.Coach, Focus.ASK) }
                        },
                        onSkipFeedback = { id -> Repo.skipFeedback(id); review() },
                        onLogWeight = { v ->
                            Repo.update { Engine.logWeight(it, v) }; review()
                            nav.say("Logged ${kg(v)} kg", "See trend") { nav.to(Tab.Progress, Focus.BODY) }
                        },
                    )
                    Tab.Plan -> PlanScreen(state, onUndo = {
                        val before = state.plan.version
                        Repo.update { Engine.undoPlan(it) }
                        nav.say("Back to version ${Repo.state.value.plan.version} (from $before)")
                    }, focus, onFocused)
                    Tab.Coach -> CoachScreen(
                        state, busy, status, Repo.hasApiKey,
                        onNote = { text ->
                            Repo.update { Engine.addNote(it, text) }; review()
                            if (Repo.hasApiKey) nav.say("Note sent to your coach")
                            else nav.say("Note saved", "Review now") { nav.to(Tab.Coach, Focus.ASK) }
                        },
                        onApplyReply = { reply -> Repo.applyChatReply(reply) },
                        onReviewNow = review,
                        focus = focus, onFocused = onFocused,
                    )
                    Tab.Progress -> ProgressScreen(
                        state, focus, onFocused,
                        onDelete = { id ->
                            val before = Repo.state.value
                            val name = before.sessions.firstOrNull { it.id == id }?.dayName ?: "activity"
                            Repo.update { Engine.deleteSession(it, id) }
                            nav.say("Deleted $name", "Undo") { Repo.update { before } }
                        },
                        onClearAll = {
                            val before = Repo.state.value
                            Repo.update { Engine.clearActivityHistory(it) }
                            nav.say("Cleared ${before.sessions.size} workouts", "Undo") { Repo.update { before } }
                        },
                    )
                    Tab.Connect -> ConnectScreen(
                        state, Repo.health(), Repo.apiKey, busy, status,
                        onSaveKey = { k ->
                            Repo.apiKey = k
                            nav.say(if (k.isBlank()) "API key removed" else "API key saved")
                            scope.launch { Repo.syncAndCoach() }
                        },
                        onSync = { scope.launch { Repo.syncAndCoach() } },
                        focus = focus, onFocused = onFocused,
                    )
                }
            }
        }
    }
}
