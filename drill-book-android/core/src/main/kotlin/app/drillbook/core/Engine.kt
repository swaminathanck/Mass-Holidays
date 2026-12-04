package app.drillbook.core

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.io.File
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID

/** Pure state changes. Every input goes through [addEvent], which queues it for the coach. */
object Engine {
    private const val MAX_EVENTS = 300

    fun addEvent(state: AppState, source: String, kind: String, summary: String, now: ZonedDateTime = ZonedDateTime.now(), ref: String? = null): AppState {
        val e = InputEvent(UUID.randomUUID().toString(), now.toString(), source, kind, summary, ref)
        return state.copy(
            events = (state.events + e).takeLast(MAX_EVENTS),
            pendingEventIds = state.pendingEventIds + e.id,
        )
    }

    fun nextDay(state: AppState): WorkoutDay? =
        state.plan.rotation.takeIf { it.isNotEmpty() }?.let { it[state.nextIndex % it.size] }

    fun logSession(state: AppState, day: WorkoutDay, sets: Map<String, List<SetLog>>, minutes: Int, now: ZonedDateTime = ZonedDateTime.now(), startedAt: ZonedDateTime = now.minusMinutes(minutes.toLong())): AppState {
        val log = SessionLog(
            UUID.randomUUID().toString(), startedAt.toLocalDate().toString(), day.id, day.name, sets.filterValues { it.isNotEmpty() }, minutes,
            startTime = startedAt.toString(), endTime = now.toString(),
        )
        val summary = buildString {
            append("Finished ${day.name} in $minutes min. ")
            append(day.exercises.joinToString("; ") { ex ->
                val done = log.sets[ex.id].orEmpty()
                if (done.isEmpty()) "${ex.name}: skipped"
                else "${ex.name} (target ${ex.sets}x${ex.repsMin}-${ex.repsMax} @ ${ex.targetKg} kg): " + done.joinToString(", ") { "${it.reps}x${it.kg}" }
            })
        }
        val rotation = state.plan.rotation
        val idx = rotation.indexOfFirst { it.id == day.id }.takeIf { it >= 0 } ?: state.nextIndex
        val next = state.copy(sessions = state.sessions + log, nextIndex = (idx + 1) % maxOf(1, rotation.size))
        return requestFeedback(next, FeedbackRequest(log.id, now.toString(), day.name, Source.MANUAL, Kind.SESSION, summary))
    }

    /** Hold a finished workout until the athlete gives feedback (or skips). Nothing reaches the coach yet. */
    fun requestFeedback(state: AppState, request: FeedbackRequest): AppState =
        if (state.awaitingFeedback.any { it.sessionId == request.sessionId }) state
        else state.copy(awaitingFeedback = state.awaitingFeedback + request)

    /** Attach the athlete's words and effort to the workout and queue it, feedback included, for the coach. */
    fun giveFeedback(state: AppState, sessionId: String, text: String, effort: Int?, now: ZonedDateTime = ZonedDateTime.now()): AppState {
        val req = state.awaitingFeedback.firstOrNull { it.sessionId == sessionId } ?: return state
        val words = text.trim().take(2000)
        val rpe = effort?.coerceIn(1, 10)
        val s = state.copy(
            sessions = state.sessions.map { if (it.id == sessionId) it.copy(feedback = words.ifEmpty { null }, effort = rpe) else it },
            awaitingFeedback = state.awaitingFeedback - req,
        )
        val parts = listOfNotNull(rpe?.let { "effort $it/10" }, words.takeIf { it.isNotEmpty() }?.let { "\"$it\"" })
        val tail = if (parts.isEmpty()) " Athlete gave no feedback." else " Athlete feedback: ${parts.joinToString(", ")}."
        return addEvent(s, req.source, req.kind, req.summary + tail, now, ref = sessionId)
    }

    fun skipFeedback(state: AppState, sessionId: String, now: ZonedDateTime = ZonedDateTime.now()): AppState =
        giveFeedback(state, sessionId, "", null, now)

    /** Workouts nobody answered for [Feedback.WAIT_HOURS] go to the coach without feedback, so reviews never stall. */
    fun releaseStaleFeedback(state: AppState, now: ZonedDateTime = ZonedDateTime.now()): AppState =
        state.awaitingFeedback
            .filter { runCatching { ZonedDateTime.parse(it.createdAt).plusHours(Feedback.WAIT_HOURS).isBefore(now) }.getOrDefault(true) }
            .fold(state) { s, req -> skipFeedback(s, req.sessionId, now) }

    fun logWeight(state: AppState, kg: Double, now: ZonedDateTime = ZonedDateTime.now()): AppState {
        val date = now.toLocalDate().toString()
        val s = state.copy(
            metrics = upsertMetric(state.metrics, BodyMetric(date, weightKg = kg, source = Source.MANUAL)),
            profile = state.profile.copy(weightKg = kg),
        )
        return addEvent(s, Source.MANUAL, Kind.WEIGHT, "Weighed in at $kg kg.", now, ref = "metric:$date")
    }

    fun addNote(state: AppState, text: String, now: ZonedDateTime = ZonedDateTime.now()): AppState =
        addEvent(state, Source.MANUAL, Kind.NOTE, "Athlete note: ${text.trim().take(500)}", now)

