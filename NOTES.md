# Wingman — notes

Decisions made while building, and things to do by hand on the phone.

## Status

- **1.0.0 (15 Oct 2026)** — M0–M5 and v2/v3/v4 built; 818 unit tests green; signed release APK `D:/wingman-dev/release/wingman-1.0.0.apk` (arm64-v8a + x86_64). Install steps: `INSTALL.md`. Not verifiable on the laptop (check on the Pixel): GPU speed, real-mic voice (English + Hinglish), Gmail sign-in (needs your Cloud project, `docs/GMAIL_SETUP.md`), SMS/listener after "Allow restricted settings".

- **M0 (skeleton)** — done.
- **M1 (manual tasks)** — done: priority-sorted list, add/edit form, complete with Undo, delete with
  confirmation, recurrence, Home briefing from the priority score. Checked on the emulator (Pixel 9 image).
- **M2 (reminders)** — done: exact alarms per task and slot, two notification channels with Done / Snooze 1h /
  Tomorrow 9 AM, tap-to-open, boot/time/timezone/update rescheduling, daily WorkManager sweep, permission
  cards on Home, "Remind me tonight", Debug reminder tools. Checked on the emulator (screen off, Doze, reboot).
- **M3 (widget)** — done: Glance widget with the top 5 by priority, tap-to-complete rings, tap a title to open
  the task, "+" to Chat with the input focused, refresh on every write, app start, time/zone changes, midnight
  and when a task turns overdue.
- **M4b (Android AI)** — done: LiteRT-LM engine (GPU→CPU fallback, warm in the foreground, released 2 minutes
  after), model import with checksum (E2B or E4B, switchable), chat with confirmation cards for every action, query
  answers in code, clarify, fallback to the form, action log, Home input and chips, Debug AI tools and test sentences.

- **M5 (polish)** — done: dark theme, motion system (transitions, press feedback, complete animation, list
  animations, skeletons, typing dots), splash, launcher/monochrome/notification icons from the head, empty and
  error states, "Waking up Wingman…", timeout retry, Undo everywhere, accessibility and large-font fixes.
- **General chat** (2 Nov 2026) — Chat also answers ordinary questions: a code router picks task or chat per message,
  Gemma replies stream into markdown bubbles with Stop/Copy/New chat/Just chat. See "General chat" below.
- **v2 core (backend)** — done: voice recorder + Gemma transcription, share-sheet trampoline, morning brief,
  encrypted backup/restore, app lock. UI wiring pending (checklist in "v2 core" below).
- **v3 (backend, no photos)** — done: DB v3 (location columns, `suggestions`, `embeddings`), "Wingman noticed"
  inbox fed by the notification listener, SMS (receiver + 30-day scan) and calendar, EmbeddingGemma 2 semantic
  search + memory answers ("when did I last pay electricity?"), geofenced location reminders. UI wiring pending
  (checklist in "v3" below).
- **v4 Gmail sync (backend)** — done: read-only Gmail via AuthorizationClient, daily while charging on Wi-Fi plus
  "Sync now", `after:` catch-up, found items go to the v3 suggestions inbox. Needs the user's Google Cloud project
  (`docs/GMAIL_SETUP.md`). UI wiring pending (checklist in "v4 Gmail sync" below).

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
- **Offline:** until v4 the manifest *removed* `INTERNET` with `tools:node="remove"`. v4 declares it for Gmail sync
  only (off until the user signs in); see "v4 Gmail sync" for how everything else is kept off the network.
  `allowBackup="false"`, so nothing goes to Google Drive backup.
- **Time:** a UTC `java.time.Clock` is injected; values are converted with `ZoneId.systemDefault()` when
  they're displayed, so a timezone change is picked up without restarting the app.
- **Fonts:** Bricolage Grotesque and Figtree are bundled as variable TTFs from google/fonts
  (`res/font/`); licences are in `licenses/`.
- **Icons:** the vector drawables are copied from the mockup SVGs. The launcher icon was a placeholder until M5
  (a yellow "W" on violet, with a monochrome layer).
- **Copy:** UI strings are hardcoded English in Compose for v1. The greeting doesn't use a name.
- **Home:** the briefing shows the top 3 open tasks by priority score ("Pay rent · 2 days late") with one
  sunny "Mark done: <title>" pill for the top one; "Up next" shows tasks 4–6 with tap-to-complete rings.
  "Wingman noticed" and the mic button are hidden. M2 added the second pill, "Remind me tonight".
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

## M2 decisions

- **Reminder plan** (`domain/ReminderPlan.kt`, pure, unit tested) plans up to three reminders per open dated
  task, one per slot: **FIRST** at `dueAt − leadMinutes` (or `snoozedUntil` while snoozed), **DUE** at
  `dueAt` for importance 3 (dropped if it equals FIRST, or if a snooze runs past it), and **NAG**. Only the
  **earliest** is armed as an alarm (see Alarms); each firing re-plans the task.
