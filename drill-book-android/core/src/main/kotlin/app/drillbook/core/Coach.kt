package app.drillbook.core

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.models.messages.CacheControlEphemeral
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.time.LocalDate
import java.time.ZonedDateTime

/** What Claude sends back after looking at new inputs. Field names match the JSON schema below. */
data class CoachReply(
    val analysis: String,
    @JsonProperty("next_session") val nextSession: NextSession,
    val motivation: String,
    val changes: List<String>,
    val plan: PlanJson,
) {
    data class NextSession(@JsonProperty("day_id") val dayId: String, val advice: String)
    data class PlanJson(
        @JsonProperty("weekly_target") val weeklyTarget: Int,
        val nutrition: NutritionJson,
        val rationale: String,
        val rotation: List<DayJson>,
    )
    data class NutritionJson(
        @JsonProperty("kcal_min") val kcalMin: Int,
        @JsonProperty("kcal_max") val kcalMax: Int,
        @JsonProperty("protein_g") val proteinG: Int,
    )
    data class DayJson(val id: String, val name: String, val focus: String, val exercises: List<ExerciseJson>)
    data class ExerciseJson(
        val id: String,
        val name: String,
        val sets: Int,
        @JsonProperty("reps_min") val repsMin: Int,
        @JsonProperty("reps_max") val repsMax: Int,
        @JsonProperty("target_kg") val targetKg: Double,
        @JsonProperty("rest_sec") val restSec: Int,
        val cue: String,
    )
}

sealed class CoachResult {
    data class Updated(val state: AppState, val note: CoachNote) : CoachResult()
    data class Failed(val message: String, val retryable: Boolean) : CoachResult()
}

/**
 * Sends the athlete's history plus every new input to Claude and gets back an
 * analysis, the next-session suggestion and a full updated plan, in one call.
 */
class ClaudeCoach(
    private val client: AnthropicClient,
    private val model: String = MODEL,
) {
    constructor(apiKey: String) : this(AnthropicOkHttpClient.builder().apiKey(apiKey).build())

    fun review(state: AppState, now: ZonedDateTime = ZonedDateTime.now()): CoachResult {
        val pending = state.events.filter { it.id in state.pendingEventIds }
        if (pending.isEmpty()) return CoachResult.Failed("No new inputs to analyse.", retryable = false)

        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(16000L)
            .systemOfTextBlockParams(
                listOf(
                    TextBlockParam.builder()
                        .text(SYSTEM_PROMPT)
                        .cacheControl(CacheControlEphemeral.builder().build())
                        .build()
                )
            )
            .outputConfig(
                OutputConfig.builder()
                    .effort(OutputConfig.Effort.HIGH)
                    .format(JsonOutputFormat.builder().schema(schema()).build())
                    .build()
            )
            // If a safety classifier declines, retry on a fallback model chosen by the server.
            .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
            .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
            .addUserMessage(ContextBuilder.build(state, pending, now))
            .build()

        val message = try {
            client.messages().create(params)
        } catch (e: UnauthorizedException) {
            return CoachResult.Failed("Claude rejected the API key. Check it in Settings.", retryable = false)
        } catch (e: RateLimitException) {
            return CoachResult.Failed("Claude is rate limited. Trying again on the next sync.", retryable = true)
        } catch (e: AnthropicServiceException) {
            return CoachResult.Failed("Claude returned an error (${e.statusCode()}). Trying again on the next sync.", retryable = true)
        } catch (e: AnthropicIoException) {
            return CoachResult.Failed("No connection to Claude. Trying again when you're online.", retryable = true)
        }

        val stop = message.stopReason().orElse(null)
        if (stop == StopReason.REFUSAL) {
            return CoachResult.Failed("Claude declined to answer this update. Your plan is unchanged.", retryable = false)
        }
        if (stop == StopReason.MAX_TOKENS) {
            return CoachResult.Failed("Claude's answer was cut off. Trying again on the next sync.", retryable = true)
        }
        val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
        val reply = try {
            MAPPER.readValue<CoachReply>(text)
        } catch (e: Exception) {
            return CoachResult.Failed("Claude's answer couldn't be read. Trying again on the next sync.", retryable = true)
        }
        return PlanUpdater.apply(state, reply, pending.map { it.id }, now)
    }

    companion object {
        const val MODEL = "claude-opus-5-5"
        private val MAPPER = jacksonObjectMapper()

        /** JSON schema for structured output: every object closed, every field required. */
        fun schema(): JsonOutputFormat.Schema {
            fun obj(props: Map<String, Any>): Map<String, Any> =
                mapOf("type" to "object", "properties" to props, "required" to props.keys.toList(), "additionalProperties" to false)
            val str = mapOf("type" to "string")
            val int = mapOf("type" to "integer")
            val num = mapOf("type" to "number")
            val exercise = obj(
                mapOf(
                    "id" to str, "name" to str, "sets" to int, "reps_min" to int, "reps_max" to int,
                    "target_kg" to num, "rest_sec" to int, "cue" to str,
                )
            )
            val day = obj(mapOf("id" to str, "name" to str, "focus" to str, "exercises" to mapOf("type" to "array", "items" to exercise)))
            val plan = obj(
                mapOf(
                    "weekly_target" to int,
                    "nutrition" to obj(mapOf("kcal_min" to int, "kcal_max" to int, "protein_g" to int)),
                    "rationale" to str,
                    "rotation" to mapOf("type" to "array", "items" to day),
                )
            )
            val root = obj(
                mapOf(
                    "analysis" to str,
                    "next_session" to obj(mapOf("day_id" to str, "advice" to str)),
                    "motivation" to str,
                    "changes" to mapOf("type" to "array", "items" to str),
                    "plan" to plan,
                )
            )
            val builder = JsonOutputFormat.Schema.builder()
            root.forEach { (k, v) -> builder.putAdditionalProperty(k, JsonValue.from(v)) }
            return builder.build()
        }

        val SYSTEM_PROMPT = """
            You are the strength and conditioning coach inside Drill Book, an Android training app.
            The athlete trains a mix of gym lifting and military-style calisthenics and wants to drop body fat
            while keeping muscle. Data reaches you from three places: sessions logged in the app (each with the athlete's own feedback), a Galaxy Watch
            through Samsung Health (workouts, heart rate, sleep, resting heart rate, HRV, steps), and InBody scans
            (weight, body fat %, lean mass). Each request lists the new inputs since your last review, plus recent history.

            Your job on every request:
            1. Analyse what the new inputs mean, in the context of the history. Be specific and use the numbers.
            2. Decide the next session (a day id from the plan) and how to approach it today.
            3. Return the full plan, changed only where the evidence supports a change.
            4. List every change you made in plain words, one per item, with the reason. Empty list if nothing changed.
            5. Write one or two sentences of motivation that refer to something real the athlete did or is close to.

            How to adjust the plan:
            - Progression: if every set of an exercise reached reps_max at target_kg last time, raise target_kg by 2.5 kg
              (5 kg for squat, deadlift and Romanian deadlift). If reps fell below reps_min on two sessions in a row, lower it 5-10%.
              For bodyweight work (target_kg 0) progress reps, then a harder variation.
            - Recovery: sleep under 6 hours, resting heart rate 5+ bpm above its 7-day average, or HRV well below its average
              means the next session should cut volume (fewer sets, not lower weight) or swap to conditioning. Say so in the advice.
            - Body composition: target fat loss is 0.25-0.5 kg a week. If weight or body fat has not moved for 2+ weeks, lower
              kcal by about 150. If lean mass drops on InBody, raise protein toward 2.2 g/kg and shrink the deficit. Never go
              below 1500 kcal for this athlete.
            - Missed sessions: keep the rotation order. Do not stack extra volume to "catch up".
            - A note about pain or injury: swap the exercises that load that area for safe alternatives, and tell the athlete
              to get it checked by a physiotherapist or doctor if it lasts. Do not diagnose.
            - Athlete feedback: after each workout the athlete says how it went, in their own words (often dictated, so
              expect loose grammar) and an effort score from 1 to 10. Treat it as evidence as strong as the numbers.
              "Too easy" or effort 6 or less with all reps done: progress that day a little faster. Effort 9-10, or words like
              exhausted, dizzy or struggled: hold or lower the load and check recovery data. Pain, a tweak or discomfort in a
              joint: follow the injury rule below. Boredom or dislike of an exercise: swap it for one that trains the same thing.
              Time pressure ("only had 30 minutes"): offer a shorter version of that day. Quote or refer to what they said in
              your analysis so they know it was heard. No feedback means decide from the numbers alone.
            - Every 6th week of training, or after signs of accumulated fatigue, schedule a deload: half the sets, same weights.
            - Keep the plan's structure stable: same day ids and exercise ids unless you replace an exercise, in which case
              give the new one a new short lowercase id. 2-6 days in the rotation, 3-8 exercises a day.
            - weekly_target is the number of training sessions per week and must match how many days the athlete trains.

            Style: calm, direct, numbers first. No emojis, no exclamation marks, no hype. You are not a doctor; for anything
            medical, say to see one.
        """.trimIndent()
    }
}

