# Boss Guide for Android

Boss Guide on the phone. It reads your jobs sheet, writes the letter, attaches the resume, sends the application from your own Gmail, and sends follow-ups. The web desk (`../../boss-guide`) needs a server. This app does not: everything runs on the phone.

## ⬇️ Download the latest app

**[Download Boss Guide (APK)](https://github.com/Abhivanya/boss-guide-android/raw/apk/bossguide.apk)** · ![latest version](https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fraw.githubusercontent.com%2FAbhivanya%2Fboss-guide-android%2Fapk%2Fversion.json&query=%24.versionName&label=latest&color=1E4F46) · [all builds](https://github.com/Abhivanya/boss-guide-android/tree/apk)

- The link always serves the newest build. Every push to `main` that changes the app publishes a new one (see [Publishing](#publishing)).
- Open it on the phone and tap Install. If Boss Guide is already installed, this **updates it in place**: jobs, settings and the Google sign-in stay.
- Already installed? In the app: **Settings → About and updates → Check for updates**.

> **If a session ends halfway:** read [Progress](#progress) first. Every phase lists its files and whether it is done, so the work can be picked up or rebuilt from this file alone.

---

## What makes it simpler than the web desk

| Web desk | Phone |
| --- | --- |
| Google Cloud service account, JSON key, share the sheet with a robot email | **Sign in with Google** once. The app uses your own account, so your sheets already open. |
| SMTP app password, or deploy a Gmail Apps Script | The same Google sign-in can **send from your Gmail**. No password, no script. |
| Type every setting again | **Import from the web desk**: enter its address and password, and the sheet, columns, statuses, schedule, profile, letters, filters and default resume are copied. |
| Add a job by editing the sheet | **Add job** in the app, or **share** a job post from LinkedIn, Chrome or WhatsApp into Boss Guide. The row is added to the sheet too. |
| Server must be running at the scheduled time | The phone checks the schedule in the background (WorkManager). |
| — | **No sheet yet?** "Create a jobs sheet for me" makes one with the right headers in your Drive. |

SMTP, Resend and the Gmail Apps Script still work for anyone who wants them (Settings → Email → Other ways to send).

---

## Plan

### Decisions

- **Native Kotlin + Jetpack Compose (Material 3)**, the same stack and versions as `auto-vid-android`. The Gradle cache on this machine already has them, so the build works offline.
- **Light:** no Room, no KSP, no image library, only Google Play services Auth for Google authorization. Storage is Android's own SQLite through `SQLiteOpenHelper`. The PDF resume uses Android's own `PdfDocument`. SMTP is a small built-in client, not JavaMail.
- **Package `com.abhivanya.bossguide`.** It is a separate app from AutoVid, and both can be installed together.
- **Native Google authorization.** Google Play services requests access to Sheets and Gmail send for this Android app. The Android OAuth client is bound to the package name and signing certificate; the app contains no OAuth client secret.
- **Scopes:** `spreadsheets`, `gmail.send`, `userinfo.email`. Nothing that reads mail.
- **The same configuration model as the web desk.** `domain/Config.kt` mirrors `server/src/domain/config.ts` field for field, so the JSON the web desk returns from `/api/admin/settings` loads as is.
- **Rules are ported one to one**, keeping the server's file names: status agreement, sync plan, follow-up gate, send guard, filters, greeting, template, identity. A change to a rule on the web should be copied to the same-named Kotlin file.

### Updating the app instead of installing a second copy

Android updates an installed app only when the new APK has **the same package name, the same signing key, and a higher version number**. If any of these change, Android refuses the update or installs a second app. Every build here keeps all three:

1. **Package name never changes.** Debug builds have no `.debug` suffix, so debug and release are the same app.
2. **One signing key for every build:** `keystore/bossguide.keystore`. It is a copy of AutoVid's key, which came from this computer's Android debug key. It is gitignored, so **back it up**. Without it, no future build can update the installed app.
3. **Version always goes up:** `versionCode` is the number of minutes since 2026-01-01, worked out at build time.
4. `scripts/publish-apk.sh` refuses to publish an APK whose key differs from the last published one.
5. **In-app updater:** Settings → About → Check for updates reads `version.json` from the `apk` branch. If the build there is newer, the app downloads it and opens Android's installer, which updates in place. Jobs, settings and the sign-in are kept. (The repository has to be public for the phone to read it, or the link has to be reachable another way.)
6. `scripts/install.sh` runs `adb install -r` for a phone on a cable, which is also an in-place update.

### Screens

| Tab | What it does |
| --- | --- |
| **Home** | Setup checklist until the essentials are done (Google, sheet, profile, resume). Then counts by status, follow-ups due, last run, and buttons for **Sync**, **Run now**, and **Add job**. |
| **Jobs** | Search and status chips. Select jobs for **Apply** (preview every letter first) or open a job. The "Open" filter (salary, location, skill, work mode) matches the web desk's Content page. |
| **Follow-ups** | Due now and coming up, with the reason each is waiting. Select and send, with a preview first. |
| **Prep** | Interview guides for jobs that got a reply or an interview: AI or built-in question banks. Each item can be marked practised. |
| **Settings** | Account (Google), Sheet, Email, Profile and resumes, Letters, Statuses, Columns, Schedule, Filters, Import/Export, Activity log, About/Update. |

Job detail: every field can be edited, plus status, cover letter choice, resume choice, follow-up date, letter preview, **Apply**, **Follow up**, **Retry**, the activity timeline and **Interview prep**.

### Phases

1. **Project skeleton.** Gradle, manifest, theme, icon, signing, version, publish and install scripts.
2. **Domain rules.** Port `domain/*.ts` (config, text, greeting, template, emails, status, time, identity, filters, followUp, sendGuard, sheetColumns, syncPlan, letters, rank, openJobs).
3. **Storage.** SQLite store for jobs, activity and runs. Encrypted secret store (Android Keystore AES-GCM).
4. **Google.** Loopback sign-in with keep-alive, token refresh and reconnect notice, Sheets API (read grid, write cells, append row, create spreadsheet).
5. **Mail.** MIME builder, Gmail API send, SMTP client, Resend, Apps Script.
6. **Work.** Sync, compose (template + AI), resume (file + tailored PDF), send pipeline, batch apply and follow-up, queue run.
7. **Background.** WorkManager schedule check, catch-up, notifications.
8. **UI.** Every screen above, the share target, and the add-job form.
9. **Import/Export.** Web desk import (login → settings → resume), and JSON export/import of the settings.
10. **Interview prep.** Port `domain/prep.ts`, `prepBanks.ts`, `services/prep.ts`.
11. **Updater.** `version.json`, download, installer.
12. **Build and check.** `./gradlew assembleDebug` and unit tests for the rules.

---

## Progress

Status: ✅ done · 🟡 partly done · ⬜ not started

| # | Phase | Status | Notes |
| --- | --- | --- | --- |
| 1 | Skeleton | ✅ | Gradle, manifest, shared signing key, auto versionCode |
| 2 | Domain rules | ✅ | Config, Text, Rules, SheetRules, Prep, SharedPost; 20 unit tests |
| 3 | Storage | ✅ | SQLite (jobs, activity, runs, guides, kv), Keystore-encrypted secrets |
| 4 | Google | ✅ | Loopback sign-in with PKCE, Sheets read/write/append/create |
| 5 | Mail | ✅ | Gmail API, SMTP (465/587), Resend, Apps Script |
| 6 | Work | ✅ | Sync, letters, resumes (tailored PDF), pipeline with send guard |
| 7 | Background | ✅ | 15-minute WorkManager check, catch-up, notifications |
| 8 | UI | ✅ | Home checklist, Jobs, Follow-ups, Job detail, Add/Edit, Prep, Settings (13 pages), send preview, run sheet |
| 9 | Import/Export | ✅ | Web desk import (settings, resumes, jobs with tracking), settings JSON |
| 10 | Interview prep | ✅ | Built-in guide; AI when a key is set |
| 11 | Updater | ✅ | Checks the `apk` branch, verifies the signing key, installs over the old app |
| 12 | Build and check | 🟡 | Debug and release build; tests pass. **Not yet run on a phone**: sign-in, a real send and an update still need a device check |

### Log

- 2026-12-14: plan written. Gradle wrapper and signing setup were copied from `auto-vid-android`; Google authorization uses an Android OAuth client.
- 2026-12-14: phases 1–11 written and compiling. `assembleDebug` (11.7 MB) and `assembleRelease` (1.9 MB, R8) build. `testDebugUnitTest`: 20/20 pass. Scripts now ship the release build.

### Differences from the web desk

- **Catch-up defaults to on** (web: off). A phone is often asleep at the slot time, so a missed slot runs later the same day. Turn it off in Settings → Schedule.
- Email defaults to **Gmail through the Google sign-in** (`transport: "google"`, phone only). SMTP, Resend and the Apps Script still work.
- Sheets use your own Google sign-in instead of a service account.
- Jobs added on the phone with no sheet (or offline) are kept and appended at the next sync.

### Next (when picking this up again)

1. Phone check: `scripts/install.sh`, sign in, create a sheet, add a job, dry run, then a real send to yourself.
2. Publish once with `scripts/publish-apk.sh`, bump, publish again, and confirm the in-app update installs over the old app.
3. If R8 breaks something at run time (JSON parsing of settings/guides), add a keep rule in `app/proguard-rules.pro` or test with `scripts/install.sh --debug`.

---

## Build

```bash
cd mob-auto/boss-guide-android
./gradlew assembleRelease          # app/build/outputs/apk/release/app-release.apk (~2 MB)
scripts/install.sh                 # phone on USB: build release and update in place
scripts/install.sh --debug         # faster debug build; same key, so it also updates in place
scripts/publish-apk.sh             # build, publish to the apk branch, print the install link
./gradlew testDebugUnitTest        # rule tests
```

`local.properties` (gitignored) needs only the Android SDK path and optional update-repository override:

```properties
sdk.dir=/home/you/Android/Sdk
# Optional: where the in-app updater looks. Default Abhivanya/boss-guide-android.
UPDATE_REPO=Abhivanya/boss-guide-android
```

## Publishing

Every push to `main` (or `master`) that touches the app builds the release APK and publishes it to the `apk` branch, so the download link above is always current. A git hook does this, set up once per clone:

```bash
git config core.hooksPath scripts/hooks   # turns on scripts/hooks/pre-push
git push                                  # app changed → builds, publishes bossguide.apk + version.json, then pushes
SKIP_APK=1 git push                       # push without publishing
scripts/publish-apk.sh                    # publish by hand at any time
```

- The hook refuses to publish an APK signed with a different key (it could not update installed apps), and stops the push if the build fails.
- The repository must be **public** for the download link and the in-app updater to work without signing in to GitHub.
- The APK does not contain an OAuth client secret. Google authorization is managed by Google Play services for the Android client configured below.

## Google setup

In Google Cloud, configure the Android OAuth client for the release signing key:

1. **APIs & Services → Library:** enable **Gmail API** and **Google Sheets API**.
2. **OAuth consent screen → Data access (scopes):** add `.../auth/gmail.send` and `.../auth/spreadsheets`.
3. **Credentials → Create OAuth client ID → Android:** package name `com.abhivanya.bossguide`; signing SHA-1 `2D:F0:7B:6C:1C:46:F6:13:70:AF:6E:BA:31:BF:A8:14:80:72:F1:86`.
4. While the consent screen is in **Testing**, add your Gmail address under **Test users**. Google ends Testing authorizations after 7 days; the app shows a Reconnect button when Google requires authorization again.

No OAuth client secret or service-account key is needed in the app, and the sheet does not have to be shared with anyone.

## Using it

1. Open the app and tap **Sign in with Google**.
2. Pick your jobs sheet from the link, or tap **Create a jobs sheet for me**. Or tap **Import from web desk**.
3. Fill in Profile (name, summary, skills) and choose a resume PDF.
4. Leave **Dry run** on for the first run, then look at the letters on the Activity log.
5. Turn dry run off. Apply from the Jobs tab, or let the schedule run.

**Add a job:** tap **+** or share a job post into Boss Guide. Email addresses in the text are picked up. Save adds the row to the sheet. **Save and apply** also sends the application.

## Layout

```text
app/src/main/java/com/abhivanya/bossguide/
  BossGuideApp.kt     dependency container, crash catcher
  MainActivity.kt     share target and notification taps
  domain/             pure rules, ported from boss-guide/server/src/domain
  data/               SQLite store, secret store, activity log
  google/             sign-in, Sheets API
  mail/               MIME, Gmail API, SMTP, Resend, Apps Script
  work/               sync, compose, resume, pipeline, schedule, prep, import, updater
  ui/                 Compose screens
scripts/              publish-apk.sh, install.sh
keystore/             bossguide.keystore (gitignored, back it up)
```
