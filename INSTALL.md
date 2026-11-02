# Installing Wingman on your Pixel 9

## 1. Install the app

The signed APK is in `D:\wingman-dev\release\` (the newest `wingman-1.1.0*.apk`).

**With a USB cable (recommended):**
1. Phone: Settings → About phone → tap **Build number** 7 times, then Settings → System → Developer options →
   **USB debugging** on.
2. Plug in, accept "Allow USB debugging", then on the laptop:
   ```
   adb install D:\wingman-dev\release\wingman-1.1.0.apk
   ```

**Without a cable:** copy the APK to the phone (Drive, USB or Nearby Share), open it in Files, and allow
"Install unknown apps" for Files when asked.

The APK is signed with your own release key (`D:\wingman-dev\keystore\`). **Back that folder up somewhere safe.**
Android only installs updates signed with the same key; if the key is lost, you'd have to uninstall (and lose
the app's data) to install a new build.

## 2. First run

- Allow **notifications** when asked; reminders need them. Exact alarms are granted automatically.
- Add the **widget**: long-press the home screen → Widgets → Wingman → drag it out.
- Everything works without the AI. You can add tasks by hand from "Add a task".

## 3. Turn on the AI (Gemma 4, runs fully on the phone)

The model isn't inside the APK (it's 2.4 GB). Copy it to the phone once:

```
adb push D:\wingman-dev\models\gemma-4-E2B-it.litertlm /sdcard/Download/
```

Then in Wingman: **Settings → AI model → Import model**, pick the file, and wait for the copy and check (about a
minute). Delete the copy in Downloads afterwards.

- **E2B (recommended):** faster. Use this first.
- **E4B (optional):** `gemma-4-E4B-it.litertlm`, 3.4 GB. It's somewhat more accurate but about twice as slow.
  Import it the same way and switch in Settings.
- **EmbeddingGemma (optional, 157 MB):** `embeddinggemma-2-text-270m.litertlm`. Turns on "search by meaning"
  for questions like "When did I last pay electricity?". Import it the same way.

Then go to **Settings → Debug → Run test sentences**. That runs 15 sentences through the real model on your phone
and shows the speed and score. If the GPU is working, replies should take a few seconds. Note the numbers.

Every AI suggestion shows a card first. Nothing is saved until you tap **Save** / **Confirm**.

## 4. Optional sources ("Wingman noticed")

Wingman can suggest bills and due dates it spots. Nothing is ever added without your tap.

- **App notifications** (bank, telecom and utility apps): Settings → Sources → Notification access.
- **SMS:** Settings → Sources → SMS. Because the app is sideloaded, Android blocks this permission at first. Go to
  **Android Settings → Apps → Wingman → ⋮ (top right) → Allow restricted settings**, then grant SMS again.
  The same applies to notification access.
- **Calendar:** Settings → Sources → Calendar.
- **Location reminders:** open a task → Location. Allow location, then "Allow all the time" so arrive/leave
  reminders work in the background.

## 5. Optional: Gmail bill suggestions

This needs a free Google Cloud project, which only you can create. Follow `docs/GMAIL_SETUP.md` (about 15 minutes);
your app's key fingerprints are already in it. Then go to Settings → Gmail → Sign in. Wingman only reads mail
(read-only) and only talks to `gmail.googleapis.com`; nothing else in the app uses the internet.

## 6. Also in Settings

- **Morning brief:** a daily summary notification at the time you choose.
- **Backup & restore:** export to a file, encrypted with a passphrase, and restore it later (merge or replace).
- **App lock:** fingerprint or PIN when opening Wingman.

## What to check on the phone (the things the laptop couldn't test)

- [ ] Debug → Run test sentences: the score, and GPU vs CPU speed for E2B (and E4B if you try it).
- [ ] Voice: tap the mic, speak a task in English and in Hinglish, and check the transcript in the input bar before
      sending.
- [ ] A reminder set 2 minutes ahead fires with the screen off.
- [ ] The widget updates after completing a task in the app, and vice versa.
- [ ] Memory with the model loaded (Debug → AI shows it).
- [ ] SMS / notification suggestions after "Allow restricted settings".

Problems? Settings → Debug shows the model state, timings, recent AI log and planned reminders.
