# Wingman — notes

Decisions made while building, and things to do by hand on the phone.

## Status

- **M0 (skeleton)** — done.
- **M1 (manual tasks)** — done: priority-sorted list, add/edit form, complete with Undo, delete with
  confirmation, recurrence, Home briefing from the priority score. Checked on the emulator (Pixel 9 image).

## Decisions

- **Package / app id:** `com.wingman.app` (the spec said `com.subin.wingman`; changed on request so the
  owner's name isn't in the code).
- **Versions** (latest stable as of 7 Oct 2026, from Maven): AGP 9.4.1, Gradle 9.8.0, Kotlin 2.4.20,
  KSP 2.3.12, Compose BOM 2026.09.00, Navigation 2.10.2, Lifecycle 2.11.0, Hilt 2.60.1,
  androidx.hilt 1.4.0, Room 2.8.5, kotlinx.serialization 1.11.0. compileSdk/targetSdk 37, minSdk 31.
- **AGP 9 built-in Kotlin:** there is no `org.jetbrains.kotlin.android` plugin. The root build declares
  `org.jetbrains.kotlin.jvm` with `apply false` only to pin the Kotlin version. Hilt and Room use KSP (kapt
  doesn't work with built-in Kotlin).
- **Navigation:** Navigation Compose 2.x with type-safe `@Serializable` routes (`ui/navigation/Routes.kt`).
  `TaskEditRoute(taskId = 0)` means "new task".
- **hiltViewModel()** comes from `androidx.hilt:hilt-lifecycle-viewmodel-compose`, not the older
  hilt-navigation-compose.
- **Room:** three tables per the spec (`tasks`, `completions`, `action_log`). Enums are stored by name.
  Deleting a task cascades to its completions. Schemas are exported to `app/schemas/`; commit that folder.
- **Offline:** the manifest *removes* `INTERNET` with `tools:node="remove"`, so a library can't add it back.
  `allowBackup="false"`, so nothing goes to Google Drive backup.
- **Time:** a UTC `java.time.Clock` is injected; values are converted with `ZoneId.systemDefault()` when
  they're displayed, so a timezone change is picked up without restarting the app.
- **Fonts:** Bricolage Grotesque and Figtree are bundled as variable TTFs from google/fonts
  (`res/font/`); licences are in `licenses/`.
- **Icons:** the vector drawables are copied from the mockup SVGs. The launcher icon is a placeholder
  (a yellow "W" on violet, with a monochrome layer).
- **Copy:** UI strings are hardcoded English in Compose for v1. The greeting doesn't use a name.
- **Home:** the briefing shows the top 3 open tasks by priority score ("Pay rent · 2 days late") with one
  sunny "Mark done: <title>" pill for the top one; "Up next" shows tasks 4–6 with tap-to-complete rings.
  "Wingman noticed", the mic button and "Remind me tonight" (needs M2) are hidden.
- **No model yet:** the input bar shows "Import model to enable AI". Chat explains this and offers
  "Add by hand". The model path is `filesDir/models/gemma-4-E2B-it.litertlm` (see `ai/ModelFiles.kt`).

## M1 decisions

- **Recurrence** (`domain/Recurrence.kt`): a sealed type. `parse` is strict and only accepts what `format`
  writes: `DAILY`, `WEEKLY:MON,THU` (distinct days, Mon→Sun order; `WEEKLY:THU,MON` is rejected),
  `MONTHLY:1`–`MONTHLY:31` (no leading zero), `MONTHLY:LAST`, `YEARLY:MM-DD` (real dates; `02-29` allowed).
  M4 should normalise the model's output (e.g. sort weekdays) before validating, or reject and retry.
- **Monthly 29–31** clamp to the month's last day using the rule's own day, so there's no drift:
  MONTHLY:31 goes 31 Oct → 30 Nov → 31 Dec. YEARLY:02-29 is 28 Feb in non-leap years.
- **Next due after completing** a recurring task: the first occurrence strictly after the previous due
  time that is also after the completion time, at the same local time of day. Rent due 5 Oct and paid
  7 Oct → 5 Nov; paid early (3 Oct) → 5 Nov; paid on 10 Dec → 5 Jan (the missed months are skipped, not
  queued). Completing on a due day before its time keeps that day.
- **DST drift (known, not fixed):** occurrences keep the previous due time's local time of day, and there's
  no stored "intended time" field. In a DST zone, a due time that falls in a spring-forward gap is shifted
  (e.g. 02:30 → 03:30) and later occurrences keep the shifted time. Not an issue in Asia/Kolkata (no DST);
  fixing it needs a schema change (an intended local time column), left for later.
- **Completing** (`TaskRepository.complete(id, expectedUpdatedAt)`) is one Room transaction: insert a
  `completions` row (`completedAt`, `dueAtThen`), then move a recurring task to its next due (ACTIVE,
  snooze cleared) or mark a one-off DONE. A "recurring" task with no due date or a broken rule is treated
  as one-off. It does nothing if the row's `updatedAt` differs from what the screen showed, and
  `TaskCompleter` (a singleton) ignores a task that's already being completed, so a double tap can't skip
  an occurrence.
- **Undo** deletes the inserted completion row and restores only what completing changed (due time,
  status, snooze), and only if the task's `updatedAt` still equals what completing wrote. If anything
  changed it since (an edit, or an M2 notification action), the later change wins and only the completion
  row goes. `updatedAt` is set to the undo time.
- **Reopen:** a DONE task's edit screen shows "Done Wed 7 Oct" with **Reopen** (back to ACTIVE, snooze
  cleared). Its completion history is kept.
