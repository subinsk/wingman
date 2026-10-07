# Wingman — Build Spec for Claude Code

Oct 7, 2026 · @Subin S K

## Overview

Build Wingman, an offline-first Android personal assistant where I type a sentence like "pay rent on the 5th every month" or "this curd expires on the 12th", and the app turns it into a task, reminds me at the right time, and shows my most urgent items in a home screen widget.

All AI runs on-device with **Gemma 4 E2B** (LiteRT-LM). No cloud, no accounts, no server. The target device is my own **Google Pixel 9 (12 GB RAM, 256 GB storage)**, timezone Asia/Kolkata.

The v1 goal is a reliable daily-use loop: capture a task in natural language, confirm it, get reminded, mark it done. Reminders must work even if the AI layer fails.

## Scope

v1 covers the core loop only. Everything else waits until v1 is in daily use.

**In v1**

- Natural-language text input in English and Hinglish (e.g. "kal 5 baje doodh lena hai").
- A confirmation card showing what the AI understood, editable before saving.
- A manual add/edit form that works without the model.
- One-time tasks, recurring tasks (daily, weekly, monthly on day N, yearly) and expiries.
- Completing, snoozing, editing and deleting tasks by sentence ("paid the rent") or by tap.
- Notifications with action buttons: Done, Snooze 1h, Tomorrow.
- A home screen widget listing the top 5 items by priority, with a quick-add button.
- A debug screen for testing reminders and the AI layer.

**Out of scope for v1** (do not build yet)

- Voice input, photo input, share-sheet capture.
- EmbeddingGemma 2, semantic search, memory over history.
- Gmail, SMS, notification listener, calendar or contacts reading.
- Morning brief, location reminders, backup/export, cloud sync of any kind.

## Tech stack

Use current stable versions of everything; check the latest docs rather than relying on memory, especially for LiteRT-LM.

| Area | Choice |
| --- | --- |
| Language / UI | Kotlin, Jetpack Compose, Material 3 |
| Min / target SDK | minSdk 31, target the latest stable SDK |
| Storage | Room (SQLite) |
| Dependency injection | Hilt (or manual DI if simpler) |
| Dates and recurrence | java.time, all times stored as UTC epoch millis, displayed in the device timezone |
| Reminders | AlarmManager exact alarms (setExactAndAllowWhileIdle) |
| Periodic jobs | WorkManager |
| Widget | Jetpack Glance |
| On-device LLM | Gemma 4 E2B via LiteRT-LM Kotlin API, model file `gemma-4-E2B-it.litertlm` (\~2.6 GB) from Hugging Face `litert-community/gemma-4-E2B-it-litert-lm` |
| JSON | kotlinx.serialization |
| Tests | JUnit for logic, Compose UI tests where useful |

Package name: `com.subin.wingman`, app name "Wingman". Single app module is fine for v1, with packages `data`, `domain`, `ai`, `reminders`, `ui`, `widget`.

The model file is **never bundled in the APK**. The app loads it from its own files directory, and provides an in-app "Import model" button that copies a `.litertlm` file chosen with the system file picker.

## Architecture

The AI only proposes actions; deterministic code validates, saves and schedules them. The model never writes to the database and never runs in the background.

1. **Input.** I type a sentence in the chat-style input bar (or tap quick-add on the widget).
2. **Context.** The app builds a prompt with the current date and time, the timezone, and a compact list of active tasks (id, title, next due date).
3. **Model.** Gemma 4 E2B returns JSON containing one or more actions from the schema in the AI layer section.
4. **Validation.** Kotlin code parses and validates the JSON. Invalid output gets one automatic retry with the error message; if it still fails, open the manual form prefilled with the raw sentence.
5. **Confirmation card.** The parsed action is shown in plain words ("Pay rent · monthly on the 5th · remind 2 days before") with Save, Edit and Cancel. Destructive actions (delete) always need confirmation; completing a single clearly matched task may be saved directly with an Undo snackbar.
6. **Save.** The repository writes to Room and logs the change.
7. **Schedule.** The reminder scheduler sets or cancels exact alarms for the affected task.
8. **Surface.** Alarms fire notifications. The widget and the in-app list read from Room and refresh after every change.

