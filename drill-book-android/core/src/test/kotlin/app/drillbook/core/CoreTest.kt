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
    fun loggedSessionWaitsForFeedbackThenReachesCoachWithIt() {
        val s0 = AppState()
        val push = Engine.nextDay(s0)!!
        val s1 = Engine.logSession(s0, push, mapOf("bench" to listOf(SetLog(8, 60.0), SetLog(8, 60.0))), 55, now)
        assertEquals(1, s1.sessions.size)
        assertEquals(1, s1.nextIndex)
        assertTrue(s1.pendingEventIds.isEmpty(), "nothing goes to the coach before feedback")
        assertEquals(1, s1.awaitingFeedback.size)

        val id = s1.awaitingFeedback.single().sessionId
        val s2 = Engine.giveFeedback(s1, id, "Bench felt light, shoulder a bit tight on dips", 7, now)
        assertTrue(s2.awaitingFeedback.isEmpty())
        assertEquals(1, s2.pendingEventIds.size)
        val summary = s2.events.last().summary
        assertTrue(summary.contains("Barbell bench press") && summary.contains("effort 7/10") && summary.contains("shoulder a bit tight"))
        assertEquals("Bench felt light, shoulder a bit tight on dips", s2.sessions.single().feedback)
        assertTrue(ContextBuilder.build(s2, s2.events, now).contains("athlete_feedback"))
    }

    @Test
    fun unansweredFeedbackIsReleasedAfterWaitWindow() {
        val s1 = Engine.logSession(AppState(), Engine.nextDay(AppState())!!, emptyMap(), 40, now)
        assertEquals(s1, Engine.releaseStaleFeedback(s1, now.plusHours(1)))
        val s2 = Engine.releaseStaleFeedback(s1, now.plusHours(Feedback.WAIT_HOURS + 1))
        assertTrue(s2.awaitingFeedback.isEmpty())
        assertTrue(s2.events.last().summary.endsWith("Athlete gave no feedback."))
        assertEquals(1, s2.pendingEventIds.size)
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
    fun chatCoachPromptAndPastedReplyUpdatePlan() {
        val s = Engine.addNote(AppState(), "Knee fine again", now)
        val prompt = ChatCoach.prompt(s, now)
        assertTrue(prompt.contains("Knee fine again") && prompt.contains("```json") && prompt.contains("\"reps_min\""))

        val json = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper()
            .writeValueAsString(replyFrom(s.plan, { if (it.id == "bench") it.copy(targetKg = 62.5) else it }))
        val pasted = "Good week. Bench goes up.\n\n```json\n$json\n```\nKeep going."
        val u = assertIs<CoachResult.Updated>(ChatCoach.apply(s, pasted, now))
        assertEquals(62.5, u.state.plan.rotation[0].exercises.first { it.id == "bench" }.targetKg)
        assertTrue(u.state.pendingEventIds.isEmpty())
        assertIs<CoachResult.Failed>(ChatCoach.apply(s, "Sounds good, keep training.", now))
    }

    @Test
    fun reviewsLinkBackToTheirInputsAndPlanChanges() {
        var s = Engine.logSession(AppState(), Engine.nextDay(AppState())!!, mapOf("bench" to listOf(SetLog(8, 60.0))), 50, now)
        val id = s.awaitingFeedback.single().sessionId
        s = Engine.giveFeedback(s, id, "Light", 6, now)
        s = Engine.logWeight(s, 69.5, now)
        val u = assertIs<CoachResult.Updated>(PlanUpdater.apply(s, replyFrom(s.plan, { if (it.id == "bench") it.copy(targetKg = 62.5) else it }), s.pendingEventIds, now))
        val note = u.note
        assertEquals(note, Engine.reviewFor(u.state, id))
        assertEquals(note, Engine.reviewFor(u.state, "metric:${now.toLocalDate()}"))
        assertEquals(listOf(id, "metric:${now.toLocalDate()}"), Engine.inputsOf(u.state, note).map { it.ref })
        assertEquals(setOf("bench"), Engine.changedExercises(u.state))
        assertEquals(null, Engine.reviewFor(u.state, "nope"))
    }

    @Test
    fun deletingAndClearingActivitiesKeepsEverythingElse() {
        val push = Engine.nextDay(AppState())!!
        var s = Engine.logSession(AppState(), push, mapOf("bench" to listOf(SetLog(8, 60.0))), 50, now)
        val a = s.sessions.single().id
        assertEquals(now.minusMinutes(50).toString(), s.sessions.single().startTime)
        s = Engine.giveFeedback(s, a, "ok", 7, now)
        s = Engine.logSession(s, Engine.nextDay(s)!!, emptyMap(), 30, now.plusHours(3))
        s = Engine.logWeight(s, 69.5, now)
        val one = Engine.deleteSession(s, a)
        assertEquals(1, one.sessions.size)
        assertTrue(one.events.none { it.ref == a } && one.pendingEventIds.size == 1)
        val none = Engine.clearActivityHistory(s)
        assertTrue(none.sessions.isEmpty() && none.awaitingFeedback.isEmpty())
        assertEquals(1, none.metrics.size)
        assertEquals(1, none.pendingEventIds.size, "the weigh-in still waits for the coach")
        assertEquals(s.plan, none.plan)
    }

    @Test
    fun nextTrainingDateSkipsRestDaysAndToday() {
        // 2026-12-03 is a Thursday; training days are Mon, Tue, Thu, Fri.
        val thu = now.toLocalDate()
        assertEquals(thu, Engine.nextTrainingDate(AppState(), thu))
        val trained = Engine.logSession(AppState(), Engine.nextDay(AppState())!!, emptyMap(), 40, now)
        assertEquals(thu.plusDays(1), Engine.nextTrainingDate(trained, thu))
        assertEquals(thu.plusDays(4), Engine.nextTrainingDate(AppState(), thu.plusDays(2)))
    }

    @Test
    fun storeRoundTrips() {
        val dir = Files.createTempDirectory("db").toFile()
        val store = StateStore(File(dir, "state.json"))
        val saved = store.update { Engine.logWeight(it, 69.8, now) }
        assertEquals(saved, store.load())
    }
}
