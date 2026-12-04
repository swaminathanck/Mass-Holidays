package app.drillbook

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.drillbook.core.AppState
import app.drillbook.core.ChatCoach
import app.drillbook.core.ClaudeCoach
import app.drillbook.core.CoachResult
import app.drillbook.core.Engine
import app.drillbook.core.StateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Single place that owns the state, the Health Connect sync and the calls to Claude. */
object Repo {
    private lateinit var store: StateStore
    private lateinit var secure: SharedPreferences
    private lateinit var health: HealthSync
    private val lock = Mutex()
    private var coach: Pair<String, ClaudeCoach>? = null

    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state
    private val _status = MutableStateFlow<String?>(null)
    /** What the coach is doing right now, or the last problem. null when idle and fine. */
    val status: StateFlow<String?> = _status
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    @Synchronized
    fun init(context: Context) {
        if (::store.isInitialized) return
        val app = context.applicationContext
        store = StateStore(File(app.filesDir, "drillbook-state.json"))
        secure = EncryptedSharedPreferences.create(
            "drillbook-secure", MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC), app,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        health = HealthSync(app)
        appContext = app
        _state.value = store.load()
    }

    private lateinit var appContext: Context

    /** Set by MainActivity while it is visible. */
    @Volatile var foreground = false

    /** A link from a notification ("coach/review:…"), consumed by the UI. */
    val pendingLink = MutableStateFlow<String?>(null)

    /** Save the athlete's feedback on a workout; the caller then runs [syncAndCoach] so Claude reviews it. */
    fun giveFeedback(sessionId: String, text: String, effort: Int?) {
        update { Engine.giveFeedback(it, sessionId, text, effort) }
        Notifier.cancel(appContext, sessionId)
    }

    fun skipFeedback(sessionId: String) {
        update { Engine.skipFeedback(it, sessionId) }
        Notifier.cancel(appContext, sessionId)
    }

    fun health(): HealthSync = health

    val hasApiKey: Boolean get() = apiKey.isNotBlank()

    /** Apply a reply pasted from the athlete's Claude chat. Returns an error message, or null when the plan was updated. */
    fun applyChatReply(text: String): String? {
        var error: String? = null
        update { s ->
            when (val r = ChatCoach.apply(s, text)) {
                is CoachResult.Updated -> r.state
                is CoachResult.Failed -> { error = r.message; s }
            }
        }
        return error
    }

    var apiKey: String
        get() = secure.getString("anthropic_api_key", "") ?: ""
        set(value) { secure.edit().putString("anthropic_api_key", value.trim()).apply(); coach = null }

    /** Apply a local change (a logged set, a weigh-in, a note) and save it. */
    fun update(change: (AppState) -> AppState) {
        _state.value = store.update(change)
    }

    /** Pull new Health Connect data, then ask Claude to review every input it hasn't seen yet. */
    suspend fun syncAndCoach(pullHealth: Boolean = true) = lock.withLock {
        withContext(Dispatchers.IO) {
            _busy.value = true
            try {
                if (pullHealth) runCatching {
                    val before = store.load().awaitingFeedback.map { it.sessionId }.toSet()
                    val pulled = health.pull(store.load())
                    _state.value = store.update { pulled }
                    // In the app the card is on screen already; a notification is for when it's closed.
                    if (!foreground) pulled.awaitingFeedback.filter { it.sessionId !in before }.forEach { Notifier.askForFeedback(appContext, it) }
                }.onFailure { _status.value = "Couldn't read Health Connect: ${it.message}" }

                // Workouts left unanswered too long go to the coach without feedback.
                _state.value = store.update { Engine.releaseStaleFeedback(it) }
                val current = store.load()
                if (current.pendingEventIds.isEmpty()) return@withContext
                val key = apiKey
                // No key: the athlete reviews through their own Claude chat ("Ask Claude" on Today).
                if (key.isBlank()) { _status.value = null; return@withContext }

                _status.value = "Claude is analysing ${current.pendingEventIds.size} new input(s)…"
                val c = coach?.takeIf { it.first == key }?.second ?: ClaudeCoach(key).also { coach = key to it }
                when (val r = c.review(current)) {
                    is CoachResult.Updated -> {
                        val reviewed = r.note.eventIds.toSet()
                        // Keep anything logged while Claude was thinking; take only the coach's fields.
                        _state.value = store.update { fresh ->
                            fresh.copy(
                                plan = r.state.plan, nextIndex = r.state.nextIndex, planHistory = r.state.planHistory,
                                coachNotes = r.state.coachNotes, pendingEventIds = fresh.pendingEventIds - reviewed,
                            )
                        }
                        _status.value = null
                        if (!foreground) Notifier.planUpdated(appContext, r.note)
                    }
                    is CoachResult.Failed -> _status.value = r.message
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("drillbook-sync", ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

/** Runs every hour in the background: new watch or InBody data reaches the coach without opening the app. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Repo.init(applicationContext)
        Repo.syncAndCoach()
        return Result.success()
    }
}