Recurring tasks: when an occurrence is marked done, the scheduler computes the next due date from the recurrence rule, updates the task, and schedules the next reminder.

## Data model

Three Room tables. Times are UTC epoch millis.

**tasks**

| Field | Type | Notes |
| --- | --- | --- |
| id | Long, auto | Primary key |
| title | String | Short, e.g. "Pay rent" |
| notes | String? | Free text |
| kind | Enum | TASK, EXPIRY, BILL |
| category | Enum | BILLS, GROCERY, HEALTH, DOCUMENTS, WORK, PERSONAL, OTHER |
| importance | Int | 1 low, 2 normal, 3 high |
| dueAt | Long? | Next due time; null for undated tasks |
| allDay | Boolean | True when no time was given; treat due time as 09:00 local |
| recurrence | String? | Simple rule: `DAILY`, `WEEKLY:MON,THU`, `MONTHLY:5`, `MONTHLY:LAST`, `YEARLY:03-15`, or null |
| leadMinutes | Int | How long before dueAt to send the first reminder |
| status | Enum | ACTIVE, SNOOZED, DONE, ARCHIVED |
| snoozedUntil | Long? | Overrides reminder time while snoozed |
| createdAt / updatedAt | Long | Timestamps |
| source | String | MANUAL or AI, plus the original sentence in `sourceText` |

**completions** — id, taskId, completedAt, dueAtThen. Keeps history for recurring tasks ("when did I last pay rent?").

**action\_log** — id, createdAt, inputText, modelOutputJson, parsedOk, finalAction. Used for debugging the AI layer and building a test set from real usage.

Default lead times by kind and category (editable per task): EXPIRY 1 day, BILL 3 days, DOCUMENTS 30 days, everything else 0 (remind at due time). Monthly rules on day 29–31 fall back to the last day of shorter months.

## AI layer

The model's only job is translating a sentence into JSON actions. Keep the prompt short, give it the current time and active tasks, and validate everything it returns.

**Actions the model can return**

```json
{
  "actions": [
    {"type": "create_task", "title": "Pay rent", "kind": "BILL", "category": "BILLS",
     "importance": 3, "due": "2026-11-05", "time": null,
     "recurrence": "MONTHLY:5", "leadDays": 3, "notes": null},
    {"type": "complete_task", "taskId": 12},
    {"type": "snooze_task", "taskId": 12, "until": "2026-10-08T09:00"},
    {"type": "update_task", "taskId": 12, "changes": {"due": "2026-11-03"}},
    {"type": "delete_task", "taskId": 12},
    {"type": "query", "filter": "due_this_week"},
    {"type": "clarify", "question": "Which bill do you mean?"}
  ]
}
```

**Prompt outline** (system prompt, then user turn)

- Role: "You convert the user's message into JSON actions for a personal task app. Output only JSON, no prose."
- Context block: current local date, weekday and time; timezone Asia/Kolkata; active tasks as `id | title | next due`.
- Rules: resolve relative dates ("kal", "tomorrow", "next Friday", "end of month") against the given date; dates in `YYYY-MM-DD`, times in 24h `HH:mm`; omit time if none was said; use `clarify` when a task reference is ambiguous; never invent task ids.
- 6–10 few-shot examples covering create, recurring, expiry, complete, snooze, Hinglish, and an ambiguous case.

**Validation in Kotlin** (the model is never trusted directly)

- JSON parses into the sealed class `AiAction`; unknown types are rejected.
- Task ids must exist in the active list.
- Dates must be valid; a due date in the past is flagged on the confirmation card, not silently saved.
- Recurrence strings must match the allowed patterns.
- On failure, retry once with the validation error appended; after that, fall back to the manual form.

**Model loading**

- Load lazily on the first message, keep it warm while the app is in the foreground, release it 2 minutes after the app goes to the background.
- Try the GPU backend first, fall back to CPU, and show which one is active on the debug screen.
- If no model file is imported, the input bar shows "Import model to enable AI" and the manual form still works.
- Put the model behind an `AiParser` interface so a fake implementation can be used in tests.

## Reminders, priority and widget

Reminders are plain Android alarms with no AI involved, so they fire reliably even if the model is missing or broken.

**Reminders**

