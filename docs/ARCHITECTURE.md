# Architecture

Package `io.github.crazyfull.arspand`, minSdk 21 (Android 5.0), compileSdk 34, targetSdk 33 (kept below 34 to avoid the
Android 14 foreground-service-type requirement), Kotlin 2.0.21 with the Compose compiler plugin, AGP 8.7.3, Gradle
8.10.2, Compose BOM 2024.10.01, NDK `27.2.12479018`. Gradle is Groovy.

## Layers

```
ui/            Compose screens: AppRoot (+ LoadingScreen), AddAccountScreen, HomeScreen, ConnectedScreen, UsageScreen, PlansScreen, AccountScreen, Components, Theme
data/          Repository (singleton), AccountStore, Models (snapshot of the server JSON), ImportCode, Markdown, Format
vpn/           TunnelVpnService (foreground VpnService), VpnState / VpnStatus
ArsPandNative  the JNI declarations (object, all `@JvmStatic external`)
jni/           arspand_jni.cpp, Android.mk, Application.mk  (builds libarspand.so)
```

### UI (`ui/`)

* `AppRoot` follows `Repository.phase`: `Loading` -> `LoadingScreen` (see "Startup" below), `NoAccount` ->
  `AddAccountScreen(false)`, `NeedsPassword` -> `AddAccountScreen(true)` (re-auth), `Ready` -> `MainScreen` (bottom
  navigation with four tabs: Home, Usage, Plans, Account, and the VPN / notification permission flow).
* `HomeScreen` shows `ConnectedScreen` while `VpnStatus.state` is `Connected`, else the idle page: header, notice banner,
  account card, plan card with the traffic ring, server list, and the Connect button pinned at the bottom (the content
  scrolls above it). `ConnectedScreen` is the green shield, the server / account / duration / downloaded / uploaded card
  and the pinned Disconnect button. `UsageScreen` lists the **sessions** (`Repository.sessions`, loaded when the screen opens). `AccountScreen` opens `ChangePasswordScreen` (a sub-page of the Account tab, `Repository.changePassword`).
  `AccountScreen` is the user's info, Change password and Sign out only. The bottom bar is `ArsNavBar` in `AppRoot`.
