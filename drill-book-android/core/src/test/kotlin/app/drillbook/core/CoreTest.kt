package app.drillbook.core

import java.io.File
import java.nio.file.Files
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CoreTest {
    private val now = ZonedDateTime.parse("2026-12-03T07:45:00+05:30[Asia/Kolkata]")

    private fun replyFrom(plan: Plan, tweak: (CoachReply.ExerciseJson) -> CoachReply.ExerciseJson = { it }, nextDay: String = "pull") = CoachReply(
        analysis = "Bench hit 8 reps on all sets.",
        nextSession = CoachReply.NextSession(nextDay, "Full session."),
        motivation = "Four weeks in a row.",
        changes = listOf("Bench up 2.5 kg."),
        plan = CoachReply.PlanJson(
            weeklyTarget = plan.weeklyTarget,
            nutrition = CoachReply.NutritionJson(plan.nutrition.kcalMin, plan.nutrition.kcalMax, plan.nutrition.proteinG),
            rationale = "Same split.",
            rotation = plan.rotation.map { d ->
                CoachReply.DayJson(d.id, d.name, d.focus, d.exercises.map { e ->
                    tweak(CoachReply.ExerciseJson(e.id, e.name, e.sets, e.repsMin, e.repsMax, e.targetKg, e.restSec, e.cue))
                })
            },
        ),
    )

    @Test
    fun logSessionQueuesEventAndAdvancesRotation() {
        val s0 = AppState()
        val push = Engine.nextDay(s0)!!
        val s1 = Engine.logSession(s0, push, mapOf("bench" to listOf(SetLog(8, 60.0), SetLog(8, 60.0))), 55, now)
        assertEquals(1, s1.sessions.size)
        assertEquals(1, s1.nextIndex)
        assertEquals(1, s1.pendingEventIds.size)
        assertTrue(s1.events.last().summary.contains("Barbell bench press"))
    }

    @Test
    fun updaterAppliesPlanAndClearsPending() {
        val s = Engine.logWeight(AppState(), 69.6, now)
        val r = PlanUpdater.apply(s, replyFrom(s.plan, { if (it.id == "bench") it.copy(targetKg = 62.5) else it }), s.pendingEventIds, now)
        val u = assertIs<CoachResult.Updated>(r)
        assertEquals(2, u.state.plan.version)
        assertEquals(62.5, u.state.plan.rotation[0].exercises.first { it.id == "bench" }.targetKg)
        assertTrue(u.state.pendingEventIds.isEmpty())
        assertEquals("pull", u.state.plan.rotation[u.state.nextIndex].id)
        assertEquals(1, u.state.planHistory.size)
    }

    @Test
    fun updaterCapsBigJumpsAndClampsNumbers() {
        val s = Engine.addNote(AppState(), "Felt strong", now)
        val r = PlanUpdater.apply(s, replyFrom(s.plan, {
            when (it.id) {
                "squat" -> it.copy(targetKg = 120.0)
                "row" -> it.copy(sets = 40, repsMin = 12, repsMax = 3)
                else -> it
            }
        }), s.pendingEventIds, now)
        val u = assertIs<CoachResult.Updated>(r)
        val ex = u.state.plan.rotation.flatMap { it.exercises }.associateBy { it.id }
        assertEquals(85.0, ex["squat"]!!.targetKg)
        assertEquals(8, ex["row"]!!.sets)
        assertEquals(12, ex["row"]!!.repsMax)
        assertTrue(u.note.changes.any { it.startsWith("Capped Back squat") })
    }

    @Test
    fun updaterRejectsUnusablePlan() {
        val s = Engine.addNote(AppState(), "x", now)
        val bad = replyFrom(s.plan).let { it.copy(plan = it.plan.copy(rotation = it.plan.rotation.take(1))) }
        assertIs<CoachResult.Failed>(PlanUpdater.apply(s, bad, s.pendingEventIds, now))
    }

    @Test
    fun contextListsNewInputsAndSchemaBuilds() {
        val s = Engine.addNote(AppState(), "Left shoulder sore after dips", now)
        val text = ContextBuilder.build(s, s.events, now)
        assertTrue(text.contains("Left shoulder sore after dips"))
        assertTrue(text.contains("\"current_plan\""))
        ClaudeCoach.schema()
    }

    @Test
    fun storeRoundTrips() {
        val dir = Files.createTempDirectory("db").toFile()
        val store = StateStore(File(dir, "state.json"))
        val saved = store.update { Engine.logWeight(it, 69.8, now) }
        assertEquals(saved, store.load())
    }
}
