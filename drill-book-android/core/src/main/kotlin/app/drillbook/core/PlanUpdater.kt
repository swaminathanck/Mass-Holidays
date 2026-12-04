package app.drillbook.core

import java.time.ZonedDateTime

/**
 * Checks Claude's plan before it replaces the current one. Out-of-range numbers are clamped,
 * big weight jumps are capped, and a plan that is unusable is rejected so the old plan stays.
 */
object PlanUpdater {
    const val MAX_JUMP_FRACTION = 0.10
    const val MAX_JUMP_KG = 5.0

    fun apply(state: AppState, reply: CoachReply, eventIds: List<String>, now: ZonedDateTime): CoachResult {
        val p = reply.plan
        if (p.rotation.size !in 2..6) return CoachResult.Failed("Claude proposed ${p.rotation.size} training days. Plan unchanged.", false)
        if (p.rotation.any { it.exercises.isEmpty() || it.id.isBlank() }) return CoachResult.Failed("Claude proposed an empty day. Plan unchanged.", false)
        if (p.rotation.map { it.id }.toSet().size != p.rotation.size) return CoachResult.Failed("Claude proposed duplicate days. Plan unchanged.", false)

        val oldKg = state.plan.rotation.flatMap { it.exercises }.associate { it.id to it.targetKg }
        val notes = mutableListOf<String>()
        val rotation = p.rotation.map { d ->
            WorkoutDay(
                id = d.id.trim(),
                name = d.name.trim().ifBlank { d.id },
                focus = d.focus.trim(),
                exercises = d.exercises.take(10).map { e ->
                    val repsMin = e.repsMin.coerceIn(1, 120)
                    var kg = e.targetKg.coerceIn(0.0, 400.0)
                    val before = oldKg[e.id]
                    if (before != null && before > 0 && kg > before) {
                        val cap = before + minOf(MAX_JUMP_KG, maxOf(2.5, before * MAX_JUMP_FRACTION))
                        if (kg > cap) {
                            notes += "Capped ${e.name} at ${cap} kg (Claude suggested $kg kg)."
                            kg = cap
                        }
                    }
                    Exercise(
                        id = e.id.trim().ifBlank { e.name.lowercase().replace(Regex("[^a-z0-9]+"), "-") },
                        name = e.name.trim(),
                        sets = e.sets.coerceIn(1, 8),
                        repsMin = repsMin,
                        repsMax = e.repsMax.coerceIn(repsMin, 120),
                        // An unchanged weight stays exactly as it was; a new one is rounded to a loadable 0.5 kg.
                        targetKg = if (before != null && kg == before) kg else roundToPlate(kg),
                        restSec = e.restSec.coerceIn(0, 600),
                        cue = e.cue.trim(),
                    )
                }
            )
        }
        val kcalMin = p.nutrition.kcalMin.coerceIn(1500, 4500)
        val plan = Plan(
            version = state.plan.version + 1,
            weeklyTarget = p.weeklyTarget.coerceIn(1, 7),
            nutrition = Nutrition(kcalMin, p.nutrition.kcalMax.coerceIn(kcalMin, 5000), p.nutrition.proteinG.coerceIn(60, 300)),
            rotation = rotation,
            updatedAt = now.toString(),
            rationale = p.rationale.trim(),
        )
        val nextId = reply.nextSession.dayId.trim()
        val nextIndex = rotation.indexOfFirst { it.id == nextId }.takeIf { it >= 0 }
            ?: (state.nextIndex % rotation.size)
        val note = CoachNote(
            at = now.toString(),
            analysis = reply.analysis.trim(),
            nextDayId = rotation[nextIndex].id,
            nextAdvice = reply.nextSession.advice.trim(),
            motivation = reply.motivation.trim(),
            changes = reply.changes.map { it.trim() }.filter { it.isNotEmpty() } + notes,
            planVersion = plan.version,
            eventIds = eventIds,
        )
        val newState = state.copy(
            plan = plan,
            nextIndex = nextIndex,
            planHistory = (state.planHistory + state.plan).takeLast(10),
            coachNotes = (state.coachNotes + note).takeLast(50),
            pendingEventIds = state.pendingEventIds - eventIds.toSet(),
        )
        return CoachResult.Updated(newState, note)
    }

    private fun roundToPlate(kg: Double): Double = Math.round(kg * 2) / 2.0
}