* Whether the user may connect is `Account.canConnect` (enabled and has an `active` or `waiting` plan); the Connect button follows it.
* `Theme.kt` holds the colour tokens (no blue; follows the phone's light / dark theme). `Components.kt` has `ArsCard`, `ProgressRing`,
  `AppMark`, `StatusChip`, `NoticeContent`, `accountStatus` (the dot and text under the user name) and `isCompactHeight`
  (screens under 700 dp tall use tighter spacing). Design rules: `docs/UI_SPEC.md`.

### Data (`data/`)

* `Repository` owns the account lifecycle:
  * `signIn(server, username, password, seller)` creates the core's auth handle, runs a blocking `sync`, and on success
    saves the account to `AccountStore` and publishes the snapshot. Results: `Success`, `NeedSeller`, `Failure(kind)`.
  * `phase`, `snapshot`, `syncInfo`, `selectedServerId`, `username`, `loadState` are `StateFlow`s.
  * **Startup:** with a saved account the phase stays `Loading` until the first sync answers (`handleSync`): success or a
    disabled account -> `Ready`; a failure or 15 s without an answer -> `loadState.failed`: the loading page stays with Try
    again and, with saved data, Continue with saved data. A refused password -> `NeedsPassword` as before.
  * **Suspended account:** a 403 `account_disabled` answer brings no data, so the Repository keeps a `disabled` flag in the
    store and applies it over the saved snapshot (`account.enable = false`); the next OK sync clears it. The tunnel is
    stopped.
  * `refresh()` asks the core to sync now (also called from `MainActivity.onStart`).
  * The core also syncs on its own timer; results arrive in `onSync(...)` (called from a native thread).
  * `signOut()` stops the tunnel, destroys the handle and clears the store (the server address is
    kept and filled in on the sign-in screen).
  * A refused password on a refresh (`invalid_credentials`) goes to `NeedsPassword`: data is deleted, server and
    username are kept.
* `AccountStore` keeps server, username, password, seller, the last data JSON, the selected server id and
  `needsPassword`, `disabled` in the app-private SharedPreferences "account". `allowBackup` is off. The password is plain text there
  (moving it to the Android Keystore is an open improvement).
* `VpnSnapshot.parse(json)` reads only what the screens need. **`ServerEntry` has only id, name and country on
  purpose**: host, port, protocol and SNI are not read, so no screen can show them. The whole JSON stays in `raw`
  and in the store.
* `ImportCode.parse` accepts a Base64 (also URL-safe, no padding, with whitespace) or a raw JSON with
  `server/url/host/address`, `username/user/login`, `password/pass/pwd`, optional `seller`.

### VPN (`vpn/TunnelVpnService`)

Foreground service (`ACTION_START` / `ACTION_STOP`):

1. Pick a free loopback port, create the core: `coreCreate(authHandle, configId, optionsJson)` where the options JSON
   is `{"listenAddress":"127.0.0.1","listenPort":<port>}`.
2. Run the core on its own thread (`coreRun` blocks until `coreStop`).
3. A 500 ms poller waits for `coreConnectedTunnels > 0`. **Only then** it builds the TUN with `VpnService.Builder`
   (IPv4 `198.18.0.1`, IPv6 `fc00::1`, the mapped DNS `198.18.0.2`, mapped network `100.64.0.0/255.192.0.0`, MTU 1500; the
   app's own package is excluded so the core's sockets bypass the VPN). Until then the phone's traffic is not touched.
4. Then it writes the hev-socks5-tunnel YAML config (SOCKS5 on the loopback port, mapdns), calls
   `TProxyService.TProxyStartService(path, fd)` (Java class from the hev submodule) and the state becomes `Connected`.
   The TUN stays until the user (or a suspension) stops the service: while a lost tunnel is reconnecting the traffic does
   not leave the phone outside the VPN.
5. The poller also publishes the payload counters (`VpnStatus.traffic`) and asks the Repository to refresh when a
   connection is lost or `coreAuthRefused` grows. When the last tunnel drops the state is `Connecting` at once; when it comes
   back it is a new session: the duration and the traffic start from zero (the core's counters minus their value at the drop).
   A start with a suspended account or without a usable plan fails before the core is created.
6. A screen on/off receiver calls `coreSetScreenOff` (the core opens `maxTunnels` tunnels with the screen on and
   `minTunnels` with it off). Wake and Wi-Fi locks are held while connected. The notification has a Disconnect action.

## JNI (`jni/arspand_jni.cpp`)

* One shared library `libarspand.so`, linked statically to the prebuilt `libArsPandCore_full.a` (core + netRectorClient +
  RizWEB + patched BoringSSL in one archive).
* **All strings cross the boundary as UTF-8 `byte[]`** (JNI's modified UTF-8 breaks emoji and some Persian text).
  `ArsPandNative.kt` has the String helper wrappers.
* JNI names are `Java_io_github_crazyfull_arspand_ArsPandNative_<method>` (no underscores in method names); the
  `NATIVE(type, name)` macro builds them. The sync callback is delivered through a Kotlin `AuthListener`
  (`onSync(IIZZ[B)V`) from a JavaVM-attached thread.
* The library keeps a 600-line ring buffer of the core's log (`arspand_set_log_handler`); **Settings** (the gear on
  Home) -> **Copy logs** copies it.

### ArsPandCore C API (what the bridge wraps)

`arspand_auth_create/destroy/set_callback/set_credentials/set_seller/sync/start/stop/request_now/data_json/restore_data/
clear_data/notices_json/mark_notices_shown/check_server/set_client_info/sessions/change_password`, `arspand_core_create(auth, configId, optionsJson)/run/stop/
destroy/connected_tunnels/auth_refused/set_screen_off/uploaded_bytes/downloaded_bytes`, `arspand_set_log_handler`, `arspand_api_version`,
`arspand_last_error`, `arspand_free`. `next_retry_ms`, `arspand_core_version`. Sync result codes: OK 0, INVALID_CREDENTIALS 1, ACCOUNT_DISABLED 2,
SELLER_REQUIRED 3, TOO_MANY_ATTEMPTS 4, BAD_REQUEST 5, SERVER_ERROR 6, NETWORK_ERROR 7. The header is the source of truth:
`ArsPandCore/src/ArsPandCore.h`.

What the core does for a connection (so the app does not have to): resolves the host (with `settings.dns` when set),
opens TCP or TLS with the config's SNI, sends the config's raw handshake header (Base64 in the JSON, any bytes, may
contain `[random=a,b]` markers that are replaced by a random string), then sends the **auth packet** (the account's
username and password as a bytes 0..254 packet of random size) and waits for the server's answer, then speaks the mux
protocol. Details: ArsPandServer `docs/PROTOCOL.md`.

## Build chain

```
GitHub Actions (or the same commands locally)
 1. scripts/build-core-android.sh <ArsPandCore checkout>
      cmake + NDK toolchain, per ABI (armeabi-v7a, arm64-v8a, x86, x86_64), android-21, c++_static, Release,
      CLI and tests off  ->  app/native/core/<abi>/lib/libArsPandCore_full.a  and  include/ArsPandCore/ArsPandCore.h
 2. ./gradlew assembleDebug|assembleRelease
      ndk-build (jni/Android.mk): builds hev-socks5-tunnel and libarspand.so against the prebuilt core
      Kotlin + Compose compile; APK splits per ABI + a universal APK
```

`app/native/` and `third_party/ArsPandCore/` are git-ignored build products / checkouts. Release signing reads
`ARSPAND_KEYSTORE_FILE/PASSWORD`, `ARSPAND_KEY_ALIAS/PASSWORD` from the environment (the workflow sets them from the
secrets `ANDROID_KEYSTORE_*`); without them the release APK is signed with the debug key.

Gotchas already met:
* The core installs its header in `include/ArsPandCore/`, so `Android.mk` exports that directory.
* `buildConfig true` is needed for `BuildConfig.VERSION_NAME` (AGP 8 disables it by default).

## App version

One place: `version.properties` in the repo root (`versionName`, `versionCode`). `app/build.gradle` reads it, so it is the
version of the APK (and of the Play/system "App info"). The code reads it only through `AppInfo.versionName`
(`BuildConfig.VERSION_NAME`): the Home header shows it, and `ArsPandNative.createAuth` passes it with `AppInfo.PLATFORM`
(`android`) and `AppInfo.osVersion` (`Android 14 (API 34)`) to the core (`authSetClientInfo` -> `arspand_auth_set_client_info`),
which sends `platform`, `osVersion`, `appVersion` and its own `coreVersion` (and a `User-Agent`) in every API request. The Settings dialog
shows the app and core versions (`ArsPandNative.coreVersion()`). To release a new version change `version.properties` only (raise `versionCode` every time). The JNI
function binds the core symbols weakly (`arspand_auth_set_client_info`, `arspand_core_version`, `arspand_core_next_retry_ms`), so an older core still builds; it just does not send the version / has no countdown.

## Sessions and change password

Both call ArsPandCore's one-shot requests (`arspand_auth_sessions`, `arspand_auth_change_password`; JNI `authSessions` /
`authChangePassword`, bound weakly: a core without them answers `UNSUPPORTED` (99) and the screens say it is not available).
`Repository.openSessions()/moreSessions()` run them on the IO dispatcher and publish `SessionsUi` (items, `nextBefore`, loading,
error); `SessionsPage.parse` reads the answer. `Repository.changePassword(current, new)` compares `current` with the saved
password, calls the core, and on success saves the new password **before anything else** and stops the VPN service. Result
`PASSWORD_UNKNOWN` (100) = no answer and the server could not be asked. See `SERVER_API.md`.

## Connecting countdown

`TunnelVpnService.poll` (every 500 ms) copies `arspand_core_next_retry_ms` into `VpnStatus.nextRetryMs` while no tunnel is up; the
Connect area shows "Next try in N s" (or "Trying now…" when it is -1 / 0). The retry itself is the core's (5, 10, 15, ... up to 30 s; ArsPandCore 1.6.0).

## Notes

* `TProxyStartService` returns a boolean in the version of hev that is pinned (`786edc86f92e17e91d180f43f1f70cd323f6a243`).
* The app needs the ArsPandCore of `master` (1.6.0 or newer for the 5..30 s retries).
* Device-only behaviour to keep in mind: the app is excluded from its own VPN, so the core's reconnects never go into the
  TUN.
* The core can be built for Release/MinSizeRel without debug info (BoringSSL forces `-ggdb`); this keeps the archive small.
