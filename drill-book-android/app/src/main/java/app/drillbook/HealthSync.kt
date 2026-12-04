package app.drillbook

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.drillbook.core.AppState
import app.drillbook.core.BodyMetric
import app.drillbook.core.Engine
import app.drillbook.core.FeedbackRequest
import app.drillbook.core.Kind
import app.drillbook.core.SessionLog
import app.drillbook.core.Source
import app.drillbook.core.WatchDaily
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/**
 * Reads Galaxy Watch data (written by Samsung Health) and InBody scans (written by the InBody app)
 * from Health Connect, and turns every new record into an input event for the coach.
 */
class HealthSync(private val context: Context) {

    val readPermissions: Set<String> = setOf(
        ExerciseSessionRecord::class, HeartRateRecord::class, RestingHeartRateRecord::class,
        HeartRateVariabilityRmssdRecord::class, SleepSessionRecord::class, StepsRecord::class,
        WeightRecord::class, BodyFatRecord::class, LeanBodyMassRecord::class,
        DistanceRecord::class, ActiveCaloriesBurnedRecord::class,
    ).map { HealthPermission.getReadPermission(it) }.toSet()

    val allPermissions: Set<String> = readPermissions + HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

    fun isAvailable(): Boolean = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun granted(): Set<String> = if (isAvailable()) client.permissionController.getGrantedPermissions() else emptySet()

