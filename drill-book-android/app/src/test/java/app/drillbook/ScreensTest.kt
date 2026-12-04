package app.drillbook

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.drillbook.core.AppState
import app.drillbook.core.CoachNote
import app.drillbook.core.Engine
import app.drillbook.core.SetLog
import app.drillbook.ui.CoachScreen
import app.drillbook.ui.DrillTheme
import app.drillbook.ui.PlanScreen
import app.drillbook.ui.ProgressScreen
import app.drillbook.ui.SessionScreen
import app.drillbook.ui.TodayScreen
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test
import java.time.ZonedDateTime

/** Renders the main screens with sample data, for review without a phone. */
class ScreensTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, maxPercentDifference = 1.0)

    // The mic buttons register for activity results; nothing launches in a snapshot.
    private val registry = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {}
        }
    }

    private val now = ZonedDateTime.now()

    private fun sample(): AppState {
        var s = AppState()
        val push = s.plan.rotation[0]
        s = Engine.logSession(s, push, mapOf("bench" to List(4) { SetLog(8, 60.0) }, "ohp" to List(3) { SetLog(7, 40.0) }), 52, now.minusDays(2))
        s = Engine.giveFeedback(s, s.awaitingFeedback.single().sessionId, "Bench felt light, shoulder a bit tight on dips", 6, now.minusDays(2))
        s = Engine.logWeight(s, 70.4, now.minusDays(20))
        s = Engine.logWeight(s, 69.6, now.minusDays(1))
        val reviewed = s.events.map { it.id }
        val v1 = s.plan
        s = s.copy(
            plan = v1.copy(version = 2, rotation = v1.rotation.map { d -> d.copy(exercises = d.exercises.map { if (it.id == "bench") it.copy(targetKg = 62.5) else it }) }),
            planHistory = listOf(v1), pendingEventIds = emptyList(),
        )
        val pull = s.plan.rotation[1]
        s = Engine.logSession(s, pull, mapOf("row" to List(4) { SetLog(10, 60.0) }), 48, now.minusHours(3))
        s = Engine.giveFeedback(s, s.awaitingFeedback.single().sessionId, "Rows strong, grip went at the end", 7, now.minusHours(3))
        val run = app.drillbook.core.SessionLog("run1", now.toLocalDate().toString(), "watch", "Outdoor run", emptyMap(), 32, avgHr = 151, kcal = 340,
            source = app.drillbook.core.Source.SAMSUNG_HEALTH, startTime = now.minusMinutes(40).toString(), endTime = now.minusMinutes(8).toString(), distanceM = 5230.0)
        s = Engine.requestFeedback(s.copy(sessions = s.sessions + run), app.drillbook.core.FeedbackRequest("run1", now.toString(), "Outdoor run", app.drillbook.core.Source.SAMSUNG_HEALTH, app.drillbook.core.Kind.WATCH_WORKOUT, "Watch workout"))
        return s.copy(
            coachNotes = listOf(
                CoachNote(now.minusDays(2).toString(), "Bench hit 8 reps on all four sets at 60 kg with effort 6, and you said it felt light. That is room to progress.",
                    s.plan.rotation[1].id, "Keep rows at 60 kg and add a set of chin-ups if your shoulder is fine.",
                    "Three sessions this week and bench is moving. Keep the streak going on Monday.",
                    listOf("Bench up to 62.5 kg: every set reached 8 reps at effort 6.", "Dips held at bodyweight while your shoulder settles."), 2, reviewed),
            ),
        )
    }

    @Composable
    private fun Frame(content: @Composable () -> Unit) = CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
        DrillTheme { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() } }
    }

    @Test fun todayDark() {
        paparazzi.unsafeUpdateConfig(DeviceConfig.PIXEL_6.copy(nightMode = NightMode.NIGHT))
        paparazzi.snapshot { Frame { TodayScreen(sample(), false, null, false, null, {}, { _, _, _ -> }, {}, {}) } }
    }
    @Test fun todayLong() {
        paparazzi.unsafeUpdateConfig(DeviceConfig.PIXEL_6.copy(screenHeight = 5600))
        paparazzi.snapshot { Frame { TodayScreen(sample(), false, null, false, null, {}, { _, _, _ -> }, {}, {}) } }
    }
    @Test fun today() = paparazzi.snapshot { Frame { TodayScreen(sample(), false, null, false, null, {}, { _, _, _ -> }, {}, {}) } }
    @Test fun session() = paparazzi.snapshot { Frame { SessionScreen(AppState().plan.rotation[0], { _, _ -> }, {}) } }
    @Test fun coach() = paparazzi.snapshot { Frame { CoachScreen(sample(), false, null, false, {}, { null }, {}, null, {}) } }
    @Test fun plan() = paparazzi.snapshot { Frame { PlanScreen(sample(), {}, null, {}) } }
    @Test fun progress() {
        paparazzi.unsafeUpdateConfig(DeviceConfig.PIXEL_6.copy(screenHeight = 4400))
        val s = sample()
        paparazzi.snapshot { Frame { ProgressScreen(s, app.drillbook.ui.Focus.session(s.sessions.first().id), {}, {}, {}) } }
    }
    @Test fun coachLong() {
        paparazzi.unsafeUpdateConfig(DeviceConfig.PIXEL_6.copy(screenHeight = 4400))
        paparazzi.snapshot { Frame { CoachScreen(sample(), false, null, false, {}, { null }, {}, null, {}) } }
    }
}