- Each active dated task gets an exact alarm at `dueAt − leadMinutes` (or `snoozedUntil`). Importance 3 tasks get a second alarm at `dueAt` if still not done.
- Permissions: `POST_NOTIFICATIONS` at runtime; exact alarms via `USE_EXACT_ALARM` or `SCHEDULE_EXACT_ALARM` (check `canScheduleExactAlarms()` and send me to settings if denied); `RECEIVE_BOOT_COMPLETED`.
- Reschedule all alarms on boot, on time or timezone change, and in a daily WorkManager safety sweep.
- Two notification channels: **Urgent** (importance 3 or overdue, high priority) and **Reminders** (everything else).
- Notification actions: **Done**, **Snooze 1h**, **Tomorrow 9 AM**, handled by a BroadcastReceiver without opening the app. Tapping the notification opens the task.

**Priority score** (pure function, unit tested)

| Due status | Urgency |
| --- | --- |
| Overdue | 10 |
| Due today | 6 |
| Within 3 days | 4 |
| Within 7 days | 2 |
| Later | 1 |
| No date | 0.5 |

Score = importance (1–3) × urgency. Overdue tasks always sort above non-overdue ones; ties break by earlier dueAt. So overdue rent (3 × 10 = 30) beats curd expiring today (2 × 6 = 12).

**Widget (Glance)**

- Shows the top 5 tasks by score: title, a relative label ("Overdue 2d", "Today 6 PM", "In 3 days"), red for overdue.
- Each row has a tap-to-complete checkbox; tapping the title opens the task.
- A "+" button opens the app straight to the input bar.
- Refresh after every database change, plus a WorkManager job just after midnight so relative labels stay correct.

## Design

The HTML mockups in `design/` are the visual reference: match their colors, type, spacing, layout and copy tone in Jetpack Compose. Light theme first; dark theme later.

| Role | Color |
| --- | --- |
| Primary (violet) | `#5B3FD9` |
| Primary pressed / link text | `#4429B8` |
| Accent (sunny yellow) | `#FFD23F` — always with ink text, never white |
| Ink (text) | `#1C1240` |
| Muted text | `#5A5277` |
| Overdue | `#C4281C` |
| Ground (background) | `#F6F4FE` |
| Soft violet (chips, icon tiles) | `#ECE8FD` |
| Hairline borders | `#E2DDF7` |

**Type:** Bricolage Grotesque (600/700) for headings, Figtree (400–600) for body. Bundle both in `res/font`.

**Avatar:** `assets/wingman-head.png` is the in-app avatar, shown as a circle with a 2 px yellow ring. `assets/wingman-avatar.png` is the full image for the splash screen. The launcher icon needs a simplified vector version (adaptive + monochrome themed icon); use a placeholder until it exists.

**Screens**

- `design/Home.html` — assistant home: greeting, briefing card, "Wingman noticed", Up next, question chips, input bar.
- `design/Chat.html` — conversation with the confirmation card inside Wingman's reply.
- `design/Notification.html` — notification layout, actions and copy tone.
- `design/Widget.html` — home screen widget.

**v1 adaptations of the mockups**

- The briefing card shows the top 3 tasks by priority score, built in code with no AI call.
- Hide "Wingman noticed" until Gmail/SMS land (v3–v4) and the mic button until voice lands (v2).
- The widget's round button opens the app straight to the input bar.

**Voice:** a loyal friend, warm and a little cheeky, never preachy. Examples: "I've got your back today.", "Consider it handled.", "Pay it today and I'll stop nagging, promise." Errors stay plain and helpful.

## Milestones

Build reminders before AI: a reliable task app without AI is useful, an AI parser without reliable reminders is not. Each milestone ends with the app installed and checked on the Pixel 9.

1. **M0 — Skeleton.** Project setup, Room, Hilt, Compose navigation, empty screens, debug screen. Builds and installs.
2. **M1 — Manual tasks.** Task list sorted by priority, add/edit form, complete, delete, recurrence logic with unit tests.
3. **M2 — Reminders.** Exact alarms, notification channels and actions, boot and time-change rescheduling, daily safety sweep.
4. **M3 — Widget.** Glance widget with top 5, tap-to-complete, quick add, midnight refresh.
5. **M4 — AI parsing.** Model import, LiteRT-LM loading, prompt, JSON validation and retry, confirmation card, action log. Test set of 40+ sentences with expected actions.
6. **M5 — Polish.** Empty states, error messages, Undo snackbars, dark theme, small speed fixes.

