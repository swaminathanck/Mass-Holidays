package app.drillbook.core

/** The starting plan: the same 4-day gym and military-calisthenics split as the web version. */
object DefaultPlan {
    fun create(): Plan = Plan(
        version = 1,
        weeklyTarget = 4,
        nutrition = Nutrition(kcalMin = 1800, kcalMax = 2000, proteinG = 140),
        rationale = "Starting plan: push, pull, legs and conditioning for an advanced lifter cutting from about 16% to 10% body fat.",
        rotation = listOf(
            WorkoutDay(
                "push", "Push", "Chest, shoulders, triceps", listOf(
                    Exercise("bench", "Barbell bench press", 4, 6, 8, 60.0, 150, "Shoulder blades pinned, bar to lower chest."),
                    Exercise("ohp", "Standing overhead press", 3, 6, 8, 40.0, 120, "Squeeze glutes, press in a straight line."),
                    Exercise("dips", "Weighted dips", 3, 8, 10, 10.0, 120, "Kg is added weight."),
                    Exercise("lateral", "Dumbbell lateral raise", 3, 12, 15, 8.0, 60, "Lead with the elbows."),
                    Exercise("pushup", "Deficit push-ups", 3, 12, 25, 0.0, 90, "Chest to the floor every rep."),
                )
            ),
            WorkoutDay(
                "pull", "Pull", "Back, biceps, grip", listOf(
                    Exercise("pullup", "Weighted pull-ups", 4, 5, 8, 10.0, 150, "Dead hang to chin over bar. Kg is added weight."),
                    Exercise("row", "Barbell row", 4, 8, 10, 55.0, 120, "Pull to the belly button."),
                    Exercise("chin", "Chin-ups", 3, 8, 15, 0.0, 90, "Full range, slow on the way down."),
                    Exercise("facepull", "Cable face pull", 3, 15, 20, 20.0, 60, "Thumbs back, squeeze rear delts."),
                    Exercise("legraise", "Hanging leg raise", 3, 10, 15, 0.0, 60, "No swinging."),
                )
            ),
            WorkoutDay(
                "legs", "Legs", "Quads, hamstrings, glutes, core", listOf(
                    Exercise("squat", "Back squat", 4, 5, 8, 80.0, 180, "Brace hard, hips to knee height or lower."),
                    Exercise("rdl", "Romanian deadlift", 3, 8, 10, 70.0, 150, "Bar stays on the legs."),
                    Exercise("bss", "Bulgarian split squat", 3, 8, 12, 16.0, 90, "Reps per leg, kg per hand."),
                    Exercise("calf", "Standing calf raise", 3, 12, 15, 40.0, 60, "Pause at top and bottom."),
                    Exercise("hollow", "Hollow body hold (seconds)", 3, 30, 45, 0.0, 60, "Lower back on the floor."),
                )
            ),
            WorkoutDay(
                "cond", "Military conditioning", "Engine and fat loss", listOf(
                    Exercise("run", "Interval run 400 m", 6, 1, 1, 0.0, 90, "Hard, even pace. Walk the rest."),
                    Exercise("burpee", "Burpee EMOM 10 min (reps per minute)", 1, 8, 12, 0.0, 0, "Rest the rest of each minute."),
                    Exercise("jumpsq", "Jump squats", 3, 15, 20, 0.0, 60, "Land soft."),
                    Exercise("plank", "Plank (seconds)", 3, 45, 60, 0.0, 45, "Ribs down, glutes tight."),
                )
            ),
        ),
    )
}
