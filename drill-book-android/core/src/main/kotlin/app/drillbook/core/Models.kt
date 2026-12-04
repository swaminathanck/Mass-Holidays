package app.drillbook.core

/** Everything the app stores, kept in one JSON file on the phone. */
data class AppState(
    val profile: Profile = Profile(),
    val plan: Plan = DefaultPlan.create(),
    /** Index into plan.rotation of the next session to train. */
    val nextIndex: Int = 0,
    val sessions: List<SessionLog> = emptyList(),
    val metrics: List<BodyMetric> = emptyList(),
    val dailies: List<WatchDaily> = emptyList(),
    /** Every input from any source, newest last. Trimmed to the last 300. */
    val events: List<InputEvent> = emptyList(),
    /** Ids of events Claude has not analysed yet. */
    val pendingEventIds: List<String> = emptyList(),
    val coachNotes: List<CoachNote> = emptyList(),
    /** Previous plans, newest last, so a change can be undone. */
    val planHistory: List<Plan> = emptyList(),
    /** Health Connect record ids already turned into events. */
    val seenRecordIds: Set<String> = emptySet(),
    /** Workouts waiting for the athlete's own feedback. Each reaches the coach once answered or skipped. */
    val awaitingFeedback: List<FeedbackRequest> = emptyList(),
)

/** A finished workout or activity, held back until the athlete says how it went. */
data class FeedbackRequest(
    val sessionId: String,
    val createdAt: String,
    /** Short label for the prompt, e.g. "Push" or "Outdoor run, 28 min". */
    val title: String,
    val source: String,
    val kind: String,
    /** The event text the coach will see, before feedback is added. */
    val summary: String,
)

data class Profile(
    val weightKg: Double = 70.0,
    val goalWeightKg: Double = 66.0,
    val bodyFatPct: Double? = 16.0,
    val bodyFatGoalPct: Double = 10.0,
    val level: String = "advanced",
    /** ISO weekdays, Monday = 1. */
    val trainingDays: List<Int> = listOf(1, 2, 4, 5),
    /** Free text: injuries, equipment, schedule limits. */
    val notes: String = "",
)

data class Plan(
    val version: Int = 1,
    val weeklyTarget: Int = 4,
    val nutrition: Nutrition = Nutrition(),
    val rotation: List<WorkoutDay> = emptyList(),
    val updatedAt: String = "",
    /** Why the plan looks the way it does, written by the coach. */
    val rationale: String = "",
)

data class Nutrition(val kcalMin: Int = 1800, val kcalMax: Int = 2000, val proteinG: Int = 140)

data class WorkoutDay(
    val id: String,
    val name: String,
    val focus: String,
    val exercises: List<Exercise>,
)

data class Exercise(
    val id: String,
    val name: String,
    val sets: Int,
    val repsMin: Int,
    val repsMax: Int,
    /** Working weight in kg. 0 = bodyweight. For weighted pull-ups and dips, added weight. */
    val targetKg: Double,
    val restSec: Int,
    val cue: String = "",
)

data class SetLog(val reps: Int, val kg: Double)

data class SessionLog(
    val id: String,
    val date: String,
    val dayId: String,
    val dayName: String,
    /** Exercise id to the sets actually done. */
    val sets: Map<String, List<SetLog>>,
    val minutes: Int,
    val avgHr: Int? = null,
    val kcal: Int? = null,
    val source: String = Source.MANUAL,
    /** The athlete's own words about the session, typed or dictated. */
    val feedback: String? = null,
    /** Perceived effort, 1 (very easy) to 10 (maximal). */
    val effort: Int? = null,
    /** When it started and ended (ISO date-time with zone). Older logs have only [date]. */
    val startTime: String? = null,
    val endTime: String? = null,
    /** Distance covered, from the watch. */
    val distanceM: Double? = null,
)

data class BodyMetric(
    val date: String,
    val weightKg: Double? = null,
    val bodyFatPct: Double? = null,
    val leanMassKg: Double? = null,
    val source: String,
)

/** One day of recovery and activity data from the watch. */
data class WatchDaily(
    val date: String,
    val sleepMinutes: Int? = null,
    val restingHr: Int? = null,
    val hrvMs: Double? = null,
    val steps: Long? = null,
)

/** Any new piece of information, from any source. Each one can change the plan. */
data class InputEvent(
    val id: String,
    val at: String,
    val source: String,
    val kind: String,
    /** One line a person (and Claude) can read. */
    val summary: String,
    /** What this input is about, so screens can link to it: a session id, or "metric:<date>" / "day:<date>". */
    val ref: String? = null,
)

object Source {
    const val MANUAL = "manual"
    const val SAMSUNG_HEALTH = "samsung_health"
    const val INBODY = "inbody"
    const val HEALTH_CONNECT = "health_connect"
}

object Kind {
    const val SESSION = "session"
    const val WATCH_WORKOUT = "watch_workout"
    const val WEIGHT = "weight"
    const val BODY_COMPOSITION = "body_composition"
    const val RECOVERY = "recovery"
    const val NOTE = "note"
}

object Feedback {
    /** After this long without an answer, a workout goes to the coach without feedback. */
    const val WAIT_HOURS = 12L
}

data class CoachNote(
    val at: String,
    val analysis: String,
    val nextDayId: String,
    val nextAdvice: String,
    val motivation: String,
    val changes: List<String>,
    val planVersion: Int,
    val eventIds: List<String>,
)
