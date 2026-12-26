# Roadmap and status

## Done

* Sessions (Usage) and Change password (Account) with ArsPandCore's sessions and password endpoints.
* Round 3: OS and core version sent to the API, outlined/faded Connect button states, smaller radii, selected-only server border,
  lower server rows, thinner ring, Settings dialog (gear) with Copy logs, core-driven "Next try in N s" under the button.
* Round 2 fixes: a waiting plan lets the user connect (and the app asks again every 30 s while no plan is usable), the server
  row is name + flag, "Connecting… N s" with a hint, the loading page stays on failure (Try again / Continue with saved data),
  the bell dot clears once the notices were opened, the app version (`version.properties` -> UI, APK, API), and the app
  follows the phone's light/dark theme.
* The system VPN starts only after a tunnel is up; a reconnection resets the duration and traffic; a suspended account is
  shown as such and cannot connect; the server address survives Sign out; retries are 5..30 s (needs ArsPandCore 1.6.0).
* UI redesign: a Connected page, a loading page at start, Connect pinned at the bottom, notices on top, plan-aware
  account state, red Expired badge and "used of total" on Plans, Account tab (user info + Sign out only), small-screen layout,
  errors above the keyboard on the login screen (`docs/UI_SPEC.md` is the contract).
* Repo created from the old `netRectorClient/example/android-mux-tunnel`, rewritten on ArsPandCore.
* Add-account screen (manual and Base64 import), sign-in with seller / error handling, re-auth mode.
* Narrow-screen (360 dp) layout fixes; the keyboard closes on Sign in / Change password.
* A second workflow that builds with a public ArsPandCore without a token.
* Home, Usage (sessions), Plans, Account (change password); light/dark; English and Persian with RTL.
* Foreground VPN service + hev-socks5-tunnel bridge, screen on/off tunnel count, notification with Disconnect.
* Manual GitHub workflow builds the 4 ABIs + universal APK (debug and release), optional release publishing.
* Verified: the app builds in CI, and connects with a real account against the **new** ArsPandServer.

## Traffic of the connection (uploaded / downloaded)

**Done on the Connected page** (`coreUploadedBytes` / `coreDownloadedBytes` -> `VpnStatus.traffic`; ArsPandCore
`docs/ArsPandCore.md` describes the counters). They count payload only and restart with every new connection, so they can
differ a little from the RADIUS accounting.

Still open (optional): the current speed (bytes per second from the 500 ms poller), the same numbers as "This connection" on the
Usage tab, and a running total across connections (ask the owner first; the server's `profiles[].totalRemaining` stays the real
quota).

## Open tasks (in order of likely priority)

1. **Test round 5 on a device** (it was not compiled by CI when merged): VPN only after connect, the 5..30 s countdown, a
   RADIUS kill, a suspended account, duration / traffic after a reconnect, the server field after Sign out, the keyboard.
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

* A user disabled in the panel while connected is noticed when the app syncs (coming to the foreground, a lost connection,
  a refused login, or the timer, 30 min by default). If the panel does not also disconnect the session, the tunnel can stay
  up until then.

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