- **Priority** (`domain/Priority.kt`): buckets compare local calendar days in the device zone. Overdue
  (`isPastDue`) means: a timed task's time has passed; an **all-day task's date is before today**. An
  all-day task is "today" (×6, labelled "Today") for its whole day, as in the spec's example (curd
  expiring today = 2 × 6 = 12); its 09:00 time is only the reminder anchor. A SNOOZED task
  whose `snoozedUntil` is still in the future is scored, sorted and labelled at the snooze time, as a
  timed task (so a
  snoozed overdue bill leaves the overdue group until the snooze ends). Sort: overdue first, then score,
  then earlier effective due (undated last), then id.
- **Relative labels** (`domain/DueLabel.kt`) return text, a lower-case phrase for sentences, and
  `isOverdue`. "Overdue 2d" / "Overdue" (earlier today), "Today 6 PM" / "Today", "Tomorrow 9 AM" /
  "Tomorrow", "In N days" for 2–6, then "Fri 10 Oct" (year added if it's another year). The mockup's
  "In 23 days" is not used; the brief caps "In N days" at 6.
- **Lists re-sort every minute** (a minute ticker), so labels and overdue state stay current while open.
- **Validation** (`domain/TaskValidation.kt`): errors block saving (title required after trimming,
  importance 1–3, a valid rule, a rule needs a due date); a past due (same rule as overdue, so all-day
  today isn't past) is only a warning on the form, and isn't shown for a done task.
- **Change hook:** every repository write ends in `TaskChangeListener.onTaskChanged(change)` (a Hilt
  multibound set, empty in M1). M2 binds the reminder scheduler and M3 the widget refresh with
  `@Binds @IntoSet`; nothing else needs to change.
- **Form** (`ui/tasks/TaskForm.kt`, plain Kotlin, unit tested): the lead time follows
  `defaultLeadMinutes(kind, category)` until the user picks one; a bill filed under Other moves to Bills.
  Picking a repeat rule keeps the due date if it fits, otherwise suggests the rule's first date on or after
  today. When the due date changes, a rule that already fits the new date is kept (MONTHLY:31 fits 30 Nov,
  YEARLY:02-29 fits 28 Feb 2027), so re-picking a clamped date doesn't rewrite the rule; otherwise
  monthly-on-day-N, yearly and single-day weekly rules follow the date (to get "monthly on the 31st", pick
  the 31st). The state lives in the ViewModel (survives rotation) and is mirrored into `SavedStateHandle`
  as JSON (`TaskForm.encode/decode`), so a half-filled form survives process death. Autofocus on the title
  happens once. No time means all-day at 09:00. Save and Delete are single-shot (a double tap can't save
  twice or pop two screens).
- **Editing** keeps the task's status (a DONE task stays DONE), except that moving the due time of a
  snoozed task clears the snooze. `createdAt` always comes from the stored row.
- **Prefill:** `TaskEditRoute(title = "…")` opens a new task with that title (for M4's fallback).
- **Done list:** the task list shows the 30 most recently finished one-off tasks under "Done lately",
  dated and ordered by their latest completion (`updatedAt` only as a fallback), so editing a done task
  doesn't move it; recurring tasks keep their history in the edit screen ("Done Wed 7 Oct, was
  due Mon 5 Oct").
- **Delete** asks first ("Delete “Pay rent”? This can't be undone.") and has no Undo; completions go with
  the task (cascade).
- **Insets:** scrolling screens (task list, form, Debug, Settings) scroll behind the gesture bar and pad
  their content by the bottom inset so the last item clears it. Home's "See all" is a plain text link now,
  flush with the row dates.
- **No schema change** in M1 (still version 1).

## Build machine setup

1. Install Android Studio (it brings the SDK, adb and a JDK). In the SDK Manager, install
   **Android SDK Platform 37** and **Build-Tools 36+**.
2. Open the project folder in Android Studio once, or create `local.properties` with
   `sdk.dir=<path to Sdk>`.
3. `./gradlew assembleDebug testDebugUnitTest`
4. `./gradlew installDebug` with the Pixel connected (see the phone setup in the spec).

## On the phone (M0 check)

- The app opens on Home: greeting, date, a violet briefing card, "Up next", and the input bar.
- Menu (top right) → Settings → Debug → **Add sample tasks**. Home and "See all" should fill in.
  **Clear tasks** empties them again.
- Kill the app and reopen it: the tasks are still there (Room).
- Tap the input bar → Chat explains that the model isn't imported → **Add by hand** opens the (empty) form.

## On the phone (M1 check)

- **See all** → **Add task**: add a bill due on the 31st of a month, Repeats → Monthly ("Every month on the
  31st"). Tap its ring: the snackbar says "Consider it handled. Next one Mon 30 Nov." and the row moves to
  30 Nov. Tap again: 31 Dec. **Undo** puts it back.
- Open the task: **History** lists each completion. **Delete task** asks before deleting.
- Force-stop the app and reopen it: tasks and the "Done lately" list are still there.
- Home: the briefing lists the top 3 by priority (overdue first); **Mark done** completes the top one.
