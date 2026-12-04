package app.drillbook

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Sports
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.vector.ImageVector
import app.drillbook.core.Engine
import app.drillbook.ui.CoachScreen
import app.drillbook.ui.ConnectScreen
import app.drillbook.ui.DrillTheme
import app.drillbook.ui.LocalToast
import app.drillbook.ui.PlanScreen
import app.drillbook.ui.ProgressScreen
import app.drillbook.ui.SessionScreen
import app.drillbook.ui.TodayScreen
import app.drillbook.ui.kg
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Repo.init(this)
        Repo.schedule(this)
        // Android 13+: allow "How did it go?" notifications for watch workouts.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent { DrillTheme { App() } }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Today("Today", Icons.Filled.FitnessCenter),
    Plan("Plan", Icons.Filled.CalendarMonth),
    Coach("Coach", Icons.Filled.Sports),
    Progress("Progress", Icons.AutoMirrored.Filled.ShowChart),
    Connect("Connect", Icons.Filled.Sync),
}

@Composable
private fun App() {
    val state by Repo.state.collectAsState()
    val status by Repo.status.collectAsState()
    val busy by Repo.busy.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val toast: (String) -> Unit = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
    var tab by rememberSaveable { mutableStateOf(Tab.Today) }
    // The day being trained, kept across rotation and process death so a workout is never lost.
    var sessionDayId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { Repo.syncAndCoach() }
    val review: () -> Unit = { scope.launch { Repo.syncAndCoach(pullHealth = false) } }

    CompositionLocalProvider(LocalToast provides toast) {
        val active = sessionDayId?.let { id -> state.plan.rotation.firstOrNull { it.id == id } }
        if (active != null) {
            SessionScreen(
                active,
                onDone = { sets, minutes ->
                    // The session waits for feedback (the card on Today) before it goes to the coach.
                    Repo.update { Engine.logSession(it, active, sets, minutes) }
                    sessionDayId = null
                    tab = Tab.Today
                },
                onDiscard = { sessionDayId = null },
            )
            return@CompositionLocalProvider
        }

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
                            onClick = { tab = t },
                            icon = {
                                BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) { Icon(t.icon, contentDescription = null) }
                            },
                            label = { Text(t.label) },
                        )
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    Tab.Today -> TodayScreen(
                        state, busy, status,
                        onStart = { sessionDayId = Engine.nextDay(state)?.id },
                        onFeedback = { id, text, effort -> Repo.giveFeedback(id, text, effort); toast("Sent to your coach"); review() },
                        onSkipFeedback = { id -> Repo.skipFeedback(id); review() },
                        onLogWeight = { v -> Repo.update { Engine.logWeight(it, v) }; toast("Logged ${kg(v)} kg"); review() },
                        openCoach = { tab = Tab.Coach },
                    )
                    Tab.Plan -> PlanScreen(state, onUndo = { Repo.update { Engine.undoPlan(it) }; toast("Plan change undone") })
                    Tab.Coach -> CoachScreen(
                        state, busy, status, Repo.hasApiKey,
                        onNote = { text -> Repo.update { Engine.addNote(it, text) }; toast("Note sent to your coach"); review() },
                        onApplyReply = { reply -> Repo.applyChatReply(reply).also { if (it == null) toast("Plan updated") } },
                        onReviewNow = review,
                    )
                    Tab.Progress -> ProgressScreen(state)
                    Tab.Connect -> ConnectScreen(
                        state, Repo.health(), Repo.apiKey, busy, status,
                        onSaveKey = { k -> Repo.apiKey = k; toast(if (k.isBlank()) "API key removed" else "API key saved"); scope.launch { Repo.syncAndCoach() } },
                        onSync = { scope.launch { Repo.syncAndCoach() } },
                    )
                }
            }
        }
    }
}
