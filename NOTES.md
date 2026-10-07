# Wingman — notes

Decisions made while building, and things to do by hand on the phone.

## Status

- **M0 (skeleton)** — done.
- **M1 (manual tasks)** — done: priority-sorted list, add/edit form, complete with Undo, delete with
  confirmation, recurrence, Home briefing from the priority score. Checked on the emulator (Pixel 9 image).
- **M2 (reminders)** — done: exact alarms per task and slot, two notification channels with Done / Snooze 1h /
  Tomorrow 9 AM, tap-to-open, boot/time/timezone/update rescheduling, daily WorkManager sweep, permission
  cards on Home, "Remind me tonight", Debug reminder tools. Checked on the emulator (screen off, Doze, reboot).
- **M3 (widget)** — done: Glance widget with the top 5 by priority, tap-to-complete rings, tap a title to open
  the task, "+" to Chat with the input focused, refresh on every write, app start, time/zone changes, midnight
  and when a task turns overdue.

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
