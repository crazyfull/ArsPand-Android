# ArsPand for Android

> New here? Read [CLAUDE.md](CLAUDE.md): it explains the project, the other repositories, the rules and the next tasks.

The Android app of ArsPand: Kotlin + Jetpack Compose on top of **ArsPandCore** (the shared VPN core, a private
repository). The app name and icon are placeholders. The design is specified in [docs/UI_SPEC.md](docs/UI_SPEC.md) so the
iOS app can match it.

## How it works

`ArsPandCore` signs in to the server (`/api/client/v1/sync`), keeps the account and the server list up to date, and runs
the tunnel with the chosen server entry. The app only chooses an entry. A SOCKS5 port on loopback is the core's output;
[hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) bridges the Android TUN device to it.

## Build

The first build needs:

* `ANDROID_NDK_HOME` pointing to NDK r27 (`27.2.12479018`), JDK 17, CMake 3.22+, Ninja.
* The submodule: `git submodule update --init --recursive`.
* A checkout of ArsPandCore.

```bash
scripts/build-core-android.sh /path/to/ArsPandCore    # builds libArsPandCore_full.a for the four ABIs into app/native/core
./gradlew assembleDebug                               # or assembleRelease
```

The APKs are in `app/build/outputs/apk` (one per ABI and a universal one). Android 5.0 (API 21) and newer.

## GitHub Actions

Two workflows build the same APKs. Both run by hand only (Actions → the workflow → Run workflow) and have the same inputs: debug
or release, the ArsPandCore ref, and whether to publish the APKs to a release.

* **Android APK** (`android.yml`): reads ArsPandCore with a token. Use it while ArsPandCore is **private**.
* **Android APK (public core)** (`android-public-core.yml`): needs **no token and no secret**. Use it while ArsPandCore is **public**.
  If the core is private it stops at the first step with a message that says to use the other workflow.

Secrets (the signing ones work in both; the token only in **Android APK**):

| Secret | Needed | Meaning |
|---|---|---|
| `ARSPAND_CORE_TOKEN` | only for **Android APK** | a token that can read `crazyfull/ArsPandCore` (when it is private) |
| `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` | no | release signing; without them the release APK is signed with the debug key |

## Notes

* Build with ArsPandCore `master` (1.6.0 or newer): sessions, password change, traffic counters, the retry countdown.
* The password is stored in the app-private preferences (`allowBackup` is off). Moving it to the Android Keystore is a
  known improvement.

## Documents

* [CLAUDE.md](CLAUDE.md): start here (context, rules, how to work).
* [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): layers, JNI, VPN service, build chain.
* [docs/SERVER_API.md](docs/SERVER_API.md): the sync API as the app uses it.
* [docs/UI_SPEC.md](docs/UI_SPEC.md): the shared design contract (Android and iOS).
* [docs/ROADMAP.md](docs/ROADMAP.md): status, open tasks, known limitations.

## App version

Set it in one file, `version.properties` (`versionName`, `versionCode`). The APK, the version line in the app and the
`appVersion` sent to the server all come from it (details in `docs/ARCHITECTURE.md`, "App version").
