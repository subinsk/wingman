<p align="center">
  <img src="app/src/main/res/drawable-nodpi/wingman_head.png" alt="Wingman's mascot, winking" width="120">
</p>

<h1 align="center">Wingman</h1>

<p align="center">
  A personal assistant for Android that turns plain sentences into tasks and reminders, with the AI running on the phone.
</p>

<p align="center">Android 12+ · Kotlin · Jetpack Compose · Gemma 4 on LiteRT-LM</p>

Type "pay rent on the 5th every month" or "kal 5 baje doodh lena hai", check the card Wingman shows you, and save. It
reminds you on time and keeps your most urgent items in a home screen widget. It understands English and Hinglish.

<p align="center">
  <img src="docs/media/demo.gif" alt="Demo in airplane mode: typing a monthly credit card bill, marking the rent as paid, asking a general question, and getting a reminder" width="800">
</p>

<p align="center"><sub>Recorded on an emulator in airplane mode with the real Gemma 4 E2B model. The waits for replies are cut out.</sub></p>

## Screenshots

| Home | Confirm a task | Ask anything | Wingman noticed |
|:---:|:---:|:---:|:---:|
| <img src="docs/media/home.png" alt="Home screen with today's briefing and upcoming tasks" width="200"> | <img src="docs/media/task-card.png" alt="Chat showing a card for a credit card bill that repeats monthly on the 25th, with Save, Edit and Cancel" width="200"> | <img src="docs/media/chat.png" alt="Chat answering how to write a polite payment reminder" width="200"> | <img src="docs/media/noticed.png" alt="Home screen suggesting an Airtel bill found in an SMS" width="200"> |

## Features

**Tasks and reminders**

- One-off tasks, bills, expiries, and daily, weekly, monthly or yearly repeats
- Exact-time notifications with Done, Snooze 1h and Tomorrow 9 AM buttons, restored after a reboot
- Reminders when you arrive at or leave a place
- A home screen widget with your top five, which you can tick off in place
- A morning brief at the time you choose

**On-device AI**

- Add, complete, snooze, edit and delete tasks by typing or speaking
- Ordinary questions too ("Explain SIP vs FD"), with replies that stream in
- Questions about your history, such as "When did I last pay electricity?"

**Wingman noticed**

- Suggests bills and due dates from app notifications, SMS, your calendar and Gmail. Each source is optional.
- The rules are written for Indian banks, telecoms and utilities.

**Your data**

- Backups you export yourself, encrypted with a passphrase (AES-256-GCM)
- Fingerprint or PIN app lock

The AI is optional. Without a model you can still add tasks by hand, and reminders and the widget work as usual.

## Privacy

- The language model, voice transcription and search all run on the phone. There is no Wingman server or account, and
  there are no analytics.
- Gmail sync is the only feature that uses the internet. It is off until you sign in, has read-only access, and can
  only connect to `gmail.googleapis.com`. That limit is enforced in
  [code](app/src/main/java/com/wingman/app/sync/gmail/NetworkPolicy.kt) and in the
  [network security config](app/src/main/res/xml/network_security_config.xml).
- Android's cloud backup is turned off for the app.

## Getting started

You need:

- JDK 17 or newer
- The Android SDK with Platform 37 (Android Studio can install it)
- A device on Android 12 or newer, arm64-v8a or x86_64

```sh
git clone https://github.com/subinsk/wingman.git
cd wingman
./gradlew installDebug
```

If Gradle can't find the SDK, open the project once in Android Studio, or create a `local.properties` file containing
`sdk.dir=<path to your SDK>`.

### Add the AI model

The models are too big to ship in the app, so you download one and import it once.

| Model | Size | Use |
|---|---|---|
| [Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/0cf3bf1bda4b23e529296ca85ea8ba97807e027c/gemma-4-E2B-it.litertlm) | 2.6 GB | Recommended |
| [Gemma 4 E4B](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/f254b5ba6e36f7d89cc7892e268e9877bc20f0a0/gemma-4-E4B-it.litertlm) | 3.7 GB | Somewhat more accurate, slower |
| [EmbeddingGemma 2](https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/9be6e8b90982095dc05c2bd162e4b954ee4dbac7/embeddinggemma-2-text-270m.litertlm) | 165 MB | Optional, adds search by meaning |

In Wingman, go to **Settings → AI model → Import a model** and pick the file. The links point to the exact releases the
app checks for; newer uploads of the Gemma 4 files trigger a "not a release I know" warning.

[INSTALL.md](INSTALL.md) covers permissions, the optional sources and release signing. Gmail sync needs your own free
Google Cloud project, explained in [docs/GMAIL_SETUP.md](docs/GMAIL_SETUP.md).

## How it works

```mermaid
flowchart LR
    A[Text or voice] --> B{Task or chat?}
    B -->|chat| C[Gemma 4 reply]
    B -->|task| D[Gemma 4 proposes actions as JSON]
    D --> E[Kotlin code validates and corrects]
    E --> F[You confirm the card]
    F --> G[(Room database)]
    G --> H[Alarms, notifications, widget]
```

The model only proposes. Plain Kotlin code resolves dates, checks every action and handles saving and scheduling, and
nothing the AI suggests is saved until you confirm it. That matters because small models make mistakes: on a held-out
set of 110 sentences, version 4 of the parsing pipeline got 68% fully right.

The code is a single module under [`app/src/main/java/com/wingman/app`](app/src/main/java/com/wingman/app):

| Package | What's in it |
|---|---|
| `ai` | Model loading, the parsing pipeline, chat and embeddings |
| `domain` | Pure Kotlin rules: priority, recurrence, reminder plans, bill detection |
| `data`, `backup` | Room database, repositories, export and restore |
| `reminders`, `location` | Exact alarms, notifications, geofences |
| `suggest`, `sync/gmail` | Sources for "Wingman noticed" |
| `voice`, `share`, `security` | Voice recording, share sheet, app lock |
| `ui`, `widget` | Compose screens and the Glance widget |

[NOTES.md](NOTES.md) records the design decisions behind each part.

## Tests

```sh
./gradlew testDebugUnitTest
```

There are 864 unit tests, and they need no device or model. They cover the parsing pipeline (replaying recorded model
output), recurrence, reminders, bill detection, backups and the network allowlist.

## Status

Version 1.1.0. Wingman is a personal project built for a Pixel 9 and developed mostly on an emulator, so expect rough
edges on other phones. GPU speed, voice with a real microphone and Gmail sign-in still need checking on a device.

## Credits

- [Gemma](https://ai.google.dev/gemma) models, run with [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM)
- [Bricolage Grotesque](https://github.com/ateliertriay/bricolage) and [Figtree](https://github.com/erikdkennedy/figtree),
  used under the SIL Open Font License (see [licenses/](licenses))