/** Builds the per-request message: compact JSON-ish context, newest data last. */
object ContextBuilder {
    private val MAPPER = jacksonObjectMapper()

    fun build(state: AppState, pending: List<InputEvent>, now: ZonedDateTime): String {
        val today = now.toLocalDate()
        val recentSessions = state.sessions.takeLast(12).map { s ->
            mapOf(
                "date" to s.date, "day" to s.dayId, "name" to s.dayName, "minutes" to s.minutes, "avg_hr" to s.avgHr, "source" to s.source,
                "effort_1_10" to s.effort, "athlete_feedback" to s.feedback,
                "sets" to s.sets.mapValues { (_, sets) -> sets.joinToString(", ") { "${it.reps}x${fmt(it.kg)}" } },
            )
        }
        val context = linkedMapOf<String, Any?>(
            "today" to "$today (${today.dayOfWeek})",
            "profile" to state.profile,
            "sessions_this_week" to sessionsThisWeek(state, today),
            "next_in_rotation" to state.plan.rotation.getOrNull(state.nextIndex % maxOf(1, state.plan.rotation.size))?.id,
            "current_plan" to state.plan,
            "recent_sessions" to recentSessions,
            "body_metrics" to state.metrics.takeLast(12),
            "watch_daily" to state.dailies.takeLast(10),
            "your_last_notes" to state.coachNotes.takeLast(3).map { mapOf("at" to it.at, "analysis" to it.analysis, "changes" to it.changes) },
        )
        return buildString {
            appendLine("New inputs since your last review:")
            pending.forEach { appendLine("- [${it.source} / ${it.kind}] ${it.at}: ${it.summary}") }
            appendLine()
            appendLine("Athlete context (JSON):")
            append(MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(context))
        }
    }

    fun sessionsThisWeek(state: AppState, today: LocalDate): Int {
        val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        return state.sessions.count { runCatching { !LocalDate.parse(it.date).isBefore(monday) }.getOrDefault(false) }
    }

    private fun fmt(kg: Double) = if (kg % 1.0 == 0.0) "${kg.toInt()}kg" else "${kg}kg"
}