I use the app for real between M3 and M4, so the AI layer is built against my actual task patterns.

## Rules for Claude Code

Work one milestone at a time, and stop for my review at the end of each.

- Before writing code for a milestone, post a short plan: files to create, key classes, open questions. Wait for my OK.
- Run `./gradlew assembleDebug` and the unit tests before saying a milestone is done. Fix failures yourself.
- Ask before adding any dependency not listed in the tech stack.
- Check current official docs for LiteRT-LM, Glance and exact alarm rules instead of guessing APIs; these change often.
- Keep business logic (recurrence, priority, validation) in plain Kotlin with no Android imports, so it is unit-testable.
- No network calls anywhere in v1, and no INTERNET permission. No analytics, no crash reporting SDKs.
- Never bundle the model file in the repo or the APK. Add `*.litertlm` to `.gitignore`.
- Commit at the end of each milestone with a clear message.
- Keep a short `NOTES.md` with decisions made and anything I need to do manually on the phone.

## Testing on the Pixel 9

Install Android Studio on the laptop (for the SDK, adb and Logcat), let Claude Code build from the terminal, and install over USB or Wi-Fi.

**One-time phone setup**

1. Settings → About phone → tap **Build number** 7 times to unlock Developer options.
2. Settings → System → Developer options → turn on **USB debugging**.
3. Plug in with a USB-C cable, accept the "Allow USB debugging" prompt, then check with `adb devices`.
4. Optional, no cable: Developer options → **Wireless debugging** → Pair device with pairing code, then `adb pair <ip:port>` and `adb connect <ip:port>`.

**Install and run**

- `./gradlew installDebug` builds and installs the debug app. Open it from the app drawer.
- Logs: `adb logcat --pid=$(adb shell pidof -s com.subin.wingman)`.
- Grant notification and exact alarm permissions when the app asks.
- Add the widget: long-press the home screen → Widgets → find the app → drag it on.

**Getting the model onto the phone**

1. On the laptop, download `gemma-4-E2B-it.litertlm` from the Hugging Face repo `litert-community/gemma-4-E2B-it-litert-lm` (\~2.6 GB).
2. Before touching the phone, test the prompt on the laptop with the LiteRT-LM CLI (`litert-lm run …`) against the sentence test set. Prompt problems are much faster to fix here.
3. `adb push gemma-4-E2B-it.litertlm /sdcard/Download/`
4. In the app, tap **Import model** and pick the file. Delete the copy in Downloads afterwards.

**What to check at each milestone**

- [ ] M1: tasks survive app restart; recurring monthly task on the 31st lands on Nov 30.
- [ ] M2: a test reminder set 1 minute ahead fires with the screen off.
- [ ] M2: reminders still fire in Doze. Force it with `adb shell dumpsys deviceidle force-idle`, undo with `adb shell dumpsys deviceidle unforce`.
- [ ] M2: after `adb reboot`, alarms are rescheduled. Inspect with `adb shell dumpsys alarm | grep com.subin.wingman`.
- [ ] M2: Done, Snooze 1h and Tomorrow work from the notification without opening the app.
- [ ] M3: widget updates within a few seconds of completing a task in the app, and vice versa.
- [ ] M4: first response time after model load, on GPU and CPU (note both on the debug screen).
- [ ] M4: at least 90% of the sentence test set parses into the expected action; the rest go to clarify or the manual form, never a wrong silent save.
- [ ] M4: app memory stays reasonable with the model loaded (Android Studio → Profiler).

## Later roadmap

Not for v1; listed so the v1 design does not block them.

- **v2:** voice input (Gemma 4 accepts audio directly), share-sheet capture, morning brief notification, encrypted backup and export, biometric lock.
- **v3:** EmbeddingGemma 2 for search and memory over history, photo capture of bills and labels, notification listener, SMS and calendar suggestions, location reminders.
- **v4:** daily Gmail sync via the Gmail API (read-only, `after:` timestamp catch-up, runs while charging), with every found item shown as a suggestion to confirm.
