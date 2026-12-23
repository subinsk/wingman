# Installing Wingman

## 1. Install the app

There's no published APK yet, so build it yourself. You need JDK 17 or newer and the Android SDK with Platform 37.

1. Phone: Settings → About phone → tap **Build number** 7 times, then Settings → System → Developer options →
   **USB debugging** on.
2. Plug it in, accept "Allow USB debugging", then run:
   ```
   ./gradlew installDebug
   ```

**Without a cable:** run `./gradlew assembleDebug`, copy `app/build/outputs/apk/debug/app-debug.apk` to the phone, open
it in Files, and allow "Install unknown apps" for Files when asked.

### Release builds

`./gradlew assembleRelease` signs with the debug key unless you point it at your own. Keep the keystore and its passwords
outside the repo:

1. Create a properties file with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`.
2. Add `wingmanKeystoreProps=<path to that file>` to `~/.gradle/gradle.properties`.

**Back up the keystore.** Android only installs updates signed with the same key. If you lose it, you have to uninstall
the app, which deletes its data, before installing a new build. Export a backup from Settings first.

## 2. First run

- Allow **notifications** when asked; reminders need them. Exact alarms are granted automatically.
- Add the **widget**: long-press the home screen → Widgets → Wingman → drag it out.
- Everything works without the AI. You can add tasks by hand from "Add a task".

## 3. Turn on the AI (Gemma 4, runs fully on the phone)

The model isn't inside the APK (it's 2.6 GB). Download it from the
[model table in the README](README.md#add-the-ai-model), either on the phone or on a computer. From a computer, copy it
over with:

```
adb push gemma-4-E2B-it.litertlm /sdcard/Download/
```

Then in Wingman: **Settings → AI model → Import a model**, pick the file, and wait for the copy and check (a minute or
two). Delete the copy in Downloads afterwards.

- **E2B (recommended):** faster. Use this first.
- **E4B (optional):** 3.7 GB. It's somewhat more accurate but about twice as slow. Import it the same way and switch in
  Settings.
- **EmbeddingGemma (optional, 165 MB):** turns on "search by meaning" for questions like "When did I last pay
  electricity?". Import it the same way.

If Wingman says the file "isn't a release I know", it's a different upload from the one the app was tuned on. Use the
README links, or tap **Use anyway** to try it.

Then go to **Settings → Debug → Run test sentences**. That runs 15 sentences through the real model on your phone
and shows the speed and score. If the GPU is working, replies should take a few seconds. Note the numbers.

Every AI suggestion shows a card first. Nothing is saved until you tap **Save** / **Confirm**.

## 4. Optional sources ("Wingman noticed")

Wingman can suggest bills and due dates it spots. Nothing is ever added without your tap.

- **App notifications** (bank, telecom and utility apps): Settings → What Wingman notices → Notifications.
- **SMS:** Settings → What Wingman notices → SMS. Because the app is sideloaded, Android blocks this permission at first. Go to
  **Android Settings → Apps → Wingman → ⋮ (top right) → Allow restricted settings**, then grant SMS again.
  The same applies to notification access.
- **Calendar:** Settings → What Wingman notices → Calendar.
- **Location reminders:** open a task → Place. Allow location, then "Allow all the time" so arrive/leave
  reminders work in the background.

## 5. Optional: Gmail bill suggestions

This needs your own free Google Cloud project. Follow [docs/GMAIL_SETUP.md](docs/GMAIL_SETUP.md) (10 to 15 minutes),
then go to Settings → Gmail → Connect Gmail. Wingman only reads mail
(read-only) and only talks to `gmail.googleapis.com`; nothing else in the app uses the internet.

## 6. Also in Settings

- **Morning brief:** a daily summary notification at the time you choose.
- **Backup & restore:** export to a file, encrypted with a passphrase, and restore it later (merge or replace).
- **App lock:** fingerprint or PIN when opening Wingman.

## What to check on the phone (the things an emulator can't test)

- [ ] Debug → Run test sentences: the score, and GPU vs CPU speed for E2B (and E4B if you try it).
- [ ] Voice: tap the mic, speak a task in English and in Hinglish, and check the transcript in the input bar before
      sending.
- [ ] A reminder set 2 minutes ahead fires with the screen off.
- [ ] The widget updates after completing a task in the app, and vice versa.
- [ ] Memory with the model loaded (Debug → AI shows it).
- [ ] SMS / notification suggestions after "Allow restricted settings".

Problems? Settings → Debug shows the model state, timings, recent AI log and planned reminders.
