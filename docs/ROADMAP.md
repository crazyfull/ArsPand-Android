# Roadmap and status

## Done

* Sessions (Usage) and Change password (Account) with the new ArsPandCore endpoints; they need an ArsPandCore that has PR "Sessions and
  password endpoints" (a core without it still builds; the screens say "not available").
* Round 3: OS and core version sent to the API, outlined/faded Connect button states, smaller radii, selected-only server border,
  lower server rows, thinner ring, Settings dialog (gear) with Copy logs, core-driven "Next try in N s" under the button.
* Round 2 fixes: a waiting plan lets the user connect (and the app asks again every 30 s while no plan is usable), the server
  row is name + flag, "Connecting… N s" with a hint, the loading page stays on failure (Try again / Continue with saved data),
  the bell dot clears once the notices were opened, the app version (`version.properties` -> UI, APK, API), and the app
  follows the phone's light/dark theme.
* UI redesign: dark theme, a Connected page, a loading page at start, Connect pinned at the bottom, notices on top, plan-aware
  account state, red Expired badge and "used of total" on Plans, Account tab (user info + Sign out only), small-screen layout,
  errors above the keyboard on the login screen (`docs/UI_SPEC.md` is the contract).
* Repo created from the old `netRectorClient/example/android-mux-tunnel`, rewritten on ArsPandCore.
* Add-account screen (manual and Base64 import), sign-in with seller / error handling, re-auth mode.
* Home, Usage (sessions), Plans, Account (change password); light/dark; English and Persian with RTL.
* Foreground VPN service + hev-socks5-tunnel bridge, screen on/off tunnel count, notification with Disconnect.
* Manual GitHub workflow builds the 4 ABIs + universal APK (debug and release), optional release publishing.
* Verified: the app builds in CI, and connects with a real account against the **new** ArsPandServer.

## Traffic of the connection (uploaded / downloaded)

**Done on the Connected page.** The JNI (`coreUploadedBytes` / `coreDownloadedBytes`), `VpnStatus.traffic` and the two
numbers on `ConnectedScreen` are in. **The build needs an ArsPandCore that has the traffic counters** (`arspand_core_uploaded_bytes`
/ `arspand_core_downloaded_bytes`, ArsPandCore PR #16, documented in ArsPandCore `docs/ArsPandCore.md` section 5.1): the
workflow default (`core_ref` = `master`) is enough once that PR is merged; before that use the PR branch.

Still open (optional): the current speed (bytes per second from the 1 s poller), the same numbers as "This connection" on the
Usage tab, and a running total across connections (ask the owner first; the server's `profiles[].totalRemaining` stays the real
quota).

## Ready-to-do task: stop when the server disconnected this device

ArsPandServer disconnects a device when an administrator or the RADIUS server kills its session, for example when the account logs in on a
second phone and only one is allowed. ArsPandCore then stops retrying and reports why: `arspand_core_disconnected(core)` = `0`,
`ARSPAND_DISCONNECTED_BY_SERVER` (2) or `ARSPAND_USED_ON_ANOTHER_DEVICE` (3). API: ArsPandCore PR #22 (1.4.0), `docs/ArsPandCore.md`
"Disconnected by the server". Server: ArsPandServer PR #9 (2.1.0).

1. JNI: `coreDisconnected(handle)` in `arspand_jni.cpp` and `ArsPandNative.kt` (like `coreAuthRefused`).
2. `TunnelVpnService`: in the 1 s poller, when it is not 0: stop the VPN completely (core and TUN), keep the reason for the UI and the
   notification. **No automatic reconnect**, also not by a future auto-reconnect or always-on feature: it would take the place of the other
   device again and the two would disconnect each other for ever.
3. UI (English and Persian): "Your account is in use on another device" (3) / "The connection was closed by the server" (2), with the
   normal Connect button. Pressing it creates a new core and connects as usual.

The build needs an ArsPandCore with the function: `core_ref=master` after PR #22 is merged, before that `disconnected-status`.

## Open tasks (in order of likely priority)

1. **MikroBase must document and handle `platform` / `appVersion`** in `docs/VPN_APP_API.md` (`platform`, `osVersion`, `appVersion`, `coreVersion` + the `User-Agent`; needs ArsPandCore PR #17 merged).
2. **Release build check.** Run the workflow with `build_type=release` once, and set up the signing secrets
   (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`).
3. **Password storage:** move the password from SharedPreferences to the Android Keystore (EncryptedSharedPreferences or
   Keystore-wrapped).
4. **Rename and icon:** when the final name and icon exist, change `app_name` (both `strings.xml`), the launcher icons
   (`mipmap-anydpi-*`, `ic_launcher_foreground`, `ic_notification`, `ic_shield`) and the `applicationId` if needed.
5. **Always-on VPN / reconnect:** reconnect after a network change or boot, and a "Block connections without VPN" hint.
6. **Per-app / split tunnelling** (optional product decision).
7. **Notifications permission UX** (Android 13+): currently asked at the first Connect; a "no" does not block the VPN.
8. **Tests:** unit tests for `ImportCode`, `VpnSnapshot.parse`, `Markdown`, `Format`; an instrumented smoke test.
9. **Accessibility pass** (content descriptions, TalkBack order, font scale), and a tablet / landscape layout.
10. **iOS app:** build it from `docs/UI_SPEC.md` and the same ArsPandCore C API (xcframework; Network Extension notes are
    in `netRectorClient/docs/ios-network-extension-guide.md`). Keep the two UIs identical.

## Known limitations and risks

* The core's HTTP call and the tunnels share the account's password. Change password stops the VPN (a running core keeps the old
  password); the next Connect creates a new core with the new one.
* A handshake shorter than 9 bytes with no 0xFF byte can be mistaken by the server for the start of an auth packet
  (documented in ArsPandServer `docs/PROTOCOL.md`).
* The auth packet is obfuscation, not encryption; the password is protected by TLS only on `https` sync and `tls` tunnels.
  With a plain `tcp` tunnel the login packet is not encrypted.
* The Android build was not run on many devices; Android 14+ behaviour (foreground service type) is untested because
  targetSdk is 33.
* ArsPandServer authenticates by `--user` entries or accepts all; RADIUS (libEZRadius) with accounting comes later, and
  RizWEB will be added to the server for it.