    /** Pulls the last [days] days and returns the state with new metrics, workouts, recovery data and events. */
    suspend fun pull(state: AppState, now: ZonedDateTime = ZonedDateTime.now(), days: Long = 14): AppState {
        if (!isAvailable()) return state
        val granted = granted()
        fun has(type: KClass<out Record>) = HealthPermission.getReadPermission(type) in granted
        val zone = ZoneId.systemDefault()
        val range = TimeRangeFilter.between(now.minusDays(days).toInstant(), now.toInstant())
        var s = state
        val seen = s.seenRecordIds.toMutableSet()
        fun date(i: Instant) = i.atZone(zone).toLocalDate()

        // Body composition: InBody writes weight, body fat and lean mass; Samsung Health may write weight too.
        data class Comp(var kg: Double? = null, var fat: Double? = null, var lean: Double? = null)
        val comps = linkedMapOf<Pair<LocalDate, String>, Comp>()
        if (has(WeightRecord::class)) read(WeightRecord::class, range).filter { it.metadata.id !in seen }.forEach {
            seen += it.metadata.id
            comps.getOrPut(date(it.time) to origin(it)) { Comp() }.kg = it.weight.inKilograms
        }
        if (has(BodyFatRecord::class)) read(BodyFatRecord::class, range).filter { it.metadata.id !in seen }.forEach {
            seen += it.metadata.id
            comps.getOrPut(date(it.time) to origin(it)) { Comp() }.fat = it.percentage.value
        }
        if (has(LeanBodyMassRecord::class)) read(LeanBodyMassRecord::class, range).filter { it.metadata.id !in seen }.forEach {
            seen += it.metadata.id
            comps.getOrPut(date(it.time) to origin(it)) { Comp() }.lean = it.mass.inKilograms
        }
        comps.forEach { (key, c) ->
            val (d, src) = key
            s = s.copy(metrics = Engine.upsertMetric(s.metrics, BodyMetric(d.toString(), c.kg, c.fat, c.lean, src)))
            c.kg?.let { s = s.copy(profile = s.profile.copy(weightKg = round1(it))) }
            c.fat?.let { s = s.copy(profile = s.profile.copy(bodyFatPct = round1(it))) }
            val parts = listOfNotNull(
                c.kg?.let { "weight ${round1(it)} kg" }, c.fat?.let { "body fat ${round1(it)}%" }, c.lean?.let { "lean mass ${round1(it)} kg" },
            ).joinToString(", ")
            val label = if (src == Source.INBODY) "InBody scan" else "Body measurement"
            s = Engine.addEvent(s, src, if (c.fat != null || c.lean != null) Kind.BODY_COMPOSITION else Kind.WEIGHT, "$label on $d: $parts.", now, ref = "metric:$d")
        }

        // Workouts recorded on the watch.
        if (has(ExerciseSessionRecord::class)) {
            read(ExerciseSessionRecord::class, range)
                .filter { it.metadata.id !in seen && it.metadata.dataOrigin.packageName != context.packageName }
                .forEach { w ->
                    seen += w.metadata.id
                    val minutes = Duration.between(w.startTime, w.endTime).toMinutes().toInt()
                    val avgHr = if (has(HeartRateRecord::class)) averageHr(w.startTime, w.endTime) else null
                    val name = w.title?.takeIf { it.isNotBlank() } ?: exerciseName(w.exerciseType)
                    val within = TimeRangeFilter.between(w.startTime, w.endTime)
                    val distance = if (has(DistanceRecord::class)) runCatching {
                        client.aggregate(AggregateRequest(setOf(DistanceRecord.DISTANCE_TOTAL), within))[DistanceRecord.DISTANCE_TOTAL]?.inMeters
                    }.getOrNull()?.takeIf { it > 0 } else null
                    val kcal = if (has(ActiveCaloriesBurnedRecord::class)) runCatching {
                        client.aggregate(AggregateRequest(setOf(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL), within))[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories?.roundToInt()
                    }.getOrNull()?.takeIf { it > 0 } else null
                    val log = SessionLog(
                        id = w.metadata.id, date = date(w.startTime).toString(), dayId = "watch", dayName = name,
                        sets = emptyMap(), minutes = minutes, avgHr = avgHr, kcal = kcal, source = origin(w),
                        startTime = w.startTime.atZone(zone).toString(), endTime = w.endTime.atZone(zone).toString(), distanceM = distance,
                    )
                    s = s.copy(sessions = (s.sessions + log).sortedBy { it.date })
                    val details = listOfNotNull(
                        "$minutes min", distance?.let { "%.2f km".format(it / 1000) }, avgHr?.let { "average heart rate $it bpm" }, kcal?.let { "$it active kcal" },
                    ).joinToString(", ")
                    val clock = w.startTime.atZone(zone).toLocalTime().withSecond(0).withNano(0)
                    s = Engine.requestFeedback(
                        s, FeedbackRequest(
                            log.id, now.toString(), name, origin(w), Kind.WATCH_WORKOUT,
                            "Watch workout on ${log.date} at $clock: $name, $details.",
                        )
                    )
                }
        }

        // Recovery: sleep, resting heart rate, HRV, grouped per day into one event.
        val recovery = sortedMapOf<LocalDate, WatchDaily>()
        fun day(d: LocalDate) = recovery.getOrPut(d) { WatchDaily(d.toString()) }
        if (has(SleepSessionRecord::class)) read(SleepSessionRecord::class, range).filter { it.metadata.id !in seen }.forEach {
            seen += it.metadata.id
            val d = date(it.endTime)
            val mins = Duration.between(it.startTime, it.endTime).toMinutes().toInt()
            recovery[d] = day(d).copy(sleepMinutes = (day(d).sleepMinutes ?: 0) + mins)
        }
        if (has(RestingHeartRateRecord::class)) read(RestingHeartRateRecord::class, range).filter { it.metadata.id !in seen }.forEach {
            seen += it.metadata.id
            recovery[date(it.time)] = day(date(it.time)).copy(restingHr = it.beatsPerMinute.toInt())
        }
        if (has(HeartRateVariabilityRmssdRecord::class)) read(HeartRateVariabilityRmssdRecord::class, range).filter { it.metadata.id !in seen }.forEach {
            seen += it.metadata.id
            recovery[date(it.time)] = day(date(it.time)).copy(hrvMs = round1(it.heartRateVariabilityMillis))
        }
        recovery.values.forEach { d ->
            s = s.copy(dailies = Engine.upsertDaily(s.dailies, d))
            val parts = listOfNotNull(
                d.sleepMinutes?.let { "sleep ${it / 60} h ${it % 60} m" }, d.restingHr?.let { "resting heart rate $it bpm" }, d.hrvMs?.let { "HRV $it ms" },
            ).joinToString(", ")
            s = Engine.addEvent(s, Source.SAMSUNG_HEALTH, Kind.RECOVERY, "Recovery for ${d.date}: $parts.", now, ref = "day:${d.date}")
        }

        // Steps change all day, so they update the daily record but never trigger the coach on their own.
        if (has(StepsRecord::class)) {
            for (offset in 0L..1L) {
                val d = now.toLocalDate().minusDays(offset)
                val start = d.atStartOfDay(zone).toInstant()
                val end = minOf(d.plusDays(1).atStartOfDay(zone).toInstant(), now.toInstant())
                val result = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(start, end)))
                result[StepsRecord.COUNT_TOTAL]?.let { steps -> s = s.copy(dailies = Engine.upsertDaily(s.dailies, WatchDaily(d.toString(), steps = steps))) }
            }
        }

        return s.copy(seenRecordIds = seen.toList().takeLast(5000).toSet())
    }

    private suspend fun <T : Record> read(type: KClass<T>, range: TimeRangeFilter): List<T> =
        client.readRecords(ReadRecordsRequest(recordType = type, timeRangeFilter = range)).records

    private suspend fun averageHr(start: Instant, end: Instant): Int? {
        val samples = read(HeartRateRecord::class, TimeRangeFilter.between(start, end)).flatMap { it.samples }
        return if (samples.isEmpty()) null else samples.map { it.beatsPerMinute }.average().roundToInt()
    }

    private fun origin(r: Record): String {
        val pkg = r.metadata.dataOrigin.packageName.lowercase()
        return when {
            "inbody" in pkg -> Source.INBODY
            "shealth" in pkg || "samsung" in pkg -> Source.SAMSUNG_HEALTH
            else -> Source.HEALTH_CONNECT
        }
    }

    private fun exerciseName(type: Int): String = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "Outdoor run"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Treadmill run"
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walk"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "Ride"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "Strength training"
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "Weight training"
        ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS -> "Calisthenics"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> "Pool swim"
        else -> "Workout"
    }

    private fun round1(v: Double) = (v * 10).roundToInt() / 10.0
}