- **Overdue nag (beyond the spec, from the mockup's "Rent is 2 days late"):** once a day at 09:00 local
  while the task is still open, starting 09:00 on the day *after* the due date (a task due at 08:00 isn't
  nagged an hour later). Snoozing pauses it; the nag after a snooze is the first 09:00 after the snooze.
- **Missed reminders:** a new column `tasks.lastRemindedAt` (DB version 2, auto-migration 1→2; setting it
  doesn't bump `updatedAt`) records when a reminder was last shown. The reminder that should have fired most
  recently (the latest nag, else DUE for important tasks, else FIRST) counts as **missed** if the user
  hasn't seen the task since: no reminder shown and no edit after it. A missed one is caught up **1 minute
  from now** (never later than `dueAt`). The armed catch-up time is remembered (SharedPreferences
  `reminder-catch-ups`) and reused by later re-plans while it's still ahead, so repeated reschedules can't
  keep pushing it forward. After reboots, force-stops and phone-off nights you get one catch-up, not one per
  reschedule.
- **Created or edited inside the lead window** (`leadWindowReminder`), decided from the time of the edit
  so it doesn't shift later:
  - Due **more than a day after the edit** (a passport with a 30-day lead added 25 days before expiry, a
    bill added two days before it's due): FIRST at the **first 09:00 at least an hour after the edit**.
    That's never an instant ping, and never silence until the due day. If that 09:00 is missed (phone off),
    it's caught up.
  - Due **within a day** of the edit: FIRST moves to `dueAt` (no ping a minute after typing it).
  - An edit after the lead reminder also earns one more reminder by the same rule.
- **Snooze targets** (`domain/Snooze.kt`): Snooze 1h = now + 1h. **Tomorrow 9 AM is always the next calendar
  day**, even at 2 AM, because the button says "Tomorrow". "Remind me tonight" = 20:00 today, or tomorrow
  09:00 once it's 20:00 or later (the pill then reads "Remind me tomorrow").
- **Snooze** = status SNOOZED + `snoozedUntil` (`TaskRepository.snooze`). When its alarm fires, the task goes
  back to ACTIVE with the snooze cleared (`markReminded`, one transaction) and the reminder is shown.
- **Copy** (`domain/ReminderCopy.kt`): deterministic, no randomness. Bills: "Rent is 2 days late" / "It was
  due Mon 5 Oct. Pay it today and I'll stop nagging, promise." The subject comes from the title only when it
  converts cleanly ("Pay rent" → "Rent", or a title ending in bill/rent/EMI/fee/…); otherwise
  "Netflix · 2 days late". Expiries: "Curd expires tonight" / "Into tonight's dinner, maybe?" (food lines
  only for Grocery; otherwise "Sort it out today if you still need it."). Documents: "· due in 30 days"
  with a paperwork nudge. Timed tasks within −5/+15 minutes of their time are "now", not overdue.
- **Channels:** `urgent` (IMPORTANCE_HIGH, heads-up) for importance 3 or overdue; `reminders`
  (IMPORTANCE_DEFAULT) for the rest. After creation only the user can change a channel's importance.
- **Alarms** (`reminders/ReminderScheduler.kt`):
  - `setExactAndAllowWhileIdle(RTC_WAKEUP)`, not `setAlarmClock` (that would take over the status-bar
    "next alarm").
  - **One alarm per task**, its earliest planned reminder. A full reschedule (`earliestAlarms`) arms the
    soonest **400** across all tasks (a margin under Android's 500-per-app cap), so if there are ever more,
    the far-off ones wait for a later sweep instead of the soonest being dropped.
  - Without exact-alarm permission (only possible on Android 12 here) it falls back to
    `setWindow(…, 10 min)`: at most 10 minutes late outside Doze, possibly later while the phone sleeps.
    The Home card says so.
  - PendingIntents are unique per (task, slot) via the data URI `wingman://reminder/{id}/{slot}`,
    `FLAG_IMMUTABLE`, with the task's `updatedAt`/`dueAt` as extras.
  - Every reschedule cancels all slots first and re-reads the row under a mutex (so racing change events
    end on the latest state). It also clears a shown notification that's outdated (task done, snoozed, or
    due moved).
  - Each task is armed inside its own try/catch, so one failure (e.g. the cap) can't break the loop.
- **Sentinel and app start:** a PendingIntent kept alive by a 10-year inexact alarm. Force-stop and reboot
  wipe it with every other alarm. `WingmanApp.onCreate` does a full `rescheduleAll()` **only when the
  sentinel is missing**, so an alarm or a notification button cold-starting the process doesn't re-arm
  everything. Start-up work runs in a scope with a `CoroutineExceptionHandler` that logs, so it can't crash
  the app on every start. Receivers (`runAsync`) and the sweep worker (logs, `Result.retry()`) catch too.
- **Firing** (`ReminderReceiver` → `ReminderHandler`, `goAsync` + 8 s timeout): the alarm is dropped as stale
  if the task is gone, finished, still snoozed, or its `updatedAt`/`dueAt` changed since arming (the task is
  then re-armed from Room in case its own reschedule was lost). It's dropped as a duplicate if a reminder
  for the task was shown in the last minute. Otherwise the notification is posted, then `markReminded`
  arms the next one.
- **Notification:**
  - Small icon `ic_notification` (monochrome "W"), the round avatar as large icon, violet accent, BigText
    body, `CATEGORY_REMINDER`. One notification per task (tag `task`, id = task id).
  - Actions are explicit broadcasts to `NotificationActionReceiver`, carrying the **`dueAt` of the
    occurrence shown**. Done/Snooze first cancel the notification (action buttons don't dismiss it), then
    are refused unless the task is still open and on that occurrence (`matchesShownReminder`). A second
    tap, or a stale notification, can't complete next month's rent too. Done then goes through
    `TaskCompleter` (in-flight guard + `updatedAt` check).
  - The mockup's third button says "Tonight 8 PM"; the spec's "Tomorrow 9 AM" is used.
  - **Grouping:** all reminders share a group. When reminders arrive within 2 minutes of each other (the
    09:00 nags, catch-ups after a reboot), only the first alerts. The rest are posted silently, and a silent
    summary ("2 things need you", one line each) collects them. The summary is only cancelled once no
    reminder is left, because cancelling a summary also cancels its children.
  - **Tapping** opens the task's edit screen: an Activity PendingIntent with `ACTION_OPEN_TASK` + task
    id. MainActivity is `singleTop` and passes the id to the NavHost (cold start and `onNewIntent`). It's
    ignored when the intent carries `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` (relaunch from Recents replays it;
    the task may be gone). If that task's edit screen is already on top, no second one is pushed. A manual
    check stands in for `launchSingleTop`, which with type-safe routes would reuse the top entry and its
    ViewModel for a different task id.
- **Rescheduling:** `RescheduleReceiver` (not exported; system broadcasts still arrive) handles
  BOOT_COMPLETED, TIME_SET, TIMEZONE_CHANGED, TIMEZONE_OFFSET_CHANGED (API 37; unverified whether manifest
  receivers get it), MY_PACKAGE_REPLACED, SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED and the sentinel.
  **No LOCKED_BOOT_COMPLETED:** Room is in credential-encrypted storage, so reminders due before the first
  unlock fire as catch-ups right after it.
- **Daily sweep:** unique periodic work `reminder-sweep` (24 h, KEEP) calls `rescheduleAll()`. WorkManager
  uses `HiltWorkerFactory` through `WingmanApp`'s `Configuration.Provider`; only the WorkManager initializer
  is removed from androidx.startup. `DailyWork.enqueue(…, nextRunAt, UPDATE)` is the reusable helper for
  M3's midnight job.
- **Bulk deletes** (Debug → Clear tasks) can't list the old alarms, so those fire later and are dropped as
  stale. `AlarmManager.cancelAll()` (API 34+) isn't used because it would also cancel WorkManager's
  force-stop sentinel alarm.
- **Permissions UX:** Home shows "Turn on notifications so I can actually remind you." when notifications
  are off. The first tap asks; once the system won't ask again (or the app's notifications are switched off
  in settings) it opens the app's notification settings. A second card ("Exact alarms are off, so
  reminders can be up to 10 minutes late, or later while the phone sleeps. Let me use them?") opens
  `ACTION_REQUEST_SCHEDULE_EXACT_ALARM`. Both re-check on resume.
- **Debug → Reminders:** "Test reminder in 1 minute" creates (or reuses) a real task "Test reminder" due a
  minute from now, so its notification has working buttons. "Fire now: top task" shows the top task's
  reminder without touching alarms. "Reschedule all" re-arms everything. "Run daily sweep" runs the sweep
  worker once as one-time work (periodic work can't be forced early), which checks the Hilt worker factory.
  "Next reminders" lists the next 10 from the full plan (all slots, not just the armed ones).
- **Migration test:** `app/src/androidTest/.../MigrationTest.kt` (`MigrationTestHelper`, 1→2 keeps rows and
  adds a null `lastRemindedAt`). The Room Gradle plugin puts `app/schemas/` into the test APK's assets.
  Run it with `assembleDebugAndroidTest`, `adb install -r` both APKs, then
  `adb shell am instrument -w -e class com.wingman.app.data.db.MigrationTest com.wingman.app.test/androidx.test.runner.AndroidJUnitRunner`.
  Don't use `connectedDebugAndroidTest`: it uninstalls the app afterwards, wiping the data on the device.
- **New dependencies** (approved): `androidx.work:work-runtime-ktx` 2.12.0, `androidx.hilt:hilt-work` 1.4.0,
  `androidx.hilt:hilt-compiler` 1.4.0 (KSP); for the migration test `androidx.room:room-testing` 2.8.5,
  `androidx.test:runner` 1.7.0, `androidx.test.ext:junit` 1.3.0.
- **Checked on the emulator (API 37):**
  - The test reminder fired on time with the screen off, and in forced deep Doze.
  - After `adb reboot`, BOOT_COMPLETED reached the non-exported receiver and the same alarms were back.
  - A timezone change re-armed the 09:00 nags in the new zone.
  - Done, Snooze 1h and Tomorrow 9 AM worked from the shade with the launcher in front (Room rows checked).
    A double tap on a daily task's Done gave one completion and a one-day move.
  - Tapping opened the task on cold and warm starts. A Recents-style replay was ignored, and opening the
    same task twice left one edit screen.
  - The permission card came back after `pm revoke` and went after granting.
  - Two reminders within a minute were grouped under one summary.
  - Killing the process caused no full reschedule on restart; a force-stop did.

## M3 decisions

- **Content** (`domain/WidgetSummary.kt`, pure, unit tested): the top 5 open tasks by `Priority.sort`, each with
  the shared `DueLabel` text ("Overdue 2d", "Today 6 PM", "In 3 days", "Fri 16 Oct"; nothing for undated
  tasks). The mockup's bare "Fri"/"Sun" aren't used: "In N days" covers 2–6 days and a bare weekday further out
  would be ambiguous. Tones: **overdue** (red ring and label), **soon** = due today or tomorrow (violet ring,
  #4429B8 label, medium weight), **later** = anything else (#A99FD6 ring, muted regular label). A pending snooze
  counts at its snooze time, as everywhere else.
- **Status line:** "N things need you" counts overdue + due today across *all* open tasks (not just the five
  shown); "1 thing needs you"; "All clear today" for none. Empty state: "Nothing on your plate. Tap + to add
  something."
- **Layout** (`widget/WingmanWidget.kt`, `widget/WidgetLayout.kt`): white card, 28dp corners, padding 12/12/10/8,
  44dp header (32dp avatar, "Wingman" bold 16sp, status 13sp muted, 44dp violet "+"), 44dp rows (20dp ring in a
  44dp target, title 16sp medium, label 14sp). `SizeMode.Responsive` with one breakpoint per row count
  (114/158/202/246/290dp tall), so a short widget shows 1–4 rows instead of clipping. System fonts: Glance can't
  use the bundled ones; bold stands in for Bricolage 700, medium for Figtree 600. Light palette only (M5).
- **"+" instead of the mockup's mic** (spec v1). It opens `ChatRoute(focusInput = true)`: Chat focuses the input
  bar and shows the keyboard. If Chat is already on top, that entry is asked to focus instead of stacking a
  second Chat. The request lives in the entry's `SavedStateHandle` (seeded from the route, cleared once
  handled), so an older Chat further down the stack never takes it, and returning to a Chat doesn't refocus it. **Without an imported model the bar is disabled and can't take focus**, so "+" lands on Chat's
  "I need my brain first" message with **Add by hand**. That goes away once M4 imports the model.
- **Taps:** the ring is `actionRunCallback<CompleteTaskAction>` (Glance's callback receiver, no session needed)
  carrying the occurrence the row showed (`dueAt`). It's refused unless the task is still open on that
  occurrence (`canCompleteFromWidget`, the same rule as M2's notification Done), so a double tap or a stale row
  can't complete the next occurrence of a recurring task. Not an `updatedAt` check: a reminder firing can
  bump `updatedAt` (it ends a snooze) without moving the task, and the ring shouldn't go dead until the widget
  redraws. It then goes through `TaskCompleter` with the current `updatedAt` (in-flight guard). Reminders are
  re-planned by the repository's listeners as for any completion. A refused tap still redraws the widget. No
  Undo from the widget. Title and label together open the task through M2's `ReminderIntents.openTaskIntent`
  (MainActivity → NavHost, same "already on top" check). The header opens the app.
- **Refresh** (`widget/WidgetUpdater.kt`): a `TaskChangeListener` (bound in `WidgetModule`) that launches a
  refresh without holding up the write (the Undo snackbar waits for listeners). Bursts fold together in a
  `Coalescer` (a call returns once a run that *started after it* finishes; tested). A refresh bumps a `ticks`
  flow and calls `updateAll`. Glance's `update` doesn't restart a running session, so the session's content
  combines Room's open-task flow with `ticks` and recomputes "now" and the zone on each; a session that has
  ended is restarted by `updateAll` and reads fresh. Nothing happens when no widget is placed. Receivers that
  end with `goAsync` (reminder alarm, notification Done/Snooze, reschedule, ring tap, widget alarm) **await**
  the refresh before finishing, since the process may be frozen right after; `updateAll` has then either
  updated the running session or enqueued a new one with WorkManager. The reschedule receiver runs the
  reschedule and the widget refresh side by side, each in its own try, so one failing can't skip the other.
- **Time-based refresh**, two mechanisms, both re-armed by each widget session whenever their time changes and
  after each run; the last widget removed cancels both:
  - **Midnight** (`widget/WidgetRefreshWorker.kt`): one unique periodic work (`widget-refresh`, 24 h) pinned to
    00:01 local with `DailyWork.enqueue(…, nextRunAt, UPDATE)`. WorkManager honours the override exactly only
    before a periodic work's first run; after that the next run is at least 15 minutes after the last one.
    That's fine for a run a day apart, but not for changes during the day.
  - **During the day** (`widget/WidgetAlarm.kt`): a timed task's due time passing (it turns red) or a snooze
    ending, +5 s (`nextLabelChange`). One **non-wakeup exact alarm** (`RTC`, our USE_EXACT_ALARM), replaced on
    each re-arm, handled by `WidgetRefreshReceiver`. It fires on time while the phone is awake, and otherwise on
    the next wake-up (when the widget can be seen), without waking it. Chosen over a one-time work request
    (JobScheduler standby quotas, Doze) and inexact `set()` (can slip by up to 75 % of the lead time). Without
    exact alarms (Android 12 only) it uses a 10-minute window.
  - Also refreshed: on every process start (`WingmanApp`), and after the `RescheduleReceiver` broadcasts (boot,
    time set, timezone and offset changes, package replaced), which re-arms both in the new zone. Reboot and
    force-stop clear the alarm; those paths re-arm it.
- **Hilt:** `WidgetEntryPoint` + `EntryPointAccessors.fromApplication` for the classes Glance instantiates.
  `WidgetUpdater` depends only on the context (the repository depends on it); `WidgetData` reads the tasks.
- **Images:** the only bitmap is `drawable-nodpi/widget_avatar.png`, 128 px with the 2dp sunny ring baked in
  (32dp at 4×), passed as a resource so the launcher draws it and nothing counts against Android 17's
  RemoteViews bitmap cap. Rings and "+" are vectors with fixed colors (no RemoteViews tinting).
- **Metadata** (`res/xml/wingman_widget_info.xml`): label "Wingman", description "Your top five things, with a
  tap to tick them off.", target 4×3 cells, min and min-resize 250×114dp (4×2; 114dp is the one-row layout, checked by a unit test), resizable both ways,
  `updatePeriodMillis="0"`, Glance's loading layout as `initialLayout`. Previews: Android 15+ gets the
  generated preview (`providePreview` with sample rows, published once per installed build by
  `WidgetPreviews`, which the system rate-limits); Android 12–14 get `previewImage` (`widget_preview.png`).
  No `previewLayout` (it would have to be hand-written RemoteViews XML).
- **Receiver** `WingmanWidgetReceiver` is `exported="false"`. Checked: the picker lists it, it binds, and
  APPWIDGET_UPDATE and MY_PACKAGE_REPLACED reach it (research open item 1, for this receiver).
- **Force-stop (Android 15+):** the launcher greys the widget out (the app is "stopped" and its PendingIntents
  are gone). One tap on it restarts the app's widget and it redraws; that's platform behaviour.
- **Checked on the emulator (API 37, Pixel launcher):**
  - Placed by dragging from the picker (`input draganddrop`); the default placement is 4×2 cells (about 204dp
    tall), which shows 3 rows. The generated preview shows in the picker. `dumpsys appwidget`:
    `views_bitmap_memory=0`.
  - "Mark done" in the app: the widget had updated by the first UI dump after pressing Home (under 2 s).
  - A widget ring: logged "completed" and the widget redrew within 2 s; Home in the app no longer listed the
    task, and Debug → Next reminders no longer had its reminder.
  - "+" with no model: Chat with "Add by hand". With a temporary 5-byte stand-in model file (removed
    afterwards): Chat with the keyboard up, on a cold activity start, from Home, and with Chat already on top.
  - Title tap opened the edit screen; a second tap on the same title didn't stack another one.
  - Timezone change to Los Angeles and back: the labels and the status line changed within 5 s, and the next
    run moved.
  - Clock set to 23:59:40: `WidgetRefreshWorker` ran at 00:01:00 and "Tomorrow 9 AM" became "Today 9 AM". It
    re-armed itself. Clock and auto time restored afterwards. (Before the review fix, the same job also carried
    the changes during the day; that's now `WidgetAlarm`, see above.)
  - A task due a minute later: the widget turned it red ("Overdue") when its due time passed.
  - After the review fixes: notification **Done** from the shade redrew the widget within 2 s (the receiver
    awaits the refresh). A timed task whose only reminder was an hour earlier turned red on time:
    `WidgetRefreshReceiver` logged at 02:15:05 for a 02:15 due (clock moved forward for the test, then restored).
    Chat A opened by "+", then Settings, then "+" again (Chat B), then back to A: A didn't take focus.
  - Resizing wasn't tried: on this home screen a widget below blocks vertical resizing. The breakpoints are
    unit tested, and the picker preview shows the 5-row layout.
- **Dependency:** `androidx.glance:glance-appwidget` 1.2.0 only. `glance-material3` isn't needed while the
  colors are fixed; M5's dark theme can use `androidx.glance.color.ColorProvider(day, night)` (in Glance core)
  or add it then.

## M4 pipeline (pure Kotlin AI parsing, `ai/pipeline`)

A faithful port of the laptop pipeline in `D:\wingman-dev\ai\` (no Android imports). The app ships **v4**;
v2 is kept so its parity tests keep guarding the shared parts.

| Version | Pipeline hash (`pipeline_hash.py`) | What |
|---|---|---|
| v2 | `adfa778923dc80cd` | prompt v2 (`prompt.md` sha256 `1c3bc6fb…`), `prepass_v2.py` guards + fill, harness normalize/validate |
| **v4** (shipped) | `0d74e0b3e68b23ca` | same prompt; `prepass.py` v4 (rules R1–R9, G1–G10) and harness normalize N1–N4 |

- **Flow:** `buildPrompt` (static v2 system prompt + user turn: clock, today plus 7 days calendar, month end,
  `id | title | due` tasks) → model → `Normalizer` (fences, Python-compatible `raw_decode`, bracket repair,
  wrap, null-drop in `changes`, numeric-string ids, canonical recurrence, v4: N1–N4) → `ActionValidator`
  (per-type schema with jsonschema's messages, real dates, `Recurrence.parse`, ids exist, update changes
  something) → `PostChecks` → `PipelineResult`. Post-check errors (G9, a missed request) are `Invalid`, so the
  orchestrator retries with them, as the harness does live.
- **Swappable units:** `PostChecks(perAction, perList)` chains. v4: `TaskReferenceResolution` (G1),
  `UpdateEvidence` (G10), `QueryCue` (G2), `PostponeToSnooze` (G8), `CreateCues` (G3–G5), then `FillFromCode`
  (G6/G7) and `MissedRequestCheck` (G9), on top of `v4/Resolver` (R1–R7), `v4/TaskMatcher` (R8) and
  `v4/Requests` (R9). v2: `TaskReferenceCheck`, `CreateTaskFixes`, `HintFill`, with `Hints`. A version is a
  `PipelineConfig` (normalize rules + post-checks + hints); `DefaultParsePipeline()` (Hilt) uses
  `PipelineConfig.V4`.
- **`DefaultAiParser`:** prompt → generate → interpret; one retry with the errors; `Fallback` after the retry,
  on an engine exception, or when one `generate` takes longer than its timeout (`withTimeout`, default
  45 s, or the constructor argument). Caller cancellation is rethrown.
- `ActionJson` turns actions back into the schema's JSON (action log, debug). `Resolver.hints()` gives the
  one-line summary of what code resolved. `DefaultParsePipeline.warnings()` lists past-due and past-snooze
  warnings for the confirmation card.

**Parity** (`ParityTest`; recorded model outputs replayed through the Kotlin code, scored by a port of the
harness scorer). Every case's outcome matches the Python's:

| Run | Cases | Kotlin = Python pass | pass / clarify / invalid / wrong | Hinglish |
|---|---|---|---|---|
| v2 testset (final run, live replay) | 69 | 88.4% | 61 / 2 / 3 / 3 | 83.3% |
| v2 blind (live replay) | 110 | 70.0% | 77 / 2 / 4 / 27 | 66.7% |
| v4 testset (re-score) | 69 | 95.7% | 66 / 2 / 1 / 0 | 94.4% |
| v4 blind, now the dev set (re-score) | 110 | 97.3% | 107 / 1 / 1 / 1 | 97.6% |
| **v4 blindset2 (live replay, the judge)** | 110 | **68.2%** | 75 / 9 / 3 / 23 (2 wrong on existing tasks: y013, y034) | 59.3% |

Live replays also check that the model is called exactly as often as in the Python run, and that the retry
carries the same error text. The re-scored v4 runs feed the last recorded attempt to `interpret`, like
`run_testset.py --rescore`. Step-by-step golden tests (`GoldenTest`, `GoldenV4Test`) compare hints/resolver
output, normalized text, tokens, request parts and segments, candidates, normalize/validate/guard results on
every recorded attempt, and about 190 synthetic phrases on 8 clocks and 90 synthetic replies, all against the
frozen Python: no differences apart from the deviations below. The generators are in
`src/test/resources/ai/generator/` (put the frozen Python files in `v2/` or `v4/` next to them and run them
with `D:\wingman-dev\ai\venv`). For a new version (v5), freeze it, copy the files in, regenerate, add a
`PipelineConfig`, and make the parity tests pass.

**Deliberate deviations from the Python**
- **Retry prompt:** the harness retried in the same conversation (second user turn). `Prompt` holds one user
  turn, so `retryPrompt` quotes the first turn, the previous reply and the harness's retry message
  ("That output was rejected: … Reply with the corrected JSON object only.") in one user turn. True
  multi-turn would need a contract change (e.g. a history field on `Prompt`).
- **Task due in the context block:** a timed task renders as `2026-10-14 19:00` (as `prompt.md` documents);
  the harness pasted the case file's `2026-10-14T19:00`. All-day tasks are identical. The timezone is the
  context's zone (the harness always wrote Asia/Kolkata).
- **No crash where the Python raises:** v2 `hints` on "the 0th", "15/13/2027" or a huge "in N days"; v4 on
  "0 jan" (skipped) and "after N days" (the Python reads the number from the wrong regex group and raises a
  TypeError; Kotlin reads it as intended).
- **Never fill an invalid value:** a code-resolved time with minutes over 59 (v2) and a repeat rule that
  `Recurrence.parse` rejects (v2 `MONTHLY:0` or `YEARLY:02-31`, v4 `YEARLY:02-31`) are not filled in.
- **Regex character classes are ASCII** (`\d`, `\w`, `\b`, `\s`); Python's are Unicode. They are the same for
  Latin-script input. Android's ICU regex engine may treat `\b`/`\w` as Unicode; that only matters for
  non-Latin input.
- Message wording only: jsonschema's "Additional properties…" lists the extras sorted; a guard note shows an
  id as `15`, where the Python showed the model's `15.0`.
- The brief said "the 14-day calendar"; the frozen v2 prompt uses today plus the next 7 days (14 days was v1).

**v4.1 (what the app ships, `PipelineConfig.V41`)** = v4 plus two Kotlin-only rules on top of the frozen
Python (so the parity tests above still run against `V4`): **W1** `NumberWords.digitize` (spelled-out ordinals
in date context → "5th", "pehli tarikh" → "1 tarikh", cardinals before baje/o'clock/am/pm or after "at" → digits)
and **T1** `TitleCleanup` (date, time and repeat phrases the resolver found come out of the title; never below two
meaningful words). 15 Oct (B1): T1 also strips spelled-out ordinals, but only after "the" ("on the fifth", "the
twelfth" at the end) or next to a month ("third November"), so "first aid" or "wait a second" stay. `V41RulesTest`
covers both rules; no recorded title in the parity runs changes (asserted), and no Parity/Golden expectation
changed.

**For the Android side** (from the README): greedy sampler `topK = 1, topP = 1.0, temperature = 0, seed = 1`;
thinking off (`enable_thinking = false`); `maxOutputToken = 256`; free-form JSON (not constrained); one fresh
conversation per message with the system prompt prefilled; cap the task list at about 40, nearest due first;
show the confirmation card for every action.

## M4b decisions (Android side of AI parsing)

- **Dependencies** (approved): `com.google.ai.edge.litertlm:litertlm-android` 0.18.0 (Google Maven; ships arm64-v8a
  and x86_64 natives, 16 KB aligned, so no packaging changes) and `androidx.lifecycle:lifecycle-process` 2.11.0
  (ProcessLifecycleOwner). The manifest declares `libOpenCL.so` and `libvndksupport.so` as optional
  `<uses-native-library>` for the GPU backend. INTERNET stays removed. Release builds still aren't minified; if that
  changes, LiteRT-LM needs keep rules (its JNI looks classes up by name, see the research notes).
- **Wiring** (`ai/AiModule.kt`): `ParsePipeline` → M4a's `DefaultParsePipeline`, `LlmEngine` → `LiteRtEngine`,
  `@ModelParser AiParser` → M4a's `DefaultAiParser` (its per-call timeout set to 5 minutes, above ModelManager's own
  per-backend limits plus a GPU→CPU fallback and model loads), and the unqualified `AiParser` (Chat) → `ChatAiParser`, which is the
  model, or `FakeAiParser` when Debug → "Use fake AI" is on (debug builds only; a keyword parser for UI checks).
- **ModelManager** (`ai/ModelManager.kt`, singleton) owns the one LiteRT-LM `Engine`:
  - Every native call (initialize, createConversation, sendMessage, close) runs on one dedicated thread; a mutex
    keeps load, generate and unload from interleaving. A load can't be cancelled half-way (it would orphan an
    engine), so leaving the screen during a load waits for it to finish.
  - Lazy: loads the **active** model on the first message (or Debug → Load now). `EngineConfig(maxNumTokens = 4096,
    cacheDir = cacheDir/litertlm/<model id>)`. GPU first, then CPU when the GPU engine won't start, or when a GPU
    reply throws or takes longer than the GPU limit (that reply is retried on the CPU, and the run stays on CPU).
    Switching the active model in Settings unloads; the next message loads the new one.
  - The engine's caches are big: about 0.8 GB of GPU weight/program cache plus 0.8 GB of XNNPACK (CPU) cache for E2B,
    in the app's cache dir (Android may clear it; it's rebuilt on the next load, slowly).
  - **GPU crash guard (per model):** native GPU work (init, the prewarm, the first reply) runs with that model's
    trial pid committed to prefs (on the model thread). At the next start the GPU is switched off for that model
    only if Android's `getHistoricalProcessExitReasons` says that pid ended in `REASON_CRASH_NATIVE` or
    `REASON_CRASH`; a memory kill, a swipe from Recents, a reinstall or a reboot doesn't count. Debug shows "GPU off
    after a crash: Gemma 4 E2B" and **Reset GPU** gives it another try.
  - **When the GPU falls back to the CPU:** a GPU reply that times out, or a native LiteRT-LM error that isn't about
    the input (`isGpuBackendFailure`; a message too long for the context fails on any backend and doesn't count).
  - **Input cap:** 500 characters in the input bar (longer text is cut off), the same check in `ChatController.send`
    ("That's a lot for one message…", nothing sent), and the parser refuses more than 1,500 (a clarify follow-up
    carries the earlier message and the question). The prompt is about 2,200 of the 4,096 tokens.
  - **Cancel vs close:** `cancelProcess()` and `close()` on a conversation go through one lock (`GuardedCall`), so a
    cancel can't reach freed native memory; a call cancelled before it starts never calls `sendMessage`.
  - **Stuck native code:** after a timeout's `cancelProcess()`, native code gets 20 s to return, and closing the
    engine gets 30 s. If either doesn't finish, the engine is abandoned (`EngineState.Stuck`; no more loads until the
    app restarts) instead of blocking every later call; Debug shows "Stuck: restart the app" and Chat says
    "the AI got stuck. Restart Wingman to use it again".
  - **Background:** going to the background cancels a reply in progress (`cancelProcess()`); the parser's retry then
    can't run either (every call refuses in the background). Chat says "I stopped when you left the app. Send it
    again when you're back, or use the form." without popping the form up, and logs `stopped:background`.
  - **Off the main thread:** `load`/`generate` run on IO (file and prefs checks), the model's parser runs on
    `Dispatchers.Default` (`OffMainParser`: prompt building, fuzzy matching), the importer deletes a leftover part
    file in its own scope.
  - One fresh conversation per call: system prompt from the `Prompt`, `SamplerConfig(topK = 1, topP = 1.0,
    temperature = 0.0, seed = 1)`, `extraContext = {enable_thinking: false}`, `maxOutputToken = 256`, no
    constrained decoding. After each reply (and after a load) the next conversation is created ahead of time with
    `prefillPrefaceOnInit = true`, so the static system prompt is already prefilled for the next message.
  - Timeouts per call: GPU 45 s, CPU 120 s. Cancelling the caller (or the timeout) calls `cancelProcess()` on the
    live conversation; the blocking `sendMessage` then returns and the conversation is closed on the llm thread.
  - Foreground only: `generate`/`load` refuse unless ProcessLifecycleOwner is at least STARTED. Released 2 minutes
    after the app goes to the background (cancelled if it comes back). Nothing in receivers or workers touches it.
  - Exposes `EngineState` (NotLoaded / Loading(backend) / Ready(backend) / Failed(reason)) and `EngineStats`: load
    time, first and last reply latency per backend, process PSS (`Debug.MemoryInfo`, read off the main thread), the
    last raw output, LiteRT-LM's token speeds (experimental benchmark API, debug display only) and why the GPU isn't
    in use.
- **Raw outputs for the log** travel in a `RawOutputCapture` coroutine-context element: Chat (and the Debug test run)
  put one around `AiParser.parse`; `LiteRtEngine` adds each reply and each engine error to it. No contract change,
  and parses running side by side don't mix.
- **Two models** (user decision, E2B scored about 68–70% on blind sets, so E4B is being evaluated): `ModelFiles.KNOWN`
  = Gemma 4 **E2B** (`gemma-4-E2B-it.litertlm`, 2,588,147,712 bytes, sha256 `181938…a63c`) and **E4B**
  (`gemma-4-E4B-it.litertlm`, 3,659,530,240 bytes, sha256 `0b2a89…52e0`). Each lives under its release file name in
  `files/models/`. The **active** model is the one picked in Settings (prefs `ai-models`), else the first one present.
  `ModelFiles.modelFile` / `isImported()` / `MODEL_FILE_NAME` / `EXPECTED_SIZE` / `EXPECTED_SHA256` keep their old
  meaning (the active model; E2B's constants). The prompt and pipeline are the same for both.
- **Model import** (`ai/ModelImporter.kt`, singleton with its own scope, so it survives rotation and leaving
  Settings): `ACTION_OPEN_DOCUMENT` (any MIME type: `.litertlm` has none) → free-space check (file size + 200 MB) →
  copy to `files/models/import.litertlm.part` with SHA-256 computed on the way and progress every 16 MB → `fsync` →
  size and hash identify E2B or E4B → unload the engine → atomic rename onto that model's file → clear its engine
  cache → it becomes the active model. A file that matches neither shows a red warning with **Use anyway** /
  **Discard**; "Use anyway" files it as the model its name suggests ("…E4B…", else E2B). Cancel deletes the part
  file. A part file left by a killed process is deleted the next time the importer starts. Every file operation
  (copy, install, discard, remove, switch) runs one at a time: the screen shows "Installing Gemma 4 E2B…" from the
  tap on, a second tap is ignored, and a failure becomes a message (the scope also has an exception handler), never a
  crash. Installing, removing and switching hold the engine unloaded for the whole file change
  (`ModelManager.withUnloaded`), so a message sent meanwhile can't reload the old file. Settings lists both
  models ("In use · 2.4 GB" / "On the phone · 3.4 GB" / "Not imported", the file name and whether its checksum
  matched), with **Use this one** and **Remove** (confirmed). The copy runs in-process: if Android kills the app in
  the background mid-copy, it has to be redone.
- **Chat** (`ui/chat/ChatController.kt`, plain Kotlin, held by `ChatViewModel` so the conversation survives rotation;
  not persisted across process death, the action log keeps the record):
  - Send → `ParseContext(now in the device zone, open tasks as TaskRef)`, the 40 most pressing by `Priority.sort`
    → typing dots → `AiParser.parse`. One message at a time (the send button waits).
  - **Create:** "Consider it handled. Here's what I'll save, tap anything to change it." then the Chat.html card:
    title, Repeats (if any), Next due / Due (+ time), Remind me ("1 day before, 9 AM" for all-day, "At due time"),
    Category, plus Type and Importance only when not the default, and Notes. A past due date is red with
    "(already passed)" and can still be saved. **Save task** / **Edit** / **Cancel**; tapping a row is Edit.
  - **Edit** opens the M1 form with every field filled: `TaskEditRoute(prefill = TaskForm.encode(), sourceText,
    aiCard)`. The form's own logic is unchanged; a task saved from it is still `source = AI` with the sentence. When
    it's saved, the form tells the Chat entry (its SavedStateHandle) and the card shows "Saved from the form."
  - **Complete / snooze / update / delete:** "Here's what I'll do. Just say the word." then one card each:
    "Mark “Pay rent” done?" (with "This one's 2 days late; I'll line up the next."), "Snooze “Electricity bill” until
    Fri 9 AM?", "Move “Water bill” to 20 Oct?" (other changes: "Update “X”?" with a row per change), "Delete
    “Curd expires”? This can't be undone." (red button). A time in the past is flagged red.
  - **Always confirm** (user decision, overrides the spec's "may save directly"): nothing the AI proposes is written
    until its card is tapped, a clearly named completion included. A confirmed completion goes through
    `TaskCompleter` (in-flight guard + `updatedAt` check) and shows the Undo snackbar ("Consider it handled. Next one
    Sat 5 Dec." / Undo); Undo puts the task back and the card says "Undone. It's back on your list."
  - **Edit locks the card** ("Open in the form…") until the form is saved, or Chat is back without a save (then it's
    usable again), so Save can't also run and create a duplicate.
  - **Failures:** a save that throws keeps the card's buttons ("That didn't save (…). Try again."); other failures
    explain themselves. Each is logged as `failed:<action> (<reason>)`.
  - **Save-time re-check:** the target task is re-read; if it's gone, finished or its `updatedAt` moved since the
    message was parsed, nothing changes and the card says so ("“X” changed since you asked, so I left it.").
  - **Query** is answered in code (`QueryAnswers`): today, tomorrow, this week (today to Sunday), next week (Mon to
    Sun), this month, overdue, all, by each task's effective due (a snooze counts), with `DueLabel` text, at most 10
    rows; narrower answers end with "Also overdue: …" so late things don't hide.
  - **Clarify:** Wingman asks the question; the next message goes to the parser with the context in front:
    "<message that raised it> - <reply> (you asked: <question>)". On the emulator, "the rent one" with only the
    question attached came back as a query; "bill paid - the rent one" was understood. A task saved from such a
    follow-up keeps "bill paid - the rent one" as its sentence.
  - **Multi-action:** one card per action, in order.
  - **Fallback:** "I couldn't quite get that. Here's the form with what you said." and the form opens with the
    raw sentence as the title ("Open the form" pill to get back to it). If the model never answered (didn't load,
    timed out), the bubble says what went wrong in plain words first.
- **Action log** (`data/ActionLogRepository.kt`, no schema change; one new DAO update query): every parse writes a
  row: `inputText` (what the parser saw, with a clarify question attached), `modelOutputJson` =
  `{"outputs": [raw, raw retry], "errors": [...], "notes": [guard notes]}`, `parsedOk`, and `finalAction`, one entry
  per action joined with "; " and updated as the user answers: `pending:create_task`, `saved:create_task#12`,
  `undone:complete_task#12`, `cancelled:delete_task#4`, `editing:create_task`,
  `saved-in-form:create_task`, `stale:update_task#15`, `missing:…`, `answered:query`, `clarify`, `fallback`,
  `abandoned` (Chat closed mid-parse), `stopped:background`, `failed:snooze_task#15 (time passed)`. The log keeps the
  last 1,000 rows and nothing older than 180 days (pruned on each write).
  Question chips don't call the model and aren't logged.
- **Home:** with the model (or the fake) the bottom bar is a real field; Send opens Chat with the sentence, which is
  sent once (a SavedStateHandle flag stops a resend after process death). Chips: **What's due this week?** (answered
  in code, so it works without the model), **Add a bill** (the form with Bill/Bills/3-day lead), **Add a task**.
  "When did I last pay electricity?" stays hidden: the query filters can't answer from completions (v3 memory search).
- **Debug → AI:** the active model (name, size, path) and the one the engine has, model state, GPU note, load · first · last reply per backend, PSS, last token speeds, last raw
  output; **Load now** / **Unload** / **Force CPU** / **Use fake AI** (debug builds); **Test sentences** runs
  `assets/ai/smoke.jsonl` (15 cases copied from `wingman-dev/ai/testset.jsonl`: c02 c06 r03 r07 e01 b02 k01 k02 s01
  u01 x01 q01 a01 m01 t01, each with its own clock in Asia/Kolkata and task list) through the real model, scored by a
  simplified scorer (`ui/debug/SmokeTest.kt`: action count and types, then kind/category/due/time/recurrence,
  taskId, until, the changed fields with no extras, the filter; `$any` and alternatives honoured; asking or falling
  back where an action was expected is "safe"), with pass/safe/WRONG per sentence, the pass %, wrong count and
  average latency. The last 20 action-log rows are listed underneath.

- **Checked on the emulator** (API 37, x86_64, AVD RAM raised from 2 GB to 6 GB in `config.ini`; it's still 6 GB):
  - Import: a 1.2 GB dummy file → progress bar, then the mismatch warning (kept across rotation), **Discard**;
    **Cancel** mid-copy deleted the part file. The real E2B went in by the dev shortcut (below), shown as "not checked".
  - Two models: a dummy `gemma-4-E4B-it.litertlm` showed as "On the phone", **Use this one** switched, **Remove**
    (confirmed) fell back to E2B.
  - **GPU on the emulator works, slowly**: LiteRT picked WebGPU over gfxstream Vulkan (host Intel Arc), no OpenCL.
    First load 366–378 s (kernel compile; 113 s with a warm cache), but every GPU reply hit the 45 s limit → the
    GPU→CPU fallback kicked in as designed (closing the busy GPU engine took about 1.5 minutes), CPU load 3–8 s.
  - **CPU (real model, E2B):** a warm reply (system prompt prefilled ahead) took 5–6 s in Chat; the 15 test
    sentences averaged about 14 s each (two calls when a retry was needed). **14/15 passed, 0 wrong**; t01 ("paid the
    rent, and add buy groceries tomorrow") fell back to the form after the retry. PSS with the CPU engine loaded:
    **2,342 MB** (95–99 MB without).
  - Chat with the real model: "recharge my phone on the 20th every month" → the create card (Every month on the
    20th, Tue 20 Oct, 3 days before, 9 AM, Bills, Bill); Edit → the prefilled form → saved → "Saved from the form.";
    "remind me about the electricity bill on friday" → "Snooze “Electricity bill” until tomorrow 9 AM?" (it was
    Thursday); "bijli ka bill bhar diya" → "Mark “Electricity bill” done?"; "bill paid" → clarify; a model timeout →
    "Something went wrong on my side: the model took too long … Here's the form with what you said." and the form.
  - Test data touched by these checks was put back by hand (Electricity bill reopened, Pay rent's due moved back to
    5 Nov); the two extra completion rows they left stay in those tasks' history.
  - No crashes in logcat.

## M5 decisions (polish: motion, dark theme, splash, icon, states)

- **Colours** (`ui/theme/Palette.kt`, plain Kotlin): a light and a dark `Scheme` as ARGB numbers; `PaletteTest` checks
  every text/background pair is at least 4.5:1 in both. Dark: ground `#130C2C` (deep ink), cards `#1E1642`, text
  `#F3F0FF`, muted `#B9B0DE`, violet fills stay `#5B3FD9` (white text 6.8:1), violet as text or a line becomes
  `#A898FF`, sunny stays `#FFD23F` with ink text, overdue text `#FF8E80`, a darker red `#B3261E` behind white text on
  Delete. The names screens use (`Ink`, `Ground`, `Muted`, `Violet`…) are now `@Composable` getters reading
  `LocalWingmanColors`, so every screen follows the theme; new names: `CardSurface` (was hard-coded white), `Accent`
  (violet text/rings), `OnViolet`, `OnSunny`, `Danger`. The theme follows the system setting; system bar icons
  follow it too (`enableEdgeToEdge()` auto). The Material scheme is derived from ours (dialogs, pickers).
- **Widget dark:** Glance day/night `ColorProvider`s from the same palette, ring drawables have `drawable-night` twins.
- **Motion** (`ui/motion/`): tokens in `Motion.kt` (150 / 280 / 400 ms, emphasized decelerate/accelerate, standard,
  press / enter / list-placement springs); `pressScale()` (0.97 cards, 0.94 pills/rings) sharing the clickable's
  interaction source, ripple kept; `Haptics` (confirm on complete/save, reject on delete, tick on chips and send);
  `staggeredEntrance` (fade + 8 dp rise, 40 ms apart, only on a screen's first load, saved across navigation);
  `shimmer`. "Remove animations": Compose already scales its animations by the animator duration scale;
  `LocalReduceMotion` (observes `ANIMATOR_DURATION_SCALE`) also stops the shimmer, the typing dots, press scale and
  the complete hold delay. Pure rules (`MotionRules`, `dotBounce`) are unit tested.
- **Navigation:** shared-axis X (12% slide + fade) forward and back; Chat rises from the bottom (the input bar) and
  the screen under it dims to 40%. Predictive back works with these (checked mid-gesture on the emulator).
- **Complete:** tapping a ring fills it violet and draws the check (path trim), the title strikes through, and after
  450 ms the task is completed; the row then leaves (`animateItem` fade) and others slide up, or a recurring task
  re-sorts to its new place. If the completion is refused, the ring empties after 2.5 s. The ring's touch target is
  48 dp now (was 44).
- **Home** is a `LazyColumn` (Up next rows are separate items drawn as one card) so rows move with `animateItem()`.
  New: a status line in the briefing card ("2 things need you", the number slides when it changes; the same count as
  the widget), the headline and lines cross-fade, an empty state with the avatar when nothing is open, "Waking up
  Wingman…" (indeterminate bar) while the model loads and the stuck notice (`ModelStatus`, from `ModelManager.state`;
  the engine object is created lazily off the main thread). The header avatar springs in as the splash leaves.
- **Loading:** skeleton + shimmer for Home, the task list and an existing task's form, shown only if loading takes
  over 120 ms (so a fast load never flashes one); TalkBack reads one "Loading".
- **Empty / error states:** list "Nothing here yet" (avatar, Add a task), "All clear" card with the avatar, a deleted
  task "This one's gone" with Back, `InlineError` (message + Try again) component.
- **Snackbars:** one app-wide queue (`AppMessages`, a singleton provided as `LocalAppMessages`) shown by every screen's
  `WingmanSnackbarHost` (slides up + fades, ink by day / deep violet at night, sunny action, auto-dismiss honouring
  accessibility timeouts). Undo runs in `AppScope`, so it still works after the screen that posted it is gone.
  Undo now also covers: Remind me tonight, saving an edit ("Saved."), adding a task ("Added. I'll keep an eye
  on it."; not when the form came from a Chat card, which reports itself), Reopen ("It's back on your list.").
  Repository: `updateAndGet`, `revert(before, after)` (only if nothing changed the row since: `Task.revertTo`) and
  `deleteIfUntouched` (`Task.untouchedSinceAdded`), unit tested. Delete keeps its confirm dialog and says
  "Deleted “X”." (no Undo, as in M1).
- **Chat:** bouncing typing dots in a Wingman bubble; "Waking up Wingman…" with a bar while the model loads; the
  confirmation card springs in once; bubbles fade in. **Timeouts:** when the model never answered because it took too
  long (`failureKind` → TIMEOUT), Chat says "That took too long. Try again?" with **Try again** (resends the same
  message and clarify context, no second bubble) and **Open the form**, and no longer pops the form up by itself;
  stuck/background/other failures keep their M4 behaviour. A stuck engine also shows in Chat's intro.
- **Splash:** `androidx.core:core-splashscreen` 1.2.0 (latest stable). Launch theme `Theme.Wingman.Starting`: the
  head in its sunny ring (`drawable-nodpi/splash_icon.png`) on Ground, deep ink at night. Held with
  `setKeepOnScreenCondition` until Home's first data (`StartupGate`), capped at 1.2 s; exit: the head shrinks to 60%
  and the splash fades (400 ms, accelerate). No artificial delay. The full `wingman-avatar.png` isn't used: Android's
  splash only shows an icon.
- **Launcher icon:** adaptive (violet background, the head cropped to a circle with a sunny ring, 64 dp inside the
  66 dp safe zone), round icon, and a monochrome layer (ring + the head's ink lines) for themed icons. PNGs per density
  in `mipmap-*`, generated by `D:\wingman-dev\tools\icon\make_icons.py` (Pillow in the D: venv; previews in
  `tools\icon\preview\`). Violet beat sunny on the Pixel launcher (the face's lavender sits better on violet).
- **Notification small icon:** a hand-drawn vector of the winking head (outline, hair, wink, eye, smile). The traced
  head was a blob at 24 dp. Checked in the status bar.
- **Accessibility:** headings on screen and card titles, the ring says "Mark X done" / "Done", form rows say
  Expanded/Collapsed, chips have 48 dp touch targets, "See all" is 48 dp tall. At 200% font size rows put the date
  under the title, info rows stack the value under the label, pill rows wrap (`FlowRow`), pills grow instead of
  clipping, and the input bar grows.
- **Speed:** Home and list state are built on `Dispatchers.Default` (the model-file check, permission binder calls
  and sorting were on the main thread), WorkManager's first call moved off the main thread in `WingmanApp`, stable
  keys everywhere, press/shimmer/entrance animations read state in the draw/layer phase only. Cold start on the
  emulator (debug build, x86): about 3.1 s `TotalTime` with the splash held for data; check on the Pixel with the
  release build.
- **Build fix:** `app/build.gradle.kts` imports `java.util.Properties` (inside `android {}`, `java.` resolved to the
  Java extension and broke the build).

- **Review fixes (M5):**
  - *Stale edits:* saving the form goes through `TaskRepository.edit(id, expectedUpdatedAt) { … }`: one transaction,
    the draft applied to the *current* row (`Task.editedIfUnchanged`), refused if the row changed since the form
    loaded it (Done from a reminder, the widget, Chat). On a refusal the form keeps the user's edits on top of the
    latest row (`TaskForm.mergedOnto`, a three-way merge; the schedule and the lead time move as units) and says
    "This changed while it was open… check it and save again." Undo uses the before row from that transaction.
    Snooze and Reopen also return their before/after rows from one transaction (`snoozeChange`, `reopenChange`).
  - *Undo can't be cut off:* `AppMessages` is an app singleton (snackbar state survives rotation) and runs messages
    and Undo in `AppScope` (process-lived, main thread); `TaskRepository.notify` runs `NonCancellable`, so a
    committed write always reaches reminders and the widget. A refused Undo says "Couldn't undo, it changed since."
  - *Ring taps can't be lost:* the tap goes to `TaskCompleter.completeFromTap`, which marks the task pending at once
    (rows draw the filled ring from `TaskCompleter.pending`), waits for the 450 ms animation and completes in
    `AppScope`, so navigation, rotation or the row scrolling away can't drop it.
  - *Chat:* a new message switches off older "Try again" pills, and only the latest failure can be retried. Chat's
    completion Undo suspends in the app scope and reports a refusal.
  - *Splash:* marked ready straight away on a restored back stack or a notification/widget launch (Home may not be
    on top), instead of waiting for the 1.2 s cap.
  - Dark mode: the form's cursor and Settings' progress bars use the accent (≥ 3:1 on their track, tested).
  - Not fixed here: `EmbeddingIndexer.start()` (v3) still runs WorkManager and a disk check on the main thread at
    app start; it registers a lifecycle observer, so the call can't simply move off the main thread (reported for
    the v3 owner).

## On the phone (M5 check)

- Dark mode on and off (quick settings): every screen and the widget follow it.
- Cold start: the winking head on Ground, then Home with the avatar springing in.
- Tick a ring: fill, check, strikethrough, then the row slides away; Undo brings it back.
- Settings → Accessibility → Remove animations: everything still works, nothing loops.
- Long-press the home screen → Wallpaper & style → Themed icons: Wingman's icon turns into the line-art head.

## Phase C2 decisions (v2 and v4 in the UI)

- **Voice** (Chat, and Home's mic opens Chat already listening, `ChatRoute(voice = true)`, consumed once like the
  focus request): the mic sits next to Send (disabled without a model and while a message is being parsed). The
  first tap asks for `RECORD_AUDIO`; a refusal becomes a Wingman bubble ("I need the microphone to listen. Your voice
  stays on the phone…") with **Allow the microphone** (asks again while Android still lets it, else opens the app's
  settings). While recording, the input bar slides into a **voice bar**: cancel (X), a level meter from
  `VoiceRecorder.level` and "Listening… 0:04 / 0:30", and a violet **stop** button with a halo that breathes and
  grows with the voice (still with "Remove animations"). It stops by itself on a pause, after 8 s of nothing or at
  30 s (the recorder's rules). Then "Transcribing…" (spinner), then the transcript goes **into the input bar**
  (focused, cursor at the end, up to four lines) with "From voice, check it before sending." above it. It is **never
  sent by itself**: real Gemma audio tests showed near-misses ("pay" for "paid", "do" for "due", "card" for
  "curd"), and "pay"/"paid" flips a completion into a new task. When the user taps Send (after any edit) it goes
  through `ChatController.send(text, fromVoice = true)`, so the bubble says "from voice" with a mic; every hint,
  guard and confirmation card applies. Errors (`voiceFailure`, unit tested): nothing heard ("I didn't catch
  anything. Try again?") / a timeout → bubble with **Try again**; no audio in the model, backgrounded, stuck → the
  engine's message; anything else → plain words; every one also offers **Type instead**. Leaving the screen (ON_STOP) throws a recording away. The widget's "+" stays "+".
- **Share:** `ShareIntents.takeSharedMessage` in `MainActivity.handleIntent` → `LaunchRequest.ChatWithMessage` → a
  new Chat entry with the text sent (cards still ask before anything is saved). The morning brief's tap
  (`BriefIntents.isOpenHome`) pops back to Home; Gmail's re-consent notification opens Settings scrolled to Gmail
  (`SettingsRoute(section = "gmail")`, `BringIntoViewRequester`).
- **App lock:** `MainActivity` is a `FragmentActivity`. When `AppLock.locked`, a lock screen (avatar, "Wingman is
  locked", **Unlock**, the prompt's error under it) covers the app; the app stays composed underneath (so a relock
  after a minute in the background keeps the back stack) but is hidden from TalkBack, and launch requests (a shared
  text, a reminder tap) wait until it's unlocked. The prompt opens by itself once per lock on resume; after a cancel it
  waits for Unlock (a PIN prompt pauses and resumes the activity, so re-prompting on resume would loop). Recents
  follows `AppLock.enabled` (`applyRecentsPolicy`). Settings → App lock: turning it on or off asks for the
  fingerprint/PIN first; no screen lock → explained, with **Set up a screen lock**.
- **Settings** sections, in order: AI model, Morning brief (switch, time row with a clock-face picker, a warning with
  **Turn on notifications** when they're off), Backup & restore, App lock, Gmail, Developer. Rows: `SwitchRow` (the
  whole row toggles, one TalkBack node), `ValueRow`, `SettingsNote`.
- **Backup & restore** (`BackupViewModel`; writes and restores run in `AppScope`, so leaving Settings can't cut a
  restore off): **Export a backup** → passphrase twice with a strength hint (`passphraseStrength`, minimum 8, tested),
  "Include the AI log", or **Export without a passphrase** after a warning → the system's save picker
  (`wingman-backup-<date>.wgmx` / `.json`) → "Encrypting your backup…" → "Saved 23 tasks, locked with your
  passphrase." **Restore** → the file picker → locked? the passphrase dialog (a wrong one keeps it open with the
  message) → "Restore this backup? 23 tasks, saved Thu 8 Oct" with **Merge** (recommended) / **Replace everything**
  (second confirm) → "Added 3 tasks, 20 were already here." Every `BackupException` message is shown as is.
  Passphrases are char arrays wiped after use and never put in saved state (the text fields' strings can't be wiped;
  they're dropped when the dialog closes).
- **Gmail** (`GmailViewModel` over `GmailSyncController`, sign-in in `AppScope`): the privacy copy and the weekly
  sign-in note always; Connect Gmail / "Waiting for Google…" / "Connected as …" with the **Gmail sync** switch, "Last
  checked 5 min ago · found 2 new" (`gmailStatusLine`, tested), **Sync now** (spinner while syncing), **Sign out**
  (confirmed); the re-consent state with **Sign in again**; not-configured and error states with **Try again**.
- **Debug:** "Post morning brief now" (`MorningBriefWorker.runNow`).
- **"Wingman noticed" on Home** (v3/v4, `SuggestionRepository.observeNew()`): shown only when something is waiting,
  after the briefing, drawn as one card of lazy items (rows fade in and out, others slide). Each row: the source's icon
  tile (mail, SMS, bell, calendar), the title, "From Gmail · Airtel · Due Sun 18 Oct · ₹499" (`toNoticedRow`,
  tested), tap to show the source text, **Add** (`accept`, "Added. I'll remind you." + Undo → `undoAccept`) and a
  dismiss (✕, "Okay, I'll leave that one." + Undo → `undoDismiss`), both in `AppScope`. A count badge on the header.
  Expanded, a row also offers **Edit before adding**: the task form prefilled from `toTask` (`TaskEditRoute
  .suggestionId`, the task keeps source SUGGESTION and the snippet). Saving calls `markAdded`; **false** (Add was
  tapped meanwhile, or it was dismissed) deletes the form's copy with `deleteIfUntouched` and says "That one was
  already on your list."; true says "Added. I'll remind you." with Undo (`undoAccept`). Home's Up next rows show
  the place line too. A location permission change seen by the form (a grant, or a revoke found on resume) calls
  `GeofenceManager.onPermissionChanged()` (a forced re-sync through WorkManager).
- **Chat memory** (v3): `ChatController` takes a `MemoryHook` (`MemoryAnswerer` in the app). A history question
  ("when did I last pay electricity?") skips the model, gets the answerer's text (or "I can't find that in what
  you've ticked off so far…"), and is logged as `answered:memory`. It works without a model: a route message that's a
  history question is sent even when the model isn't imported. Home shows the chip "When did I last pay
  electricity?".
- **Settings → What Wingman notices** (v3): the privacy line; Notifications (switch, enabled once access is on;
  **Turn on access** / **App info** with the "Allow restricted settings" path; the app scope as two chips); SMS and
  Calendar switches that ask for the permission first, then scan once (`SuggestionScanWorker.runNow`); a refusal shows
  the restricted-settings explainer with **Open App info**; **Scan now**. Re-checked on resume.
- **Task form "Place" row** (v3 location reminders), after "Remind me": "None" / "Not set yet" / "At DMart · when I
  arrive". Expanded: a name, **Use my current location** ("Finding you…"; no fix, location off, only approximate and
  refused each say what to do), a coordinates field (`parseCoordinates`, red once you leave it or tap Save), radius
  chips 100 / 150 / 300 / 500 m, **When I arrive / When I leave**, **Remove place** (clears all five fields). A name
  without coordinates blocks Save. `TaskForm` carries the five fields plus the typed coordinates; `applyPlaceTo` puts
  them on the task after `toNewTask` or inside the `repository.edit` transaction; `mergedOnto` treats the place as one
  unit. A permission card under the row whenever a place is set and location isn't "all the time": NONE → Allow
  location, APPROXIMATE → Allow precise location, FOREGROUND → the "'Allow all the time'" explainer, then
  `BACKGROUND` on its own; once Android stops asking, the button opens App info. After a grant, `GeofenceManager
  .syncNow()`. Task list rows show "At DMart · when you arrive". Tests: `PlaceFormTest` (25).
- **Settings → AI model:** a third row "Search by meaning" (EmbeddingGemma 2): on the phone / not imported, Remove
  (confirmed: "goes back to matching titles"), "Switched off after a crash" with **Reset** (`resetCrashGuard`). The
  existing Import button takes the file (the importer recognises it).

## General chat (ordinary questions, `ai/chat`)

Chat also answers ordinary questions ("Explain SIP vs FD", "write a haiku", "15% of 2400"), not just task commands.
Chat replies are only shown: they never write to the DB, make cards or schedule anything.

- **Router** (`ai/chat/ChatRouter.kt`, plain Kotlin, no model call, `ChatRouterTest`: 46 task and 46 chat examples in
  English and Hinglish, plus edge cases). It picks TASK or CHAT for each message, checking in this order:
  1. a follow-up to a pending clarify question → TASK;
  2. plain arithmetic ("add 25 and 17", "what is 15% of 2400?") → CHAT, even though it uses a task verb;
  3. a task query (due, overdue, pending, upcoming, baaki, "when did I…", "what's on", "what do I have", "my tasks/list/
     bills") → TASK;
  4. anything the v4.1 resolver reads (`NumberWords.digitize` then `Resolver.resolve`: dates, past dates, a time,
     repeat rule, repeat start, a month phrase or lead time) → TASK. "Good morning/night" are taken out first, so a
     greeting isn't a time;
  5. a title overlap with an open task (`TaskMatcher.candidates`, the pipeline's R8 rule) → TASK;
  6. a task verb (remind, add, pay/paid, bill, done, snooze, move, postpone, reschedule, delete, cancel, expire, renew,
     mark, completed, recharge, to-do, ho gaya, bhar diya, kar diya, khatam, yaad dila…, "remember to", "don't let me
     forget", "book" used as a verb, not "a good book" or "books") → TASK, *unless* the message is a how/what/why
     question ("how do I cancel my Netflix subscription?", "explain how an electricity bill is calculated", "kaise",
     "kya hota hai") → CHAT. A date, a query word or a matching task still makes such a question TASK (steps 3–5 come
     first);
  7. a short errand of up to 7 words, not a question ("buy milk", "call the plumber", "doctor ke paas jana hai") → TASK;
  8. anything else → CHAT.
  If any task signal is there, the answer is TASK, because the task path is guarded by cards (a wrong TASK costs a
  tap; a wrong CHAT loses a reminder). Known mis-routes: "who was the 1st prime minister" and "tips for a morning
  walk" go to TASK (a date or time word). The escape hatches are the pills below and **Just chat**.
- **Engine** (`ModelManager.chat`, additive; `ai/chat/ChatEngine.kt` binds it, with a canned streamed reply under
  Debug → "Use fake AI"). One persistent multi-turn LiteRT-LM `Conversation` per chat session: a system prompt in
  Wingman's voice with today's date (`chatSystemPrompt`: offline, no internet or current info, honest when unsure,
  concise, light markdown, can't change tasks so suggest "remind me…", match English/Hinglish), the sampler
  `topK 64, topP 0.95, temperature 0.7`, thinking off, `maxOutputToken = 512`.
  - **Streaming** uses the callback form of `sendMessageAsync`. The llm thread blocks on `onDone`/`onError`, so
    chat stays serialized with parsing on the one thread under the one lock. Cancelling a Flow wouldn't stop native
    generation, so it isn't used. **Stop** cancels the reply's coroutine, which calls `cancelProcess()` through
    `GuardedCall`; the text so far stays, with "Stopped." under it.
  - The same rules as task parsing: foreground only (going to the background stops a reply, keeping what came,
    "I stopped when you left the app."), stuck detection (20 s after `cancelProcess()`), and the 500-character input
    cap. The first token must come within 45 s on the GPU or 120 s on the CPU (else "That took too long. Try
    again?" with Try again). The whole reply is capped at 150 s on the GPU or 300 s on the CPU; at the cap it stops
    and keeps the text ("I ran out of time there…"). A GPU failure or timeout before the first token moves the run
    to the CPU, as for tasks.
  - **One conversation at a time:** a chat message closes the parser's prewarmed conversation, and a parse or a voice
    clip closes the chat one. The chat conversation is reused while its `conversationId` and turn count match the
    request. Otherwise (a task message in between, a stopped or failed reply, a trim, New chat, a new screen) it is
    rebuilt from the system prompt plus the history as `initialMessages`, which costs a re-prefill. A load for chat
    doesn't prewarm the parser.
  - The task parser is unchanged: a fresh greedy conversation per call, and its prewarm after each parse.
- **History budget** (`ChatSession`, in memory with the ViewModel; nothing new on disk). The estimate is about 4
  characters a token plus 8 per turn, or LiteRT-LM's `tokenCount` after the last reply if that's higher. The
  budget is 4,096 − 512 (reply) − 256 (margin) = 3,328 tokens. Over it, the conversation restarts from the system
  prompt and the last 4 turns (fewer if they still don't fit), and a quiet "Older messages trimmed" line shows.
  **New chat** (the + in the top bar) clears the screen and the history and frees the conversation.
- **UI** (`ui/chat`): chat replies are Wingman bubbles. The typing dots show first, then the bubble streams in and
  the list follows it while you're at the bottom. Send becomes a violet **Stop** while a chat reply is on its way.
  Long-press a reply for **Copy** (plain text, markdown removed). The light markdown parser (`Markdown.kt`, pure,
  `MarkdownTest`) handles bold, italics, `code`, code blocks (also an unclosed one mid-stream), bullet and numbered
  lists (one level of nesting), and headings as bold lines; stray `*`, snake_case and an unclosed `**` stay as
  written. The top bar has a **Just chat** toggle (off by default; on sends every message to chat). A clarify
  question from the task pipeline gets an **Ask as a question instead** pill (it sends that message to chat and
  drops the question). A finished chat reply gets a **Make it a task** pill (it sends the user's message through the
  parser, which ends in the usual card).
- **Voice:** a transcript in the input bar is routed the same way when it's sent.
- **Action log:** one row per chat message with `inputText = ""`, no outputs or errors, `finalAction = "chat"`, and
  `parsedOk` true only when the reply finished. No message text and no model text is stored.
- **Home:** the placeholder was already "Ask Wingman anything…". With the model there's a new chip, **Explain SIP vs
  FD**, which opens Chat and gets routed to chat.
- **Not checked on a device yet:** the streaming speed, GPU vs CPU first-token times, Stop latency, and
  whether `getTokenCount()` reports the whole conversation (the budget falls back to the character estimate if not).

## v2 core (backend; the UI is wired separately)

Voice input, share-sheet capture, morning brief, encrypted backup and the app lock, as backend APIs. No existing
screen was changed; the **UI integration checklist** at the end of this section lists what the screens need.

### Voice input (`voice/`)
- **`VoiceRecorder`** (singleton): `suspend record(maxMs = 30_000): VoiceClip`, `stop()`, `level: StateFlow<Float>`
  (0..1, for a meter), `recording`, `elapsedMs`, `hasPermission()`. AudioRecord, `VOICE_RECOGNITION` source, mono
  PCM16 at **16 kHz**; if that won't open, **48 kHz then 44.1 kHz** with a windowed-sinc `Resampler` to 16 kHz at
  the end. Stops by itself (`SpeechDetector`, an RMS VAD on 20 ms frames with an adaptive noise floor) after
  **1.5 s of quiet once ≥ 300 ms of speech was heard**, after **8 s with no speech**, or at **30 s**; `stop()` keeps
  what was said; cancelling the caller discards it. A Stop tapped up to 2 s *before* `record()` gets going is kept
  (`StopLatch`): that call returns an empty STOPPED clip without opening the mic; an older tap is ignored. The clip is a complete WAV (`WavWriter`, 44-byte header).
  Foreground only (no microphone FGS; Android gives background apps silence anyway). Errors:
  `MicPermissionException`, `VoiceRecordException` (busy mic, …), messages fit to show.
- **`VoiceParser`**: two steps, sturdier with a 2B model than JSON straight from audio. `suspend transcribe(wav):
  String` asks Gemma "Transcribe exactly what is said…" (Hinglish in Latin letters, so the text pipeline's hints
  match), then `cleanTranscript` drops labels, quotes, fences and no-speech remarks and caps at 500 characters.
  The UI then **sends the transcript as an ordinary chat message** (all v4 hints, guards, validation and cards
  apply unchanged).
  - **Silence never reaches the model.** On a silent clip E2B answered "Okay, I'm ready." and E4B invented "buy
    milk" (laptop check, `wingman-dev/ai/README.md` → Voice check). `transcribe` refuses a clip whose peak is under
    500/32767 or whose RMS is under 100 (`isSilent`) with `NoSpeechException`, and `cleanTranscript` also drops
    assistant-style replies ("Okay, I'm ready", "I'm listening", "Please provide the audio", "None", `NO_SPEECH`).
  - **Prompt:** "…Write numbers, dates and times in digits, like 5th, 12th, 6 pm. … If no words are spoken, reply
    exactly: NO_SPEECH" (the model never replies empty; "the fifth" isn't read by the v4 date grammar).
  - `cleanTranscript` turns "6 p.m." / "7:30 A.M." into "6 pm" / "7:30 am", only right after a digit (so initials
    like "A. Mehta" stay).
  - **Voice model:** voice uses whichever model is active. E2B is the better voice model (laptop: 2.6 s vs 5.6 s
    per clip, 2.0 vs 3.5 GB peak, transcripts as good or better) and is the default. Forcing E2B for voice while E4B
    is the text model isn't done: it would mean unloading E4B, loading E2B for the clip, then reloading E4B for the
    parse, which costs more time and memory than it saves. Settings could say "Voice works best with E2B".
  - Near-words are acoustic ("due" heard as "do", "paid" as "pay"), and "pay" for "paid" turns a completion into a
    new task, so the UI may prefer to put the transcript in the input bar for a quick look before sending. `parse(wav, context)` does both steps. Throws `NoSpeechException` ("I didn't catch anything…"),
  `AudioUnsupportedException`, or the usual `AiUnavailableException` kinds (timeout, backgrounded, stuck).
- **Engine:** `ModelManager.generateAudio(prompt, wav)` (additive) on the same llm thread and lock, with the same
  per-backend timeouts, `GuardedCall` cancel, background stop and stuck detection as text. The engine is now
  created with `audioBackend = Backend.CPU()` when `ModelInfo.from(path).inputModalities().audio` says the file has
  an audio encoder (E2B and E4B do; if ModelInfo can't be read it's assumed). The encoder loads on demand, so text
  replies don't pay for it. A clip uses a fresh conversation (the prewarmed parser one is closed first, one
  conversation at a time) and the parser's is prewarmed again right after, since the transcript goes there next.
  On the GPU only a *timeout* moves a clip to the CPU (a native error may be about the audio). `EngineStats.audio`
  says whether the loaded engine has audio. `AudioEngine` (new interface, `ai/AudioContract.kt`) is bound to
  `ChatAudioEngine`: the model, or in debug builds with "Use fake AI" a canned transcript after 0.8 s, so the voice
  UI can be checked on an emulator without the model or a mic.
- Not checked on the device with the real model (host RAM; see Verification). Unit tests cover the WAV writer,
  resampler, VAD, transcript cleaning and the two-step flow with fakes.

### Share sheet (`share/`)
- **`ShareActivity`**: exported, `ACTION_SEND` + `text/plain`, `Theme.Translucent.NoTitleBar`, no UI,
  `noHistory`, `excludeFromRecents`. Reads only `EXTRA_TEXT` and `EXTRA_SUBJECT` (`getCharSequenceExtra`, styled
  text is fine), cleans them (`sharedMessage`: subject in front unless the text contains it, control and invisible
  format characters stripped (bidi overrides, zero-width spaces; the emoji joiner kept), whitespace collapsed,
  capped at 500 characters on a word boundary with "…"), then starts MainActivity and finishes.
- **Redirection guard:** nothing from the incoming intent is forwarded (no extras, URIs, `EXTRA_INTENT` or
  `EXTRA_STREAM`). The text waits in the in-process `ShareInbox`; MainActivity gets a fresh explicit intent
  (`ACTION_SHARED_TEXT`, no extras) and takes the inbox once (`ShareIntents.takeSharedMessage`). Another app
  firing that action at the exported MainActivity gets nothing; a Recents replay is ignored.

### Morning brief
- **`domain/MorningBrief.kt`** (pure): `morningBrief(openTasks, now, zone)` → title "Morning! 3 things today" and
  body "Pay rent (2 days late), Curd expires, Call the plumber at 6 PM." (overdue + due today in priority order,
  a snooze counts at its snooze time, "Call Sam (was 7:30 AM)" for earlier today, at most 4 named then "and N
  more", titles cut at 40 characters). Nothing today: "Morning! All clear today" / "Nothing due today. Tomorrow:
  Water bill at 10 AM." or "…Enjoy it, I've got your back." The greeting follows the hour (Morning / Afternoon /
  Evening). `nextBriefAt` picks the alarm time (below).
- **`BriefSettings`** (SharedPreferences `morning-brief`, the `AiSettings` pattern): `enabled` (**off by
  default**), `time` (**08:00**), `setEnabled`, `setTime`; each re-arms or cancels the alarm. Turning it on (or
  moving the time) after today's time starts tomorrow, no instant brief, and that is *stored* (today recorded as
  handled, `briefHandledDayOnChange`), so a later catch-up re-arm (app start, boot, sweep) can't post it anyway.
- **Alarm:** one **non-wakeup exact** alarm (`setExact(RTC)`, like the widget's), chosen over WorkManager periodic
  timing. Awake, it fires on time; in Doze it fires the moment the phone wakes (when the brief is worth reading),
  and it never wakes the phone for a low-importance notification. `MorningBriefReceiver` enqueues
  `MorningBriefWorker` (Hilt, expedited, unique `morning-brief`, KEEP), which posts once per day and arms the next.
  The alarm carries the time it was set for, and the day recorded (`lastPostedOn`, committed synchronously, also
  when notifications are blocked, so a re-arm can't loop) is that **scheduled** day (`briefDelivery`): a 22:00 brief
  that Doze held until 07:00 doesn't use up the next evening's. More than **12 hours late** it's dropped. Re-armed on boot, time
  and zone changes (`RescheduleReceiver`), by the daily reminder sweep and at every app start. **Catch-up:** if
  today's brief time passed less than 3 hours ago and it didn't go out (phone off, force-stop), it goes out now.
- **Notification:** channel `brief` "Morning brief", **IMPORTANCE_LOW**, no sound, no vibration, silent, its own
  tag (outside the reminders' group), the avatar as large icon. Tapping opens MainActivity with
  `BriefIntents.ACTION_OPEN_HOME` (see the checklist: MainActivity must map it to Home).

### Encrypted backup (`backup/`)
- **`BackupManager`** (singleton, IO, one operation at a time, `progress: StateFlow<BackupStep?>`):
  `export(uri, passphrase?, includeActionLog = false)`, `isEncrypted(uri)`, `load(uri, passphrase?)` →
  `LoadedBackup` (reads, decrypts and checks everything; `info` has counts and date for a confirm dialog),
  `apply(backup, MERGE | REPLACE)`, and `restore(uri, passphrase?, mode)` = load + apply. `suggestedFileName`
  ("wingman-backup-2026-10-08.wgmx" / ".json"), `MIME_ENCRYPTED` / `MIME_PLAIN`. Writes with mode `"wt"`, falling
  back to `"w"` for providers that refuse it (CreateDocument's file is new and empty anyway).
- **Format:** JSON (`BackupFormat`, its own stable shape, not the Room entities): `format: "wingman-backup"`,
  `schemaVersion` 1, `appVersion`, `appVersionCode`, `databaseVersion`, `exportedAt`, `tasks`, `completions` and
  optionally `actionLog`. Unknown fields are ignored (later minor additions); a newer `schemaVersion` is refused.
  Every row is checked (known enums, importance 1–3, a valid repeat rule with a due date, unique ids, history
  pointing at a task in the file); one bad row and nothing is restored.
- **Encryption** (`BackupCrypto`, `javax.crypto` only, so it's the same in unit tests): PBKDF2WithHmacSHA256,
  **600,000** iterations, 16-byte salt → AES-256-GCM, 12-byte IV, 128-bit tag. File: `"WGMX" | version 1 |
  iterations u32 BE | salt | iv | ciphertext+tag`, the 37-byte header as AAD. Passphrase at least 8 characters.
  GCM can't tell a wrong passphrase from a changed file: both say "That passphrase doesn't open this backup."
  Cut-short files, bad versions and absurd iteration counts are "damaged"; a newer version asks to update.
- **Restore** (`TaskRepository.restore`, one transaction; plan in `data/DataSnapshot.kt`, pure): **merge** skips a
  task already here by **createdAt + title** (trimmed), with its history, and duplicates inside the file; new ids
  are assigned and history follows. **Replace** deletes all tasks (history cascades) and inserts the backup with
  its ids; the action log is replaced only if the backup has one. Because replace reuses ids for other tasks, shown
  reminders and remembered catch-up times are cleared first (`TaskStateReset`, bound to the reminder scheduler), so
  an old notification's Done can't act on a new task. For the same reason the replace transaction unlinks every
  suggestion from its task (`suggestions.taskId` has no foreign key; the suggestion keeps its status).
- **Reading a file:** the first 64 bytes must look like a backup (the `WGMX` magic, or `{` after an optional BOM and
  whitespace) before the rest is read, so a video picked by mistake is refused at once ("That file isn't a Wingman
  backup."); a file is never read past **8 MB** ("far too big"), and an out-of-memory while reading becomes the
  same plain error. Either way restored tasks get
  `lastRemindedAt = now` (old misses aren't all caught up a minute later), then one `TaskChange.All` re-arms every
  reminder and redraws the widget. Plain JSON exports are readable by anything; that's the user's choice.

### App lock (`security/AppLock`)
- **`AppLock`** (singleton, prefs `app-lock`): `enabled` (**off by default**), `locked`, `availability()`
  (`AVAILABLE` / `NO_SCREEN_LOCK` / `UNAVAILABLE`), `enrollIntent()`, `setEnabled(value)` (refused without a screen
  lock), `suspend authenticate(activity: FragmentActivity): AuthResult` (BiometricPrompt, **BIOMETRIC_STRONG or
  DEVICE_CREDENTIAL**, title "Unlock Wingman", no negative button), `applyRecentsPolicy(activity)`.
- Locked at a cold start when on, and again after **more than 1 minute in the background**
  (`ProcessLifecycleOwner`; `shouldRelock` is unit tested). If the phone's screen lock is later removed, the app
  unlocks rather than locking the user out (removing it needs that PIN anyway).
- **Notifications and the widget stay readable while locked** (user decision: reminders are the point). With the
  lock on, the Recents thumbnail is blank on Android 13+ (`setRecentsScreenshotEnabled(false)`); Android 12 shows
  it.
- New dependencies (approved, research versions): `androidx.biometric:biometric` **1.1.0**,
  `androidx.fragment:fragment-ktx` **1.9.1**.

### Debug hooks (debug builds only, `app/src/debug/`)
- `DebugReceiver`, exported but guarded by `android.permission.DUMP` (the shell has it, apps can't):
  `adb shell am broadcast -n com.wingman.app/com.wingman.app.debugtools.DebugReceiver -a com.wingman.app.debug.<X>`
  with X = `BRIEF_NOW` (post a brief now), `BRIEF_ALARM` (the alarm's path, respects on/off and "sent today"),
  `BRIEF_SET --ez enabled true --es time 08:00`, `BRIEF_STATUS` (logs, tag `WingmanDebug`).
- `DebugEntryPoint` (Hilt) gives instrumented tests the real singletons. Tests:
  `app/src/androidTest/.../backup/BackupInstrumentedTest` (in-memory Room; one read-only export of the real data) and
  `.../voice/VoiceInstrumentedTest` (recorder; the real-model transcription is opt-in with `-e realModel true`).
  Run with `am instrument -w -e class <class> com.wingman.app.test/androidx.test.runner.AndroidJUnitRunner`
  after `adb install -r` of both APKs; the recorder tests need `pm grant com.wingman.app android.permission.RECORD_AUDIO`.

### UI integration checklist (for the polish agent)
1. **MainActivity → `FragmentActivity`:** `class MainActivity : androidx.fragment.app.FragmentActivity()` (it extends
   ComponentActivity, so `setContent`, `enableEdgeToEdge` and the splash keep working). Inject `AppLock`.
2. **Lock gate:** in `setContent`, `val locked by appLock.locked.collectAsState()`; when locked show a lock screen
   (avatar, "Wingman is locked", **Unlock** button) instead of `WingmanNavHost`, and call
   `lifecycleScope.launch { appLock.authenticate(this@MainActivity) }` on Unlock and once automatically when the
   lock screen first appears (in `onResume`-ish timing, the prompt needs a started activity). Use the activity's
   `lifecycleScope`, not a ViewModel's: a rotation cancels the call (and the prompt), and the recreated lock screen
   simply prompts again. `AuthResult.Failed`
   → show its message under the button. Keep `launchRequest` pending while locked (the NavHost handles it after
   unlock, so a shared text or a notification tap still lands). Call `appLock.applyRecentsPolicy(this)` in
   `onCreate` and whenever `appLock.enabled` changes.
3. **New `LaunchRequest`s** (Routes.kt) and `handleIntent` (MainActivity):
   - `data class ChatWithMessage(val message: String)`: `ShareIntents.takeSharedMessage(intent)?.let {
     launchRequest.value = LaunchRequest.ChatWithMessage(it.message) }`; the NavHost navigates to
     `ChatRoute(message = it.message)` (sent at once like Home's input; every action is still confirmed by a card).
     If Chat is on top, navigate to a new Chat entry anyway (or hand it to the top entry's send).
   - `data object OpenHome`: `BriefIntents.isOpenHome(intent)` → `navController.popBackStack(HomeRoute,
     inclusive = false)` (or navigate to Home if it isn't on the stack).
4. **Voice (Chat and Home mic button):** request `RECORD_AUDIO` with `rememberLauncherForActivityResult(
   RequestPermission())` on the first tap (`VoiceRecorder.hasPermission()`); explain and open app settings if
   denied for good. While recording: a level meter from `VoiceRecorder.level`, elapsed time, a Stop button
   (`stop()`), cancel by leaving. Then "Listening…" → `VoiceParser.transcribe(clip.wav)` (show "Got it, thinking…"),
   then send the transcript through `ChatController.send` with the user bubble marked **"(from voice)"**. Map
   errors: `NoSpeechException` / `clip.heardSpeech == false` on a `NO_SPEECH` stop → "I didn't catch anything…";
   `AudioUnsupportedException` → its message; `MicPermissionException` → the permission card; others as Chat's
   existing model errors. Disable the mic while the model isn't imported (same as the input bar), and while a
   message is being parsed. The transcript is capped at 500 characters already.
5. **Settings → Morning brief:** a switch (`BriefSettings.enabled` / `setEnabled`) and a time row
   (`BriefSettings.time` / `setTime`, a TimePicker dialog); copy e.g. "A quiet note each morning with what's on
   today." If notifications are off, show the existing notifications card.
6. **Settings → Backup:** **Export backup** → dialog: passphrase twice (min 8, show
   `BackupException.WeakPassphrase` text), "Include the AI log" checkbox, or **Export without a passphrase** (warn
   it's readable) → `CreateDocument(MIME_ENCRYPTED | MIME_PLAIN)` with `suggestedFileName(...)` →
   `BackupManager.export(uri, pass, includeLog)`; show `progress` ("Encrypting…") and the result ("Saved 23 tasks.").
   **Restore backup** → `OpenDocument(arrayOf("application/octet-stream", "application/json", "*/*"))` →
   `isEncrypted(uri)` ? passphrase dialog : null → `load(uri, pass)` → dialog with `info` ("23 tasks, saved
   8 Oct") and **Merge** (recommended) / **Replace everything** (second confirm: "This deletes your current tasks.")
   → `apply(loaded, mode)` → "Added 3 tasks, 20 were already here." Show every `BackupException.message` as is;
   on `WrongPassphrase` keep the dialog open. Clear passphrase CharArrays after use.
7. **Settings → App lock:** a switch; turning on: `availability()` (`NO_SCREEN_LOCK` → explain + `enrollIntent()`),
   then `authenticate(activity)` and only on `Success` `setEnabled(true)`; turning off: `authenticate` then
   `setEnabled(false)`. Copy: "Ask for your fingerprint or PIN when opening Wingman. Reminders and the widget still
   show." 
8. **Debug screen (optional):** show `EngineStats.audio` ("Voice: on/off"), a "Post morning brief now" button
   (`MorningBriefWorker.runNow(context)`), and a "Record and transcribe" test.

### v2 backend follow-ups (review items B2–B8, B21)
- **B2/B3/B4 (voice):** the audit found the silence check, the prompt lines and the a.m./p.m. clean-up already
  in. The no-speech filter now also drops "I am listening", "Okay, I'm ready to transcribe", "…ready when you
  are", a bare "Ready", "(Please) share/upload the audio file/clip", "No words were spoken" and "There was no
  speech in the recording" (whole reply only, so "Ready the car for the trip" still goes through). E2B for voice
  while E4B parses text: not done, for the reason given under Voice model above (an unload/reload per clip).
- **B5 (brief):** the day skipped by switching on (or moving the time) after today's time is now stored on its
  own (`skipped_on`, `BriefSettings.skippedOn()`), not as `last_posted_on`, and every change replaces it.
  `nextBriefAt` / `briefDelivery` take it as `skippedOn` (default null). So: switched on at 08:30 for 08:00 → no
  brief until tomorrow, even after a catch-up re-arm; then moved to 10:00 at 09:30 → today's brief goes out at
  10:00 (before, the stored "posted today" ate it). A brief that really went out today is still never sent twice.
- **B6 (restore read):** the peek-then-read with the 8 MB cap moved to pure `backup/BackupRead.kt`
  (`readBackupBytes`, unit tested with counting and endless streams). An out-of-memory while decrypting or
  parsing (after the read) is now `TooLarge` too, instead of escaping as an `Error`.
- **B7:** `RestorePlan.unlinkSuggestions` (replace only) drives the unlink, which now runs *before* the delete in
  the same transaction, so no suggestion points at a deleted task at any moment (safe even if a foreign key is
  added to `suggestions.taskId` later).
- **B8:** `StopLatch` was wired in already; its methods are now `@Synchronized` (a tap between `begin`'s check
  and its reset could be lost).
- **B21:** already in (`source = "MANUAL"` + `sourceDetail = "SUGGESTION"`, restore prefers a known
  `sourceDetail`; files without it read as before), covered by `BackupLocationTest`.

## v3 (backend; no photo features; the UI is wired separately)

**Schema: DB version 3** (auto-migration 2→3, `app/schemas/.../3.json`; commit it).
- `tasks` gains five nullable columns: `locationLabel`, `lat`, `lng`, `radiusMeters` and `locationTrigger`
  (ARRIVE / LEAVE). The spec's `trigger` was renamed because it's an SQL keyword.
- New tables:
  - `suggestions`: id, source (NOTIFICATION / SMS / CALENDAR / GMAIL), unique `sourceKey`, title, kind, category,
    dueAt, allDay, amount, snippet (≤ 200 chars), createdAt, status (NEW / ADDED / DISMISSED), taskId. Two
    additions: `fingerprint` (cross-source dedupe) and `origin` (the app name, SMS sender or calendar name).
  - `embeddings`: taskId (PK, FK cascade), model tag, textHash, dim, vector BLOB of little-endian float32, updatedAt.
- `MigrationTest` has 1→2, 2→3 and 1→3 tests. They check that rows are kept, the new columns are null, the unique
  sourceKey holds, and the embedding cascade works.
  - Run them with `assembleDebugAndroidTest`, `adb install -r` both APKs, then `am instrument` as in M2:
    **OK (3 tests)**.
  - The emulator's real `wingman.db` migrated with all tasks intact. A pre-migration copy is in
    `D:\wingman-dev\tmp\v3\db-backup\`.
- `TaskSource.SUGGESTION` is new: a task added from the inbox. It's stored by name, so there's no schema change.
- **Backup:** the backup format (v2 core's `backup/BackupFormat.kt`) got minimal additive changes.
  - `BackupTask` has the five location fields, optional, so older files still read.
  - Coordinates are validated (lat −90..90, lng −180..180, radius > 0, a known trigger).
  - Tested in `BackupLocationTest`.
  - Suggestions and embeddings are **not** backed up: suggestions are transient, and the index is rebuilt.
  - An older app restoring a newer file skips the location fields, but rejects `source = SUGGESTION` as unknown.

**Suggestions inbox ("Wingman noticed")**, shared with v4 Gmail.
- `data/SuggestionRepository` is the only writer.
  - `offer(source, sourceKey, candidate, text, origin)` refuses an item in these cases:
    - the key was seen before (any status, so a dismissed one stays dismissed);
    - the same fingerprint (the title's words plus the local due day) appeared in the last 45 days;
    - an open task with the same title is due the same day;
    - it was due before today.
  - Other calls:
    - `observeNew()` / `observeNewCount()`;
    - `accept(id)`: claims the NEW row, then `TaskRepository.add(Suggestion.toTask())`, so every M1/M2/M3 hook,
      the geofences and the index run. A double tap gives one task; a failed save goes back to NEW.
    - `undoAccept(id, taskId)`: uses `deleteIfUntouched`;
    - `markAdded(id, taskId)`: for the form path;
    - `dismiss` / `undoDismiss`;
    - `prune()`: NEW items whose day has passed go, and history older than 120 days goes.
  - Nothing creates a task without the user's Add.
- **What the Add makes:**
  - The title, kind, category and due date (all-day items at 09:00).
  - The default lead time for the kind, and normal importance.
  - Notes: "Amount: ₹499" plus "Noticed in an SMS from AX-AIRTEL: <snippet>".
  - `source = SUGGESTION` and `sourceText = snippet`.
- **Extraction:** `domain/suggest/SuggestionExtractor` (pure, deterministic). 55 test methods cover about 250
  realistic Indian messages.
  - It handles bills, credit-card statements, recharge and plan expiry, subscriptions, EMIs, insurance, document
    expiry, appointments and "Reminder:" lines.
  - Precision over recall:
    - Dates count only when **anchored** to a due keyword ("due on", "pay by", "expires on", "valid till",
      "scheduled for"…). A full stop breaks the link, so a statement date or a transaction date is never taken.
    - Rejected outright: OTP / verification code / passcode, promotions (offer, cashback, % off, pre-approved,
      convert to EMI…), past transactions (debited, credited, paid, received, successful), deliveries, and
      auto-renew notices.
  - A date without a year is this year, unless that's more than 60 days back; then it's next year.
  - **Senders:** `isBusinessSender()` accepts DLT headers ("AX-AIRTEL", "JD-JIOINF-S"), bare upper-case headers and
    3–6-digit short codes. A personal number (or a non-allowlisted app) only gives the strongest bill patterns: a
    brand or an amount, plus an anchored date. Appointments and reminders from a friend's number never count.
  - Title conventions: "Pay Airtel bill", "Pay electricity bill", "Pay HDFC credit card bill" (amount = total due),
    "Pay Bajaj Finance EMI" (an auto-debit notice gets the same title, so the two dedupe), "Pay LIC premium",
    "Renew car insurance", "Recharge Jio", "Renew Netflix", "Renew PUC certificate", "Appointment with Dr. X".
  - Known misses (by design): no appointment word ("Booking confirmed! Dr. Mehta, 14 Oct"), weekday-only dates ("due
    on Monday"), day.month without a year ("18.10"), and any bill reminder that also says "offer" or "cashback".
- **Notification listener** (`suggest/WingmanNotificationListener`, `exported=false`, bound with
  `BIND_NOTIFICATION_LISTENER_SERVICE`):
  - It's off until notification access is granted (`NotificationAccess.isGranted` / `settingsIntent`).
  - Scope (`SuggestSettings.notificationScope`):
    - **DEFAULT_APPS**: about 60 Indian bank, card, wallet, telecom, DTH, utility and insurance packages
      (`SourceApps.DEFAULT`).
    - **ALL_EXCEPT_MESSAGING**: every app except chat, email and social apps (`SourceApps.MESSAGING` plus
      `ApplicationInfo.CATEGORY_SOCIAL`). Apps outside the default list are treated as untrusted senders.
  - Never read: Wingman's own, ongoing, group summaries, message/email/call/social/progress categories, and
    MessagingStyle notifications.
  - Notifications redacted as "Sensitive notification content hidden" (Android 15+ OTP redaction) are skipped.
  - Dedupe key: `n:<package>:<title words>:<due day>`, so the daily re-nudges of one bill give one suggestion.
- **SMS:** READ_SMS and RECEIVE_SMS in the manifest; the UI asks at runtime (`SuggestPermissions.SMS`).
  - `SmsReceiver` (exported, `BROADCAST_SMS`) joins multipart messages.
  - `SmsScanner.scanRecent(days = 30)` reads the inbox provider. `scanSinceLast()` covers the days since the last
    scan, plus a day of overlap.
  - **Dedupe key:** `sms:<sender>:<date_sent>:<body hash>`, not the provider `_id`. The `_id` doesn't exist yet when
    SMS_RECEIVED arrives (the default SMS app writes the row). On the emulator the receiver and the later inbox scan
    produced the same key.
  - **Sideloaded APK:** SMS and notification access are *restricted settings* (Android 13+). The request shows
    "Restricted setting" until the user goes to App info (`SuggestPermissions.appDetailsIntent`) → ⋮ → **Allow
    restricted settings** (PIN), then asks again. `adb install` / `pm grant` aren't affected.
  - **Android 17** withholds SMS it thinks hold an OTP for 3 hours. That's irrelevant here, since OTPs are ignored.
- **Calendar** (`suggest/CalendarScanner`, READ_CALENDAR) reads `CalendarContract.Instances` for the next 14 days
  (visible calendars).
  - `CalendarSuggestions` makes kind TASK with a category from keywords (health, documents, bills, work, else
    personal). All-day events are due at 09:00 local on their UTC date.
  - Skipped:
    - empty titles, cancelled or declined events, and events that already started;
    - **repeating events** (stand-ups, classes; the calendar app already reminds you);
    - holiday and birthday calendars (by owner account or name);
    - all-day events longer than a day.
  - Key: `cal:<eventId>:<begin>`. NEW calendar suggestions whose instance has gone or moved are dropped on the next
    scan.
- **Scheduling:** `SuggestionScanWorker` runs daily (`suggestion-scan`, KEEP) and once on each app start when SMS or
  calendar access is granted. Each source runs only with its permission and switch (`SuggestSettings`), then prunes.
  `SuggestionScanWorker.runNow(context)` is for right after a grant.

**EmbeddingGemma 2 semantic search and memory**
- **Model file:** `ModelFiles.EMBEDDING` (`embeddinggemma-2-text-270m.litertlm`, 164,626,432 bytes, sha256
  `2d079ee2…286fb`) is registered with the importer as a third importable file (`ModelFiles.IMPORTABLE`). It's never
  in `KNOWN`, and never the active chat model. Install and remove release the embedding engine, not the chat one.
  `guessModel()` maps "…embedding…" names.
- `ai/embed/EmbeddingManager` follows ModelManager's safety patterns:
  - lazy, **CPU backend** (the model card says no float16, which the GPU path uses), one dedicated thread, a mutex,
    and a non-cancellable load;
  - released 60 s after the last use, with per-call time limits. A native call that never returns abandons the
    engine (`EmbeddingState.Off`). A failed load isn't retried until a restart or a re-import.
  - Crash guard: the trial pid sits in prefs during native work. A later `REASON_CRASH(_NATIVE)` for that pid
    switches embeddings off (`resetCrashGuard()`).
  - `EmbeddingOptions(normalize = true, outputSize = 256)`, then cut to 256 and L2-normalised again in Kotlin.
- **Prompt scheme** (the LiteRT-LM docs version, for documents and queries alike, trimmed first):
  - documents: `task: search result | text: <title>. <Category>. <notes>`;
  - queries: `task: search query | text: <query>`.
  - The model tag `embeddinggemma-2-text-270m/litert-docs-v1/256` is stored with each vector; a change re-embeds
    everything.
- **Indexing** (`EmbeddingIndexer`, a `TaskChangeListener`):
  - Every task is indexed, done ones too, for memory answers. Only rows whose text hash changed are re-embedded.
    Deletes cascade.
  - A task change, or the app coming to the foreground, asks for a debounced (4 s, KEEP) `EmbeddingIndexWorker`. A
    daily periodic job needs charging.
  - The worker does nothing unless the app is in the foreground or the phone is charging, and nothing without the
    model.
  - Registering the observer is the only main-thread work. The file check, the WorkManager calls and the listener
    hop to IO.
- `SemanticSearch.search(query, k, minScore = 0.80)`: cosine similarity in Kotlin (`rankByCosine`, pure, tested).
  - Measured on the emulator with the real model: load 0.66–0.85 s, 13 tasks indexed in about 1.8 s.
  - EmbeddingGemma's cosines are high for any two short texts. Unrelated tasks scored 0.69–0.79; the right ones
    0.87–0.90 ("bijli ka bill" → Electricity bill 0.874, "passport" → Renew passport 0.884, "phone recharge" →
    Recharge phone 0.897). Hence the 0.80 floor.
- **Memory answers** (`domain/memory`, pure, tested; `ai/embed/MemoryAnswerer`):
  - `MemoryQuestion.parse` recognises history questions:
    - "when did I last pay electricity?", "when was the last time I…", "when did I pay X last", "when was X last
      paid", "last time I…", "how long since I last…";
    - Hinglish: "bijli ka bill last kab bhara", "aakhri baar rent kab diya".
    - It's strict: "remind me … the last day of the month" and "bill kab bharna hai" are not history questions.
  - Matching: semantic hits ≥ 0.80. Among hits within 0.02 of the best, one with history wins. Otherwise
    `MemoryMatch` matches distinctive title words (plural/prefix, a few Hinglish synonyms such as bijli →
    electricity).
  - `MemoryAnswer` reads the completions: "You last paid Electricity bill on Thu 8 Oct (it was due Sat 10 Oct).",
    "You last paid rent on …", "That's 2 times on record.", "I don't have a record of you finishing X yet.", "I
    couldn't find anything like "gym" in your history."
  - A title starting with the answer's verb drops it ("Pay rent" + "paid" → "paid rent").

**Location reminders (geofencing)**
- `play-services-location` 21.4.0 (approved). Play-services `Task`s are awaited with a small local helper, so
  there's no coroutines-play-services dependency.
- `location/GeofenceManager` is a `TaskChangeListener`. It syncs on its own IO scope, so writes and Undo don't
  wait.
  - Room is the source of truth. `selectFences` picks open tasks with a full place, **at most 100**, nearest
    effective due first (a snooze counts), then undated ones, newest first. The radius is clamped to 100–5,000 m.
  - `planFenceSync` adds new or changed fences and removes the rest. Registered signatures live in prefs.
  - One explicit, **FLAG_MUTABLE** PendingIntent goes to `GeofenceBroadcastReceiver` (per the research's bug note).
  - ARRIVE = ENTER, LEAVE = EXIT, responsiveness 60 s. **No initial trigger:** adding a fence while you're already
    there doesn't fire at once.
  - `reRegisterAll()` runs on every app start (force-stop and reboot drop fences silently) and from
    `GeofenceRescheduleReceiver`: BOOT_COMPLETED, MY_PACKAGE_REPLACED, and PROVIDERS_CHANGED when location comes
    back on. A GEOFENCE_NOT_AVAILABLE error clears the registered set.
  - Without fine + background location nothing is registered (`LocationHelper.canGeofence`).
- **Firing:** `LocationReminderHandler` applies `shouldNotifyFence`: the task is open, has that trigger, isn't
  snoozed into the future, and hasn't fired in the last 30 minutes (GPS jitter).
  - Then `ReminderNotifier.showLocation()` posts "You're at DMart" / "Buy milk. Tick it off while you're there."
    (or "Leaving Home?") on the urgent channel. It has M2's Done / Snooze 1h / Tomorrow 9 AM buttons and uses the
    same tag and id, so the buttons clear it.
  - Then `markReminded`.
- **UI helpers** (`LocationHelper`):
  - `permissionState()`: NONE / APPROXIMATE / FOREGROUND / BACKGROUND, and the two-step arrays `FOREGROUND` (fine
    and coarse together) and `BACKGROUND` (alone, after step 1).
  - `backgroundOptionLabel()` and `locationEnabled()`.
  - `currentLocation()`: `getCurrentLocation`, high accuracy, 15 s, a fix up to 60 s old.
  - `parseCoordinates("12.97, 77.59")` takes decimal pairs, N/S/E/W forms, Maps `@lat,lng` links and `geo:` URIs.
  - No maps, no network.

**Checked on the emulator** (API 37, Google Play image):
- **SMS** (`adb emu sms send`):
  - "Your Airtel bill of Rs 499 is due on 18-Oct-2026" from 5551234 → one suggestion: "Pay Airtel bill",
    BILL/BILLS, ₹499, 18 Oct 09:00 IST.
  - An OTP from AXAIRTEL, "see you tomorrow at 5 for the doctor appointment" from a number, and an HDFC debit alert
    → nothing.
  - The 30-day inbox scan afterwards gave SEEN_BEFORE (same key).
- **Accept / dismiss:**
  - Accept → task 16, with its M2 alarm at 15 Oct 09:00 (3 days before). A second accept → null.
  - Dismiss stayed dismissed through a rescan.
- **Calendar** (a local calendar and events made with `adb shell content insert`):
  - A dentist appointment became TASK/HEALTH and an all-day "Passport renewal" became DOCUMENTS at 09:00 IST.
  - A daily stand-up (14 instances), a cancelled event and a 3-day trip were skipped.
- **Notification listener** (`cmd notification allow_listener`; `cmd notification post` as the shell, with the scope
  set to "all apps"):
  - The BESCOM bill notification → "Pay electricity bill" ₹1,240 due 20 Oct. A repost → SEEN_BEFORE.
  - A "50% off… offer valid till" promo and an OTP notification → nothing.
- **Geofence:**
  - `geotask` registered `task:17`; `currentLocation()` returned the fix.
  - `adb emu geo fix` stopped updating after the first fix on this image. Mock test providers (shell
    `appops set com.android.shell android:mock_location allow`, then `cmd location providers
    set-test-provider-location gps|network`) worked: moving into the 150 m circle fired ENTER within seconds →
    "You're at DMart" with Done / Snooze 1h / Tomorrow 9 AM (`D:\wingman-dev\screenshots\v3-location-reminder*.png`).
  - **Done** from the shade completed the task, cleared the notification, and the fence was removed.
  - A LEAVE task: moving out of the circle → "Leaving Home?" (`v3-location-leave.png`).
  - `adb install -r` → MY_PACKAGE_REPLACED → "Re-registering geofences", 1 registered. A cold boot logged the
    BOOT_COMPLETED re-registration.
- **Cleanup afterwards:**
  - The test tasks (16–18), the suggestions and the local "v3test" calendar were deleted.
  - The mock providers and the shell's mock-location appop were reset.
  - Notification-listener access was disallowed, and SMS, calendar and location were revoked, so the permission flows
    can be tried from scratch.
  - The embedding model stays in `files/models/` for the UI work.
- **Embeddings:** the real model was pushed with `run-as` (sha matches). It indexed 13 tasks; the searches and
  memory answers are quoted above.
  - "when did I last pay airtel?" fell below 0.80 semantically and was answered by the title fallback ("You last paid
    Airtel bill on Thu 8 Oct (it was due Sun 18 Oct).").
  - The gym question → "couldn't find".
- No crashes in logcat.
- **Debug hook** (debug builds only, DUMP-guarded): `debugtools/V3DebugReceiver`, commands listed in its KDoc. Quote
  multi-word args for the remote shell (`--es arg "'Buy milk'"`).
  ```
  adb shell am broadcast -n com.wingman.app/com.wingman.app.debugtools.V3DebugReceiver -a com.wingman.app.debug.V3 --es cmd suggestions
  ```

**v3 review fixes** (these supersede the matching points above):
- **Listener:**
  - Package visibility (API 30+) hides other apps from `getApplicationInfo`. The category and the app's name now come
    from the ApplicationInfo the system puts in each notification's extras (`android.appInfo`).
  - "Is it social" is only checked in all-apps mode.
  - Everything past the cheap checks runs off the binder thread.
  - Filter types: `alerting|silent` (bank nudges are often silent), not `conversations`.
- **Undated suggestions** ("LIC premium due"):
  - NEW ones are pruned 14 days after they were first seen.
  - Their fingerprint dedupe only looks back 14 days.
  - An undated notification is keyed by the day it was posted, so next month's nudge comes through.
- **Fingerprint:** with an amount it's kind + due day + amount ("BILL|2026-10-18|499"), so the SMS ("Pay bill") and
  the app ("Pay Airtel bill") give one suggestion. The extractor also takes a sender or app hint for the brand.
- **Calendar:** NEW suggestions of moved or deleted instances are forgotten *before* offering, so a same-day move
  isn't blocked by its old row.
- **`markAdded(id, taskId)` now returns Boolean:** it claims the row only if it's still NEW. False means Add was
  tapped meanwhile, so the form made a second task.
- **Start-up scan:** at most every 6 hours per source (`shouldScanOnStart`), since receiver, geofence and alarm cold
  starts are frequent. The daily worker is unchanged.
- **Index:**
  - A text the engine refuses is stored as a skip (its hash, `dim = 0`, no vector) and the run goes on. It isn't
    retried until the text changes, and search ignores it.
  - If every text in a batch fails, the run stops (engine trouble) and a later run retries.
  - Texts are cut to 480 characters at a word boundary (token-safe for 256 tokens).
  - A task deleted mid-run (foreign-key error) is skipped.
  - Requests use APPEND_OR_REPLACE, but nothing is added when a run is already waiting to start.
- **Geofences:**
  - Cold start forces a re-add only when the PendingIntent sentinel is gone (reboot, force-stop), otherwise a plain
    sync.
  - Boot and package replaced → `GeofenceSyncWorker` (forced), not inside the receiver.
  - A forced sync always removes by PendingIntent, so strays prefs don't know about go too.
  - Failures and TOO_MANY → the worker retries, forced, with backoff, 5 attempts.
  - Location coming back on: a runtime PROVIDERS_CHANGED receiver while the process lives (manifest receivers don't
    get it on API 26+), plus a plain sync on every return to the foreground.
  - The daily reminder sweep forces a re-add.
  - `onPermissionChanged()` is for the UI after a grant.
  - Whether a change matters is decided under the lock, and a delete always syncs (an Undo right after an add can't
    leave a fence).
- **Location reminder buttons:**
  - **Done / Next visit / Tomorrow 9 AM.** "Next visit" just clears it; the fence fires next time. There's no "Snooze
    1h": an hour later you're rarely still there.
  - An undated snoozed task now gets one alarm at its snooze time (`reminderPlan`), and `getOpenDated` includes
    undated snoozed tasks, so "Tomorrow 9 AM" ends.
  - An elapsed snooze no longer sorts a fence first (`fenceDue`).
  - A location ping is recorded in prefs (the 30-minute cooldown) and **doesn't** set `lastRemindedAt`, so it can't
    cancel a due-time reminder. `markReminded` only runs to end an elapsed snooze.
- **Backup:** a SUGGESTION task is exported as `source = MANUAL` plus `sourceDetail = SUGGESTION`. Older apps read it
  as manual, instead of rejecting the file; this app restores the detail.
- The debug receiver is capped at 9 s (the broadcast limit).

**v3 backend follow-ups (B9–B22, after the review fixes above)**
- The pure decisions now live in `domain/` and are unit tested:
  - `fenceChangeMatters` (a delete always syncs; a saved task syncs if it has a place or had a fence),
  - `forceFenceSyncOnStart` (force only when the PendingIntent sentinel is gone **and** prefs list registered fences;
    otherwise a plain sync adds what's missing, so alarm/receiver cold starts don't re-add every fence),
  - `locationPingEndsSnooze` (a ping writes nothing unless it ends an elapsed snooze),
  - `batchFailedEntirely` (index: only a whole failed batch of two or more stops the run).
- `SuggestionRepository` takes a small `InboxTasks` interface (the `@Inject` constructor still takes
  `TaskRepository`), so the inbox is tested against an in-memory DAO (`SuggestionRepositoryTest`). Its logging can't
  fail an offer. `pruneCutoffs` / `dedupeSince` hold the 14-day undated and 45-day dated windows.
- Calendar: `SuggestionIngest.syncCalendar(events, from, to)` forgets moved or deleted NEW instances, then offers;
  `CalendarScanner` calls it.
- Start-up scan: a source switched off in Settings no longer counts as due (it never records a scan, so every start
  queued a run). A failed SMS inbox read doesn't advance `lastSmsScanAt`.
- Debug receiver: 8 s cap; `scan`, `geosync` and `index` only enqueue their workers (results under the tags
  `Suggestions`, `Geofences`, `Embedding`). `scan` now covers SMS since the last scan, not a fixed 30 days.

### v3 UI integration checklist (for the UI integrator)

1. **"Wingman noticed" on Home** (the mockup's hidden section). Collect `SuggestionRepository.observeNew()`.
   - Each card shows `title`, the due label (`dueLabel(dueAt, allDay, now, zone)`), `amount` if set, an `origin`
     line ("From AX-AIRTEL", "From Airtel Thanks", "From your calendar") and the `snippet` (expandable).
   - Buttons:
     - **Add**: `accept(id)`, then a snackbar "Added. I'll remind you." with Undo → `undoAccept(id, taskId)`.
     - **Edit**: open the form prefilled from `suggestion.toTask(now)`; on save, call `markAdded(id, taskId)`. If it
       returns **false** (Add was tapped meanwhile, or the item was dismissed), delete the form's task with
       `TaskRepository.deleteIfUntouched(taskId)` and say "That one was already on your list."
     - **Dismiss**: `dismiss(id)`, Undo → `undoDismiss(id)`.
   - A badge or count: `observeNewCount()`. Inject the repository into `HomeViewModel` (it's a `@Singleton`).
2. **Settings → "Wingman noticed" sources:**
   - **Notifications:** show `NotificationAccess.isGranted(context)` (re-check on resume). "Turn on" opens
     `NotificationAccess.settingsIntent(context)`. A switch for `SuggestSettings.setNotificationsOn`, and a choice of
     `NotificationScope` ("Banks, bills and wallets" / "All apps except chats").
   - **SMS:** `SuggestPermissions.smsGranted`. Request `SuggestPermissions.SMS` with RequestMultiplePermissions. If
     it's refused without a dialog (restricted setting), explain "Android blocks this for apps installed from a
     file. Open App info, tap ⋮, Allow restricted settings, then try again." with a button to
     `SuggestPermissions.appDetailsIntent`. After a grant: `SuggestionScanWorker.runNow(context)`. Switch:
     `setSmsOn`.
   - **Calendar:** request `SuggestPermissions.CALENDAR`; after a grant, `runNow`. Switch: `setCalendarOn`.
   - The same restricted-settings explainer applies to notification access on a sideloaded APK.
3. **Location reminder in the task form:**
   - A "Remind me at a place" row: label, **Use my current location** (`LocationHelper.currentLocation()`, showing
     "Finding you…"; null → "Couldn't get a fix. Try again near a window, or type coordinates.") or typed coordinates
     (`parseCoordinates`; invalid → inline error), radius (default `DEFAULT_RADIUS_METERS` = 150, minimum 100) and
     **When I arrive / When I leave** (`LocationTrigger`).
   - Save into the Task's five fields. `TaskForm` and its encode/decode need these fields. `withDraft` keeps them via
     `copy`, but the form must copy them in and out, and "Remove place" clears all five.
   - **Permission flow:** `LocationHelper.permissionState()`. NONE / APPROXIMATE → request `LocationHelper.FOREGROUND`.
     FOREGROUND → an explainer ("To remind you when you get there, Android needs location set to
     '${backgroundOptionLabel()}'."), then request `LocationHelper.BACKGROUND` on its own. After a grant (or a
     revoke), call `GeofenceManager.onPermissionChanged()`. A sync also runs on every return to the foreground.
   - Without BACKGROUND, show on the task: "Location reminders are paused until location is allowed all the time."
   - The edit screen could show "At DMart · when you arrive".
4. **Chat memory hook** (ChatController, not edited by v3). Inject `MemoryAnswerer` into `ChatViewModel` and pass
   it to `ChatController`. In `send(text)`, before the parser:
   ```kotlin
   if (memory.isHistoryQuestion(message)) {
       append(User bubble); scope.launch { val answer = memory.answer(message); append(Wingman bubble(answer ?: fallback)) }
       return
   }
   ```
   - It needs no LLM, and works without any model (title fallback).
   - Optionally log it in `action_log` with `finalAction = "answered:memory"`.
   - Home's hidden chip "When did I last pay electricity?" can now be shown and sent the same way.
5. **Settings → AI models:** list `ModelFiles.EMBEDDING` as a third row, "Search by meaning (EmbeddingGemma 2 ·
   157 MB)": "On the phone" / "Not imported". `isPresent`, `ModelImporter.remove(EMBEDDING)` and the existing import
   button work; the importer recognises the file by size and hash. Show `EmbeddingManager.state` (Off → "Switched off
   after a crash" with a Reset button, `resetCrashGuard()`). Never offer "Use this one" for it.
6. **Debug screen** (optional): a "v3" block with the counts, a "Scan now" button (`SuggestionScanWorker.runNow`),
   "Index now" (`EmbeddingIndexer.indexNow()`) and "Re-register geofences" (`GeofenceManager.reRegisterAll()`), or
   keep using `V3DebugReceiver` from adb.

**Extractor fixes B23–B29 (2026-10-15).** B23, B24, B26 and B28 were already in the code from the WIP commit (year
window, past-tense anchors, `NOT_TIME`, no 2-digit year after ". ", 24/7, kind + day + amount fingerprint). The audit
found these gaps, now fixed in `domain/suggest`:
- **B25** `Filters.CONDITIONAL` also strips "avoid …" (without "to"), "in case of …", "if/unless … bounce(s) /
  dishonoured / returned" and "failing which / otherwise / else …". So "Pay by 05 Nov failing which the EMI may
  bounce" is no longer rejected as a bounced payment.
- **B27 negative amounts:** "Total due: -Rs 500" and "Rs -500" mean nothing is due. A hyphen used as a separator
  isn't a minus ("Amt Due-Rs 1,234", "Amount Due :- Rs 1,234"); `DUE_BEFORE` now also accepts ":-" before the amount.
- **B27 credit wording:** "Rs 500 (credit)" counts as a credit. "Rs 5,000 credit card…" and "credit limit" no longer do.
- **B27 credit balance:** "credit balance" with no due amount → Reject (`Amounts.saysCreditBalance`, checked in
  `payment()`). It doesn't count after "available"/"avl", and a positive amount due still wins.
- **B29** "OTP/PIN is confidential …" is also a safety footer. A footer is kept for the OTP check only when it holds a
  code next to the word ("OTP 482913", "share 482913", "482913 is …"). A helpline number in the footer ("call 1860 267
  6161") no longer makes a bill reminder an OTP.
- New tests: `SuggestionExtractorFixesTest` (14 methods, exact text → date/amount/reject per item, including the four
  required B24 phrases and an SMS-vs-app fingerprint check). No existing test expectation changed, and
  `SuggestionKeysTest` still holds: it covers `candidateKey`, not `fingerprint`.

## v4 Gmail sync (backend; the UI is wired separately)

Package `sync/gmail/`. Setup for the user: `docs/GMAIL_SETUP.md` (Cloud project, Testing mode, two Android OAuth
clients with the release and debug SHA-1s, the 7-day re-consent).

- **Network:** `INTERNET` is declared (the manifest comment says it's Gmail-only); WorkManager adds
  `ACCESS_NETWORK_STATE`. Three layers keep the rest of the app offline:
  - `res/xml/network_security_config.xml`: no cleartext anywhere, and `base-config` has an **empty
    `<trust-anchors/>`**, so a TLS connection to any host except `gmail.googleapis.com` (the only `domain-config`)
    fails its certificate check. That's stronger than "cleartext off": the platform can't allowlist hosts, but this
    does in practice. The OAuth hosts aren't listed: sign-in, tokens and revoking run inside Play services (its own
    process, over IPC), and the only URL Wingman builds is `GmailClient.BASE`. Checked on the emulator: example.com
    fails with "Trust anchor for certification path not found", gmail.googleapis.com connects.
  - `NetworkPolicy` (code): every request goes through `requireAllowed` (HTTPS, port 443, exact host match, no
    user info) before `openConnection`; redirects aren't followed. `NetworkPolicyTest` checks it, and that the XML
    lists the same hosts.
  - `NoNetworkOutsideGmailTest` scans `src/main/java` and fails on `HttpURLConnection`, `URLConnection`, `URL(`,
    `openConnection(`, `OkHttp`, `Socket(`, `Retrofit`, `ktor`, `WebView`… outside `sync/gmail/`.
- **Auth** (`GmailAuth`, play-services-auth **22.0.0**, latest stable): `Identity.getAuthorizationClient(context)
  .authorize(AuthorizationRequest(scopes = [gmail.readonly], account = the stored email if any))`. No Credential
  Manager, no client ID in the app. Outcomes: `Granted(token)`, `NeedsUser(PendingIntent)` (the UI launches it),
  `Failed(AuthFailure)`: status 10 DEVELOPER_ERROR → NOT_CONFIGURED (no matching Android OAuth client), 16/12501 →
  CANCELLED, 7/15 → NETWORK, unticked Gmail box (granular consent) → SCOPE_DENIED. The email comes from
  `users/me/profile` (AuthorizationResult doesn't carry it). A small `Task.await()` helper instead of
  kotlinx-coroutines-play-services. **Tokens are never stored**; only the email, the last-sync time, the switch and a
  count summary are in SharedPreferences `gmail-sync`.
- **Re-consent:** the worker calls `authorize` silently each run. A resolution (or a 401 that survives one fresh
  token) → `needsReconsent = true`, one quiet notification on a new low-importance channel `gmail` ("Gmail needs
  you to sign in again"; tap opens MainActivity with action `com.wingman.app.action.OPEN_GMAIL_SETTINGS`), and the
  periodic run no-ops until the user signs in again. Signing in again with the same account keeps the watermark;
  another account starts a fresh 30-day catch-up.
- **Client** (`GmailClient`, HttpURLConnection, connect 10 s / read 20 s, responses capped at 6 MB):
  `messages.list` with `q = "after:<epochSeconds> -category:promotions -category:social"`, `maxResults = 50`, paging
  up to **200 per run** (newest first); `messages.get?format=full`; `getProfile`. Retries 429, 500/502/503/504 and
  `rateLimitExceeded`/`userRateLimitExceeded` 403s, and IO errors, 3 times with 1/2/4 s (+ jitter) backoff,
  honouring Retry-After up to 30 s. A 401 clears the token and re-authorizes once. 404 on get = skipped. JSON via
  kotlinx.serialization (`ignoreUnknownKeys`).
- **Body text** (`EmailParser`, `HtmlText`): base64url (padding optional, standard alphabet tolerated), the first
  text/plain part (skipping attachments, parts without inline data, forwarded `message/rfc822`) in its declared
  charset (base64 capped at 1 MB per part); only when the plain part is missing or under 80 characters ("view in
  browser" stubs) is the HTML part decoded, cut to 256 KB and stripped by `HtmlText.stripTags`, a **single linear
  scan** (no regex over markup: 1 MB of `<!--<!--…`, `<<<<…` or unclosed `<script>` takes milliseconds, tested
  under 1 s), stripped to
  text (blocks and rows → lines, cells → spaces, scripts/styles/comments dropped, entities decoded after tags).
  Received time = `internalDate`, else the Date header.
- **Extraction** (`EmailRules.kt`; pure, so it lives here rather than `domain/` to keep the package self-contained):
  - Skipped outright: SPAM/TRASH/DRAFT/CHAT/Promotions/Social/Forums labels, sent mail not in the inbox, OTP or
    "verify"/"confirm your email" (subject, or OTP in the snippet), security/sign-in/password alerts,
    newsletters (subject words, or a List-Unsubscribe/List-Id mailer from an unknown sender), and subjects the v3
    filters call a receipt, promotion or delivery.
  - The rest goes to v3's `SuggestionExtractor` as **subject + the useful body lines**: footer/legal/unsubscribe/app
    store/"never share your OTP" lines, promotional lines and payment-history lines ("Last payment received…") are
    dropped first (each of those would make the extractor reject the whole email); table separators and "Due Dt" /
    "Pymt" are normalised; the first 3 KB in order, then only lines with a due/expiry cue, 4 KB in all. Gmail's
    snippet stands in when there's no body (it's often a marketing preheader otherwise).
  - **Sender-domain hints** (`SenderHints`, ~55 Indian billers, banks, insurers, telcos, utilities, Policybazaar,
    Practo…; exact domain or subdomain) make the sender *trusted* (like a DLT SMS header) and prefix the brand when
    the email doesn't name it ("Tata Power: …" turns "Pay bill" into "Pay electricity bill"). Unknown senders,
    personal Gmail included, only get the extractor's strongest bill pattern (an amount or a known provider, and an
    anchored due date). Precision over recall.
  - Offered with `SuggestionRepository.offer(GMAIL, "gmail:<messageId>", …)`; the card text is "subject · snippet"
    (the repository cuts it to 200 characters), origin = the hint's brand, else the sender's name or domain.
- **Catch-up** (`SyncWindow`, `SyncCursor` in prefs): the **watermark is Gmail's newest `internalDate` read**
  (server time, so a wrong phone clock can't skip mail); `after:` = watermark − 10 minutes, never more than 30 days
  back; first run = the last 30 days; a watermark more than a day ahead of the phone starts over (minutes of skew are
  trusted). The cursor moves only for a complete read (list read, no message failed, not stopped); a message that
  failed to load keeps it so it's retried (keys dedupe the rest). **Backfill:** a run reads at most 200 messages,
  newest first. When there were more, the unread older range becomes a `before:` backfill (one range at most;
  `oldest read second + 1`, so same-second mail is read again, not lost), and each later run spends what's left of
  its 200 after new mail on it, newest first, until it's empty or falls off the 30-day floor. A malformed message
  (JSON that won't parse) is skipped and counted, not retried. **Three failed loads in a row abort the run**
  (offline, Gmail down) and the worker retries later. "Last checked" in Settings is the phone time of the last
  complete run.
- **Worker** (`GmailSyncWorker`, Hilt): unique periodic `gmail-sync`, 24 h, **charging + unmetered network**,
  exponential backoff from 30 min; unique one-time `gmail-sync-now` (expedited, falls back to normal work when out
  of quota, any connected network, KEEP so a double tap doesn't stack). Does nothing unless signed in, switched on
  and consent is current; one run at a time (process mutex). IO failures retry up to 3 attempts. Summary in prefs:
  time, status (OK/PARTIAL/FAILED/NEEDS_SIGN_IN), added, read, errors, a short content-free reason; logcat
  `GmailSync` gets counts only, never subjects or senders. `WingmanApp` calls `reconcileSchedule()` at start
  (the controller is a `dagger.Lazy`, built off the main thread); no change to `RescheduleReceiver` (WorkManager
  persists periodic work across reboots).
- **Debug** (debug builds): `adb shell am broadcast -n com.wingman.app/com.wingman.app.debugtools.GmailDebugReceiver
  -a com.wingman.app.debug.GMAIL --es cmd <state|sign_in|sync_now|enable|disable|sign_out|fake_signed_in|fake_sync|net_check>`,
  logged under `WingmanDebug` with account addresses masked (`s…@gmail.com`). `fake_signed_in` stores a made-up account and runs the real worker, which has to
  end in NeedsReconsent + the notification (the 7-day expiry path); `sign_out` clears it. `fake_sync` runs the real loop on three built-in emails (Airtel bill, HDFC OTP, LIC
  premium, due 10 days out) into the real inbox; `net_check` probes example.com and gmail.googleapis.com with raw
  connections (debug source set only) to show the network security config on its own blocks other hosts.

### UI integration checklist (v4)

1. **Settings → "Gmail" section** (inject `GmailSyncController`, collect `state`):
   - Copy, always shown: "Wingman can read your Gmail (read-only) to spot bills, renewals and appointments. It
     looks at new mail outside Promotions and Social, skips OTPs, receipts and newsletters, and only ever suggests,
     so nothing's added until you say so. Your mail stays on this phone; the only thing that goes out is the request
     to Gmail itself." Add a line for Testing mode: "Google asks you to sign in again about once a week."
   - `NotConfigured(reason)`: show `reason` and "Setup steps are in docs/GMAIL_SETUP.md", with **Try again**
     (= `signIn()`).
   - `SignedOut`: **Connect Gmail**. `SigningIn`: disabled button + "Waiting for Google…".
   - Sign-in plumbing: `val launcher = rememberLauncherForActivityResult(StartIntentSenderForResult()) { r ->
     scope.launch { controller.onAuthResult(r.data) } }`; on tap `scope.launch { controller.signIn()?.let(launcher::launch) }`
     (null means it finished without a screen or failed; `state` says which).
   - `SignedIn(email, enabled, lastSync, lastResult, syncing)`: the email; a **Gmail sync** switch (`setEnabled`);
     "Last checked <DueLabel-style time>" from `lastSync`, and from `lastResult`: "Found N new" / its `error` text
     for PARTIAL/FAILED; **Sync now** (`syncNow()`, show a spinner while `syncing`); "Daily while charging on Wi-Fi";
     **Sign out** (confirm: "Stop reading Gmail and remove Wingman's access?", then `signOut()`).
   - `NeedsReconsent(email)`: "Google wants you to sign in again to keep Gmail sync going." + **Sign in again**
     (`signIn()`, same launcher).
   - `Error(message)`: the message + **Try again**.
2. **MainActivity:** an intent with action `GmailNotifier.ACTION_OPEN_GMAIL_SETTINGS` (from the re-consent
   notification) opens Settings scrolled to the Gmail section.
3. **"Wingman noticed" cards** already list every NEW suggestion (v3); Gmail ones have `source == GMAIL`: show a mail
   icon or "From Gmail · <origin>", the snippet (subject · preview), title, due and amount, with **Add**
   (`SuggestionRepository.accept`, Undo → `undoAccept`) and **Dismiss** (`dismiss`, Undo → `undoDismiss`), as for SMS.
4. Debug screen (optional): the `state` and `lastResult` line, and buttons for `syncNow()`.

## On the phone (v3 check)

- **Restricted settings first** (sideloaded APK): Settings → Apps → Wingman → ⋮ → **Allow restricted settings**
  (confirm with the PIN). Then grant SMS and notification access from Wingman's Settings.
- **SMS:** after granting, open the app. Within a minute "Wingman noticed" lists bills from the last 30 days of SMS
  (Airtel/Jio, electricity, credit card, EMI, LIC…).
  - OTPs, offers and debit/credit alerts must not appear.
  - Tap **Add** on one: it shows up in the task list with its reminder.
- **Notifications:** with access on, a bill notification from a bank, wallet or telecom app (e.g. a CRED or Airtel
  reminder) should appear in the inbox once, even if the app re-posts it daily.
- **Calendar:** a one-off event in the next two weeks (not a repeating one, not a holiday) appears as a suggestion.
- **Search by meaning:**
  - Copy `embeddinggemma-2-text-270m.litertlm` (165 MB) to the phone, then Settings → Import a model → pick it. It
    should say "checksum matches".
  - Keep the app open for a few seconds: indexing runs in the foreground or while charging.
  - Complete the electricity bill once, then ask Chat "when did I last pay electricity?".
- **Location:**
  - Add a task with "Remind me at a place" → Use my current location → When I leave, and allow location "all the
    time".
  - Walk 200 m away: the reminder should arrive within about 2–6 minutes (Wi-Fi on helps).
  - Reboot: it still works, since fences are re-added on boot.

## On the phone (v4 Gmail check)

- Do `docs/GMAIL_SETUP.md` first (both Android clients). Then Settings → Gmail → Connect Gmail → account →
  "Google hasn't verified this app" → Continue → tick Read your email → Continue.
- It should say Connected with your address, then "Found N new" within a minute; new Gmail cards appear in
  "Wingman noticed". Check a few: right title, date and amount, no OTP/receipt/newsletter cards.
- Leave the phone charging on Wi-Fi overnight: "Last checked" moves on.
- About 7 days later: the "Gmail needs you to sign in again" notification; Sign in again; it carries on.
- Sign out: the section goes back to Connect Gmail, and Wingman disappears from
  https://myaccount.google.com/connections.

## On the phone (M4 check)

- **Import:** download `gemma-4-E2B-it.litertlm` (or E4B) to the phone, Settings → **Import a model** → pick it.
  It takes a minute or two; "checksum matches the release" should show. Delete the copy in Downloads afterwards.
- **Dev shortcut** (no file picker, debug build only, so `run-as` works):
  ```
  adb push gemma-4-E2B-it.litertlm /data/local/tmp/
  adb shell "run-as com.wingman.app sh -c 'mkdir -p files/models && cp /data/local/tmp/gemma-4-E2B-it.litertlm files/models/'"
  adb shell rm /data/local/tmp/gemma-4-E2B-it.litertlm
  ```
  (Same for `gemma-4-E4B-it.litertlm`.) A model copied this way shows as "not checked".
- Settings → Debug → **Load now**, then **Run test sentences**: note the backend, load time, first and last reply on
  GPU and CPU, memory and the pass %. Try **Force CPU** on and off to get both backends' numbers.
- Chat: try a bill, a recurring task, "paid the rent", "remind me about X on Friday", "what's due this week?".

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

## On the phone (M2 check)

- On first open, Home shows the notifications card: **Turn on** → Allow. The card disappears.
- Settings → Debug → **Test reminder in 1 minute**, lock the phone and wait: the reminder lights the screen
  with Done / Snooze 1h / Tomorrow 9 AM. Try each from the shade (the app doesn't open). Tap the
  notification body to open the task.
- Restart the phone and open Debug: "Next reminders" is unchanged, and they still fire.
- If the phone ever shows the exact-alarms card (it shouldn't on Android 13+), tap **Allow**.
- On a Pixel no battery settings are needed. On other brands, check that the app isn't "restricted".

## On the phone (M3 check)

- Long-press the home screen → **Widgets** → **Wingman** → drag it onto the home screen. Stretch it taller
  for up to five rows.
- Tick a ring on the widget: the task disappears from the widget, and from the app when you open it.
- Complete something in the app: the widget follows within a few seconds.
- Tap a title: that task opens. Tap **+**: Chat opens (with the keyboard up once the model is imported).
- The next morning, check that "Tomorrow …" labels have become "Today …".

## On the phone (M1 check)

- **See all** → **Add task**: add a bill due on the 31st of a month, Repeats → Monthly ("Every month on the
  31st"). Tap its ring: the snackbar says "Consider it handled. Next one Mon 30 Nov." and the row moves to
  30 Nov. Tap again: 31 Dec. **Undo** puts it back.
- Open the task: **History** lists each completion. **Delete task** asks before deleting.
- Force-stop the app and reopen it: tasks and the "Done lately" list are still there.
- Home: the briefing lists the top 3 by priority (overdue first); **Mark done** completes the top one.
