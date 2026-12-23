# Gmail sync: Google Cloud setup

Wingman reads Gmail **read-only** (`gmail.readonly`) to spot bills, renewals and appointments. Each one shows up in
"Wingman noticed" for you to Add or Dismiss. Google only hands a token to an app it knows, so you need a free Google
Cloud project once. It takes about 10 minutes. No client ID or secret goes into the app: Google recognises Wingman by
its package name and signing certificate.

Until you've done this, Gmail sync stays off and Settings says it isn't set up. Nothing else in the app changes.

## 1. Create a project and turn on the Gmail API

1. Open https://console.cloud.google.com/ and sign in with the Google account whose Gmail you want scanned.
2. Project picker (top bar) → **New project** → name it `Wingman` (any name) → **Create**, then select it.
3. Open https://console.cloud.google.com/apis/library/gmail.googleapis.com → **Enable**.

## 2. OAuth consent screen (Google Auth Platform), in Testing mode

Open https://console.cloud.google.com/auth/overview → **Get started** (on a new project).

1. **App information:** App name `Wingman`, user support email = your address → Next.
2. **Audience:** **External** → Next. (Internal is only for Workspace organisations.)
3. **Contact information:** your address → Next → agree → **Create**.
4. **Audience** page → **Test users** → **Add users** → your own Gmail address → Save.
   Leave the publishing status at **Testing**. Don't publish: `gmail.readonly` is a *restricted* scope, and a
   published app would need Google's security review. Personal use in Testing mode doesn't.
5. Optional: **Data Access** → **Add or remove scopes** → tick `.../auth/gmail.readonly` → Update → Save. The app
   asks for the scope at sign-in anyway; listing it here only changes what the consent screen shows up front.

## 3. Android OAuth clients (one per signing certificate)

**Clients** → **Create client** → Application type **Android**. Do this once per key.

**Building Wingman yourself?** The fingerprints below belong to the maintainer's keys and won't match your build. Get
yours with `./gradlew signingReport` and use its SHA-1, with the package name `com.wingman.app`. The rest of this
section, up to "You don't need a Web client", is about the maintainer's own keys.

| Client name | Package name | SHA-1 certificate fingerprint |
|---|---|---|
| `Wingman release` | `com.wingman.app` | `4E:5A:D6:DB:1A:8F:CC:30:4E:69:86:DA:5B:06:BF:5C:54:31:2F:35` |
| `Wingman debug` | `com.wingman.app` | `6E:05:17:24:11:F6:C3:6C:C0:01:01:72:2E:6C:7A:06:55:6E:D1:49` |

- **Release** is the key that signs the APK you install on the phone (`D:\wingman-dev\keystore\wingman-release.jks`,
  alias `wingman`). Checked against `D:\wingman-dev\release\wingman-0.0.1-m4.apk`.
- **Debug** is the key the debug builds use (`D:\wingman-dev\android-user\debug.keystore`; the build environment points
  `ANDROID_USER_HOME` there, so `~/.android/debug.keystore` isn't used). Checked against `app-debug.apk`.
- Fingerprints are public, so they're safe to write down. To re-check them yourself (it asks for the keystore password):
  ```
  keytool -list -v -keystore D:\wingman-dev\keystore\wingman-release.jks -alias wingman
  keytool -list -v -keystore D:\wingman-dev\android-user\debug.keystore -alias androiddebugkey -storepass android
  ```
- A new keystore means a new fingerprint and a new Android client. Without a matching client, sign-in fails with
  DEVELOPER_ERROR and Settings shows "This build isn't registered in the Google Cloud project yet".
- You don't need a Web client, a client secret or `google-services.json`.

Changes can take a few minutes to reach Google's servers.

## 4. Connect in the app

Settings → **Gmail** → **Connect Gmail** → pick your account → Google warns that it "hasn't verified this app" (that's
expected for your own Testing-mode project) → **Continue** → tick **Read your email** → **Continue**.

Wingman then reads the last 30 days once, and after that runs daily while the phone is **charging on Wi-Fi**.
**Sync now** runs it straight away on any connection.

## The 7-day catch

In Testing mode, Google ends a test user's consent **7 days** after you grant it (only basic-profile scopes are
exempt, and `gmail.readonly` isn't one). After that the daily sync gets "sign in again" instead of a token. Wingman
then:

1. pauses Gmail sync (no retries, no network use),
2. posts one quiet notification: **"Gmail needs you to sign in again"**,
3. shows **Sign in again** in Settings → Gmail. Tap it and sync carries on from where it stopped (it catches up from
   the last successful sync, up to 30 days back).

So expect to tap that about once a week. Publishing the app ("In production") would need Google's verification for a
restricted scope, so it isn't worth doing for a personal app.

## What Wingman does and doesn't do with Gmail

- **Reads only.** The scope is `gmail.readonly`: it can't send, delete, label or change anything.
- **Scans:** new mail since the last sync, leaving out the Promotions and Social tabs, spam, trash, drafts and your
  sent mail. At most 200 emails per run; if there's more (the first run, or after a long break), the older ones
  are read on the following runs. It reads each one's subject, sender, date and text (not attachments).
- **Skips:** OTPs and "verify your email" mails, sign-in and security alerts, receipts ("payment received"),
  promotions, deliveries and newsletters.
- **Keeps on the phone:** the account address, the time of the last sync and a count summary. Found items are kept
  as suggestions (title, date, amount and a 200-character preview), like SMS ones. Tokens are never written to disk.
- **Network:** the only connections are to `gmail.googleapis.com` (sign-in itself happens inside Google Play
  services). The app enforces that in
  code and in its network security config. Nothing else in Wingman uses the internet. There are no analytics.
- **Sign out** (Settings → Gmail) stops sync, revokes Wingman's access with Google and forgets the account.
  Suggestions you already have stay. You can also remove access at https://myaccount.google.com/connections.