    /**
     * Removes one workout: its log, any feedback request, and its input if the coach hasn't reviewed it yet.
     * A watch workout stays in seenRecordIds, so the next sync doesn't bring it back.
     */
    fun deleteSession(state: AppState, sessionId: String): AppState {
        val gone = state.events.filter { it.ref == sessionId }.map { it.id }.toSet()
        return state.copy(
            sessions = state.sessions.filterNot { it.id == sessionId },
            awaitingFeedback = state.awaitingFeedback.filterNot { it.sessionId == sessionId },
            events = state.events.filterNot { it.id in gone },
            pendingEventIds = state.pendingEventIds - gone,
        )
    }

    /** Clears every workout (logged and watch). Plan, weigh-ins, recovery and coach reviews are kept. */
    fun clearActivityHistory(state: AppState): AppState =
        state.sessions.fold(state) { s, log -> deleteSession(s, log.id) }

    /** The next date to train: today if it's a training day and nothing is logged yet, otherwise the next training day. */
    fun nextTrainingDate(state: AppState, today: LocalDate = LocalDate.now()): LocalDate {
        val days = state.profile.trainingDays.toSet().ifEmpty { (1..7).toSet() }
        val trainedToday = state.sessions.any { it.date == today.toString() && it.source == Source.MANUAL }
        val from = if (trainedToday) today.plusDays(1) else today
        return (0L..7L).map { from.plusDays(it) }.first { it.dayOfWeek.value in days }
    }

    /** The coach review that covered this input (a session id, or a "metric:"/"day:" ref), if one has yet. */
    fun reviewFor(state: AppState, ref: String): CoachNote? {
        val ids = state.events.filter { it.ref == ref }.map { it.id }.toSet()
        if (ids.isEmpty()) return null
        return state.coachNotes.firstOrNull { n -> n.eventIds.any { it in ids } }
    }

    /** The inputs a review was based on, oldest first. */
    fun inputsOf(state: AppState, note: CoachNote): List<InputEvent> {
        val ids = note.eventIds.toSet()
        return state.events.filter { it.id in ids }
    }

    /** Exercise ids that are new or whose sets, reps or weight differ from the previous plan. */
    fun changedExercises(state: AppState): Set<String> {
        val prev = state.planHistory.lastOrNull() ?: return emptySet()
        val before = prev.rotation.flatMap { it.exercises }.associateBy { it.id }
        return state.plan.rotation.flatMap { it.exercises }.filter { e ->
            val b = before[e.id]
            b == null || b.sets != e.sets || b.repsMin != e.repsMin || b.repsMax != e.repsMax || b.targetKg != e.targetKg
        }.map { it.id }.toSet()
    }

    fun undoPlan(state: AppState): AppState {
        val prev = state.planHistory.lastOrNull() ?: return state
        return state.copy(plan = prev, planHistory = state.planHistory.dropLast(1), nextIndex = state.nextIndex % maxOf(1, prev.rotation.size))
    }

    fun upsertMetric(list: List<BodyMetric>, m: BodyMetric): List<BodyMetric> {
        val i = list.indexOfFirst { it.date == m.date && it.source == m.source }
        val merged = if (i < 0) list + m else list.toMutableList().also {
            val o = it[i]
            it[i] = o.copy(weightKg = m.weightKg ?: o.weightKg, bodyFatPct = m.bodyFatPct ?: o.bodyFatPct, leanMassKg = m.leanMassKg ?: o.leanMassKg)
        }
        return merged.sortedBy { it.date }.takeLast(400)
    }

    fun upsertDaily(list: List<WatchDaily>, d: WatchDaily): List<WatchDaily> {
        val i = list.indexOfFirst { it.date == d.date }
        val merged = if (i < 0) list + d else list.toMutableList().also {
            val o = it[i]
            it[i] = WatchDaily(d.date, d.sleepMinutes ?: o.sleepMinutes, d.restingHr ?: o.restingHr, d.hrvMs ?: o.hrvMs, d.steps ?: o.steps)
        }
        return merged.sortedBy { it.date }.takeLast(120)
    }

    /** Weekly streak: consecutive full weeks that hit the weekly target, counting this week once it is hit. */
    fun weekStreak(state: AppState, today: LocalDate = LocalDate.now()): Int {
        val target = maxOf(1, state.plan.weeklyTarget)
        val byWeek = state.sessions.mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }
            .groupingBy { it.minusDays((it.dayOfWeek.value - 1).toLong()) }.eachCount()
        val thisMonday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        var streak = if ((byWeek[thisMonday] ?: 0) >= target) 1 else 0
        var w = thisMonday.minusWeeks(1)
        while ((byWeek[w] ?: 0) >= target) { streak++; w = w.minusWeeks(1) }
        return streak
    }
}

/** Saves the whole state as one JSON file, written to a temp file first so a crash never leaves half a file. */
class StateStore(private val file: File) {
    private val mapper = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Synchronized
    fun load(): AppState = if (!file.exists()) AppState() else runCatching { mapper.readValue<AppState>(file) }.getOrElse { AppState() }

    @Synchronized
    fun save(state: AppState) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        mapper.writeValue(tmp, state)
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    @Synchronized
    fun update(change: (AppState) -> AppState): AppState = change(load()).also { save(it) }
}
