# Plex Refresh: notes for Claude Code

Android app that rescans the libraries of the user's own Plex Media Server, by hand or hourly, and notifies about
new items. Plain Java, no AndroidX or other libraries, UI built in code. See README.md. **This repository is public.**

## Rules

- **Commits:** author and committer are `SirSpacePickle <SirSpacePickle@users.noreply.github.com>`. Never use a real
  name or personal email, in commits or in files. Check `git config user.email` before committing.
- **Before every push** run `bash .github/check-privacy.sh`. CI runs it too, but by then the push is already public. It
  finds email addresses and key files, not other private details: read the diff for those, this file included.
- **Never commit** `keystore/`, passwords, `local.properties`, Plex tokens, server names or addresses, or log output
  and screenshots from a real server. Examples in docs use made-up values (`192.168.1.20`).
- **Version:** every APK that gets installed needs a higher `versionCode` and `appVersion` in `app/build.gradle.kts`.
  The version is part of the APK file name (`PlexRefresh-3.2.0.apk`).
- **Signing:** updates install only if signed with the original key. CI takes it from the repository secrets
  `PLEXREFRESH_KEYSTORE_BASE64` and `PLEXREFRESH_KEYSTORE_PASSWORD`, and checks it against `SIGNING_CERT` in
  `.github/workflows/build.yml`. A `-debugkey` APK can't update the installed app.
- **Changelog:** add every change a user would notice to `CHANGELOG.md` under "Unreleased", in plain English.
- **Releasing:** raise the version, rename "Unreleased" in `CHANGELOG.md` to `<version> - <date>` with a new empty
  "Unreleased" above it (the release fails without that section), push to `main`, and wait for the build to pass. Then
  run the **Build APK** workflow on `main` with `release` on (`gh workflow run build.yml -f release=true`, or the button
  under Actions). It builds, creates the tag and publishes. Pushing a matching tag (`v3.3.0`) also works. Releases are
  public: do this only when asked to release that version. The release text is in `.github/workflows/build.yml`.
- **Package name** stays `com.sirspacepickle.plexrefresh`: changing it makes a different app and loses the user's
  sign-in and settings. No "github" in it.

## Layout

- `MainActivity`: the whole UI (sign-in, server, libraries, refresh button, Automatic card, log), built in code.
- `Plex`: shared helpers: HTTP, libraries, connecting, "what's new" (`newSince`, `compressEpisodes`, `headline`),
  the log, and scheduling (`scheduleHourly`, `armAlarm`, `ensureArmed`, `startCheck`).
- `AlarmReceiver`: the hourly alarm (and boot). Re-arms the next round hour, then starts `RefreshJob`.
- `RefreshJob`: one background check: scan the chosen libraries, wait for Plex, notify about new items.
- Settings live in SharedPreferences `plex`: token, chosen server (`srv_*`), chosen libraries (`sel_libs`), log.

## Decisions, and what they rest on

- **Hourly checks use `AlarmManager.setAndAllowWhileIdle`, not a periodic JobScheduler job.** On a ColorOS (Oppo)
  phone the periodic job never ran with the app closed. Each alarm sets the next one for the next round hour.
- **Opening the app must not re-arm a healthy alarm** (`ensureArmed` only fixes a missing or overdue one). Re-scheduling
  on every launch made checks run only when the app was opened.
- **targetSdk 34**: 35 forces edge-to-edge drawing, which the layout doesn't handle.
- **Connect to all of a server's addresses at once** and take the first that answers: trying them in turn took minutes
  when some were unreachable.
- Background jobs need `ACCESS_NETWORK_STATE` because they wait for a network; without it scheduling throws.
- Notifications name the items when one or two shows or movies were added, otherwise they summarise.

## Known problems, most important first

1. `MainActivity` still has its own copies of the HTTP and library code that `Plex` also has. Move it to `Plex`.
2. A scan started in the app and an hourly check can run at the same time.
3. The log is one JSON string in SharedPreferences, rewritten on every entry (kept to 200 entries).
