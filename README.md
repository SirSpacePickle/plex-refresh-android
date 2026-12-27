# Plex Refresh

Android app that tells **your own Plex Media Server** to rescan its libraries, with one tap or
automatically every hour, and tells you what new movies, episodes or albums turned up.

**[Download the latest APK](https://github.com/SirSpacePickle/plex-refresh-android/releases/latest)**

> Not affiliated with, endorsed by or sponsored by Plex, Inc. "Plex" is a trademark of Plex, Inc.

- **Sign in with plex.tv/link:** enter a 4-letter code on any device. The app never sees your password.
- **Finds your servers** and connects through the first address that answers (local, remote or relay).
  Only servers you own are listed, since shared servers can't be rescanned.
- **Pick the libraries to scan.** Movies and TV Shows are ticked by default.
- **Live scan status**, and the *last scanned* time of each library, straight from Plex.
- **What's new** after every scan, e.g. *New episode of Severance: S02E05*.
- **Hourly checks on the hour**, with a notification when something new is added.
- **Activity log** of scans, results and errors.
- Works on phones and on Android TV / Google TV.
- No ads, no analytics, no third-party libraries. Your Plex token, server addresses, settings and log stay on the device.

## Requirements

- Android 5.0 or later.
- A Plex Media Server that you own.
- For hourly checks: some phones (Oppo, Xiaomi, Samsung, OnePlus…) stop background work. If the log shows no
  hourly "Auto check started" entries, allow background activity for the app in its battery settings.

## How it works

The app talks to Plex's own APIs:

| What | Endpoint |
| --- | --- |
| Sign in | `POST https://plex.tv/api/v2/pins`, then `GET /api/v2/pins/{id}` until it holds a token |
| Find servers | `GET https://plex.tv/api/v2/resources` |
| List libraries | `GET {server}/library/sections` |
| Start a scan | `GET {server}/library/sections/{key}/refresh` |
| What's new | `GET {server}/library/sections/{key}/all?sort=addedAt:desc` |

Hourly checks start from an alarm that is allowed to fire while the phone is idle; it starts a short background
job that scans, waits for Plex to finish, and looks for items added since the scan began.

## Build

Needs JDK 17+, Gradle 8.14, and the Android SDK with platform 35.

```sh
gradle assembleRelease
```

The APK is written to `app/build/outputs/apk/release/PlexRefresh-<version>.apk`.

Without a keystore the APK is signed with your debug key. To use your own key, put it in
`keystore/plexrefresh.jks` (alias `plexrefresh`) and set `PLEXREFRESH_STORE_PASSWORD` and
`PLEXREFRESH_KEY_PASSWORD` in `~/.gradle/gradle.properties`.

GitHub Actions also builds every push; the APK is attached to the run under **Actions**.

## License

[MIT](LICENSE)
