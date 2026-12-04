# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What's here

Despite the repo name, this repository holds **Drill Book**, a personal workout planner/tracker, in two independent forms. `README.md` and `Test.html` at the root are placeholders.

- `drill-book/index.html`: a single-file web app (vanilla JS, no build). It is published as a claude.ai Artifact (https://claude.ai/artifact/FQxpgvrYsihwuxXcMc9vu6), so it follows the Artifact page contract: no `<html>/<head>/<body>` tags, `<title>`/`<style>` at the top, theme tokens on `:root` with dark-mode overrides. State persists through the Artifact `db` capability (`window.claude.use("db")`, private doc at `data/users/<id>/drillbook`) and falls back to `localStorage` when that's unavailable. Republish with the Artifact tool using the same file path to keep the URL, declaring capabilities `{db, user, sample, dictation}`.
  - Coach without an API key: `sample` asks Claude on the viewer's own Claude plan. `coachPrompt()` sends the rules, the new inputs in `state.queue` and a JSON context; `sample.json` returns analysis, advice, motivation, changes and per-exercise `adjustments`. `applyCoach()` validates them into `state.coach.adj`, capping weight jumps at min(5 kg, max(2.5 kg, 10%)) above what was actually lifted. `exFor()` and `suggest()` read `adj`.
  - Feedback gating: a finished session is marked `awaiting` until the feedback card (effort 1–10 plus text, or speech through `dictation`) is sent or skipped, and is auto-released after 12 h. Check-ins (weight, body fat, sleep, note) go to the queue directly. When `sample` is unavailable, the built-in progression rules still run and the queue waits.
- `drill-book-android/`: a native Android app (Kotlin, Jetpack Compose) that reads Galaxy Watch and InBody data through Health Connect and uses the Claude API to adjust the plan. See `drill-book-android/README.md` for phone setup.

The two apps share no code. The Android `DefaultPlan` mirrors the web app's starting split.

## Android commands

Run from `drill-book-android/`:

```
./gradlew :core:test                                   # coach + plan logic tests, no Android SDK needed
./gradlew :core:test --tests "app.drillbook.core.CoreTest.updaterCapsBigJumpsAndClampsNumbers"   # single test
./gradlew :app:assembleDebug                           # APK (needs Android SDK, platform 36)
```

Without an Android SDK installed, add `--configure-on-demand` so Gradle doesn't configure `:app` (AGP fails without an SDK): `gradle --configure-on-demand :core:test`. There is no lint setup.

## Android architecture

Two modules. Logic that can be tested on the JVM goes in `core`. Only Android-specific code goes in `app`.

- **`core/` (plain Kotlin/JVM):** owns the data model and everything to do with Claude.
  - `Models.kt`: `AppState` is the entire persisted state, saved as one JSON file by `StateStore` (Jackson, atomic temp-file write).
  - `Engine.kt`: pure state transitions. **Every input from any source must go through `Engine.addEvent`**, which appends an `InputEvent` and adds its id to `pendingEventIds`. That queue is what drives Claude reviews.
  - `Coach.kt`: `ClaudeCoach.review(state)` makes a single Messages API call via the Anthropic Java SDK (`com.anthropic:anthropic-java`):
    - model `claude-opus-5-5`, effort HIGH
    - system prompt `SYSTEM_PROMPT` (prompt-cached) holds the coaching rules
    - structured output via a hand-built JSON schema in `schema()`; every object is closed and all fields required
    - server-side refusal fallbacks are enabled through an extra beta header and body property
    - the reply is parsed into `CoachReply`, whose snake_case `@JsonProperty` names must match the schema
    - `ContextBuilder` builds the user message: the new inputs first, then a JSON block of profile, plan and recent history
  - **Feedback gating:** a workout (an app session from `Engine.logSession`, or a watch workout from `HealthSync`) does not go straight to `addEvent`. It is held in `AppState.awaitingFeedback` as a `FeedbackRequest`. `Engine.giveFeedback` or `skipFeedback` stores the text and effort on the `SessionLog` and only then emits the event, with the feedback appended to its summary. `Engine.releaseStaleFeedback`, called at the start of every `syncAndCoach`, skips requests older than `Feedback.WAIT_HOURS` (12).
  - `PlanUpdater.kt`: validates Claude's plan before it replaces the current one. It clamps ranges, caps weight jumps at min(5 kg, max(2.5 kg, 10%)), keeps unchanged weights exactly and rounds new ones to 0.5 kg, rejects plans with fewer than 2 or more than 6 days, empty days or duplicate days, bumps `plan.version`, keeps the last 10 plans in `planHistory` for undo, and clears the reviewed event ids.
- **`app/` (Android):**
  - `HealthSync.kt` reads Health Connect records from the last 14 days. It dedupes them by record id in `AppState.seenRecordIds` and turns new ones into metrics, sessions, dailies and events. The source is inferred from `dataOrigin.packageName`: containing "inbody" means InBody; containing "shealth" or "samsung" means Samsung Health. Steps update dailies but deliberately emit no event.
  - `Repo.kt`: process-wide singleton.
    - `syncAndCoach()` is mutex-guarded: it pulls Health Connect data, then calls the coach if any events are pending. When it applies a result it copies only the coach-owned fields onto a fresh `store.load()`, so inputs logged during the API call are kept.
    - The API key is stored in `EncryptedSharedPreferences`.
    - `SyncWorker` runs the same sync every hour through WorkManager.
  - `Notifier.kt` posts a "How did it go?" notification for each new watch workout awaiting feedback. It needs POST_NOTIFICATIONS, which `MainActivity` requests on Android 13+.
  - **Three coaching modes.** `ChatCoach` (core) writes a message for the athlete's own Claude chat and applies the pasted reply's JSON plan through `PlanUpdater`. This is the default and needs no key ("Ask Claude" on Today). With an API key, `ClaudeCoach` also reviews automatically as an optional mentor. With no key, `syncAndCoach` leaves the queue for Ask Claude.
  - `MainActivity.kt` is the shell: edge-to-edge, five bottom tabs (Today, Plan, Coach, Progress, Connect) with badges for awaiting feedback and unreviewed inputs, and the workout as a full-screen `SessionScreen` (its day id is `rememberSaveable`). It shows a snackbar when a coach review arrives while the app is open, and Back on any other tab returns to Today.
  - **Linking (`ui/Nav.kt`).** Screens never switch tabs themselves: they call `LocalNav.current.to(tab, focus)`, `startSession(dayId)` or `say(message, action) { … }`. A focus is an item key from `Focus` (e.g. `Focus.review(at)`, `Focus.session(id)`, `Focus.WEIGH`); `Screen(focus, onFocused)` scrolls to the item with that key and outlines it briefly, so give every linkable item its `Focus` key. Notifications carry the same link as `Notifier.EXTRA_LINK` ("coach/review:…"), which `MainActivity` (singleTop) hands to `Repo.pendingLink`. Notifications are posted only while `Repo.foreground` is false.
  - `ui/Activity.kt` formats a `SessionLog` (time range, duration, distance, pace, icon by type) and builds the Progress activity timeline (`activityTimeline`: grouped by day, per-item delete, Clear history). Watch workouts carry `startTime`/`endTime`, `distanceM` (`DistanceRecord`) and active `kcal`; logged sessions record their start and end. `Engine.deleteSession` and `clearActivityHistory` drop workouts and their unreviewed inputs but keep `seenRecordIds`, so deleted watch workouts don't re-import. Today's "What's next" uses `Engine.nextTrainingDate`.
  - "Review permissions" opens Health Connect itself (`openHealthConnect`): the permission request shows nothing when everything is granted, or after two refusals.
  - Inputs link to their source through `InputEvent.ref` (a session id, `metric:<date>` or `day:<date>`). `Engine.reviewFor(state, ref)`, `Engine.inputsOf(state, note)` and `Engine.changedExercises(state)` drive "Based on", "Coach's review" and "Was …" on Coach, Progress and Plan.
  - Screens live in `app/.../ui/`. `Theme.kt` holds the design tokens: UEMS cobalt as Material color roles with a designed dark scheme, `Extra` for success and warning, the four-size `Type` scale, `Panel`/`Tag`/`Stat`, and `rememberMic` (voice to text through `RecognizerIntent`, declared under `<queries>` in the manifest). Components read `MaterialTheme.colorScheme`, never raw hex.
  - `SessionScreen` keeps every typed value in saved state, prefilled with the targets, guards Back with a discard dialog, and runs a rest timer after each ticked set. Today starts with a `FeedbackCard` per awaiting workout.
  - Health Connect permissions are declared in `AndroidManifest.xml` and requested from the Connect screen. Adding a record type means updating both the manifest and `HealthSync.readPermissions`.
  - Screenshot tests: `./gradlew :app:recordPaparazziDebug` renders the screens with sample data to `app/src/test/snapshots/images/` without a device (`ScreensTest`). Release builds (`assembleRelease`) are minified with `app/proguard-rules.pro` keeping Jackson and Anthropic SDK classes; add `-x lintVitalAnalyzeRelease -x lintVitalReportRelease -x lintVitalRelease` if lint can't download its dependencies.

When changing what Claude returns, update `CoachReply`, `schema()`, `PlanUpdater` and the test helper `replyFrom` in `CoreTest` together.
