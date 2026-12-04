# Drill Book for Android

A training app that reads your Galaxy Watch (through Samsung Health) and InBody scans (through the InBody app),
and uses Claude to review every new input and update your workout plan.

## How it works

1. **Inputs from any source become events.** A logged gym session, a weigh-in, a note ("left shoulder sore"),
   a watch workout, a night's sleep with resting heart rate and HRV, or an InBody scan. Each is saved as one line in
   the app's history and queued for review.
2. **Every workout asks for your feedback first.** When you finish a session in the app, or the watch records a
   workout, a "How did it go?" card appears at the top of Today (and a notification, for watch workouts). Pick an effort
   score from 1 to 10 and type how it felt, or tap **Speak instead** to dictate it with the phone's speech-to-text
   (no extra permission needed). **Send to coach** queues the workout together with your words. **Skip**, or no answer
   within 12 hours, sends it without feedback.
3. **Claude reviews the queue.** When you finish a session or send a note, the app asks Claude straight away. Data from
   the watch and InBody is pulled from Health Connect when you open the app and every hour in the background, and
   anything new is sent in one request. That request has your profile, the current plan, your recent sessions, body
   metrics and recovery data, plus the new inputs.
4. **Claude returns structured JSON:** an analysis, the next session with advice for today, a line of motivation, the
   list of changes and the full updated plan. The schema is in `core/.../Coach.kt`.
5. **The app checks the plan before using it** (`PlanUpdater.kt`). It clamps sets, reps, rest times and calories to
   sane ranges, limits any weight increase to 5 kg or 10% per update, and rejects unusable plans so your old plan stays.
   The last 10 plans are kept and **Undo last plan change** on the Plan tab restores the previous one.

Model: `claude-opus-5-5` at high effort, with server-side refusal fallbacks enabled. The coaching rules (progression,
recovery, fat-loss pacing, injuries, deloads, how to read your feedback) are in `ClaudeCoach.SYSTEM_PROMPT`.

## Two ways to get Claude's coaching

- **Ask Claude (uses your Claude Pro plan, no API key).** On Today, tap **Send my data to Claude**. This opens the Claude app, or claude.ai with the message copied, carrying your rules, new inputs and history. Send it, copy Claude's whole reply, then come back and tap **Paste** and **Update my plan**. The app reads the JSON plan in the reply and applies it with the same safety checks.
- **Claude API mentor (optional).** Add an API key in Connect and Claude also reviews every new input automatically, even in the background. API use is billed separately from a Pro plan.

## Project layout

| Module | What's in it |
|---|---|
| `core/` | Plain Kotlin, no Android: data model, default plan, the Claude coach, plan validation, JSON storage. Unit tests in `core/src/test`. |
| `app/` | Android app: Jetpack Compose UI, Health Connect sync (`HealthSync.kt`), background sync (`Repo.kt`), encrypted API key storage. |

## Build and install

You need Android Studio (or the Android SDK with platform 36) and a phone with Android 9 or later.

```
./gradlew :core:test          # runs the coach and plan tests, no Android SDK needed
./gradlew :app:assembleDebug  # builds app/build/outputs/apk/debug/app-debug.apk
```

Install the APK on your phone with Android Studio, or `adb install app/build/outputs/apk/debug/app-debug.apk`.

## Set up on the phone

1. **Health Connect**: built into Android 14 and later. On older phones, install it from the Play Store.
2. **Samsung Health**: Settings › Health Connect: allow exercise, heart rate, sleep, steps and weight.
3. **InBody app**: turn on syncing to Health Connect, or to Samsung Health, which passes the data on to Health Connect.
4. **Drill Book › Connect**: tap **Connect** and allow the permissions, including background access.
5. **Drill Book › Connect › Claude coach**: paste an Anthropic API key from https://platform.claude.com.
   It's stored encrypted on the phone (Android Keystore) and only sent to api.anthropic.com.

## Notes

- Each review is one Claude API call, billed to your API key. Steps don't trigger a review on their own because
  they change all day.
- The API key lives on the device, which is fine for a personal app. Before giving the app to other people, move
  the Claude call to a small server you control so no key ships in the app.
- Claude's suggestions are coaching, not medical advice. For pain that doesn't go away, see a physiotherapist or doctor.
