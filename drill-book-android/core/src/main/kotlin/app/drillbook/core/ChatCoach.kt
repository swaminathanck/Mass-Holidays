package app.drillbook.core

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.time.ZonedDateTime

/**
 * Coaching through the athlete's own Claude subscription, no API key: the app writes one
 * message for a normal Claude chat, and the athlete pastes Claude's reply back. The reply's
 * JSON block goes through the same [PlanUpdater] checks as an API answer.
 */
object ChatCoach {
    private val MAPPER = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun prompt(state: AppState, now: ZonedDateTime = ZonedDateTime.now()): String {
        val pending = state.events.filter { it.id in state.pendingEventIds }
        return buildString {
            appendLine("I use a training app called Drill Book. Please act as my coach, following these rules:")
            appendLine()
            appendLine(ClaudeCoach.SYSTEM_PROMPT)
            appendLine()
            if (pending.isEmpty()) appendLine("Nothing new since your last review; check how I'm doing overall.")
            appendLine(ContextBuilder.build(state, pending, now))
            appendLine()
            appendLine("Reply in two parts:")
            appendLine("1. Your analysis, today's session advice, the changes and a line of motivation, in plain words.")
            appendLine("2. Then one ```json code block containing the full updated plan in exactly this shape (no comments):")
            appendLine("```json")
            appendLine(MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(example(state.plan)))
            appendLine("```")
            appendLine("I will paste your whole reply back into the app, which reads only the JSON block.")
        }
    }

    /** Reads a pasted Claude reply: the last ```json block, or else the outermost {...}. */
    fun apply(state: AppState, reply: String, now: ZonedDateTime = ZonedDateTime.now()): CoachResult {
        val json = extractJson(reply)
            ?: return CoachResult.Failed("No JSON plan found in the pasted reply. Copy Claude's whole answer, including the code block.", false)
        val parsed = try {
            MAPPER.readValue<CoachReply>(json)
        } catch (e: Exception) {
            return CoachResult.Failed("The plan in the reply couldn't be read. Ask Claude to resend the JSON block exactly in the requested shape.", false)
        }
        return PlanUpdater.apply(state, parsed, state.pendingEventIds, now)
    }

    fun extractJson(text: String): String? {
        val fenced = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?\\})\\s*```").findAll(text).lastOrNull()?.groupValues?.get(1)
        if (fenced != null) return fenced
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start in 0 until end) text.substring(start, end + 1) else null
    }

    /** The current plan written in the reply shape, so Claude sees the exact fields and ids to keep. */
    fun example(plan: Plan) = CoachReply(
        analysis = "…",
        nextSession = CoachReply.NextSession(plan.rotation.firstOrNull()?.id ?: "push", "…"),
        motivation = "…",
        changes = listOf("…"),
        plan = CoachReply.PlanJson(
            weeklyTarget = plan.weeklyTarget,
            nutrition = CoachReply.NutritionJson(plan.nutrition.kcalMin, plan.nutrition.kcalMax, plan.nutrition.proteinG),
            rationale = "…",
            rotation = plan.rotation.map { d ->
                CoachReply.DayJson(d.id, d.name, d.focus, d.exercises.map { e ->
                    CoachReply.ExerciseJson(e.id, e.name, e.sets, e.repsMin, e.repsMax, e.targetKg, e.restSec, e.cue)
                })
            },
        ),
    )
}
