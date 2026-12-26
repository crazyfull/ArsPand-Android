# ArsPand-Android: start here

This file is for a new Claude session (or a new developer) that is given only the link of this repository. Read it
first, then the documents it points to. Nothing else is needed to continue the work.

## What this is

The Android app of the **ArsPand** VPN product (the name and icon are placeholders; they will change). Kotlin +
Jetpack Compose UI, a foreground `VpnService`, and a JNI bridge to **ArsPandCore** (the shared C++ core of all ArsPand
apps: iOS, Android, desktop). The owner is Mojtaba (GitHub: `crazyfull`).

```
user  ->  Compose UI  ->  Repository (account, servers, notices)  ->  ArsPandCore  ->  ArsPandServer
                          TunnelVpnService (TUN)  ->  hev-socks5-tunnel  ->  SOCKS5 on loopback  ->  ArsPandCore tunnels
```

## Documents

| File | What it holds |
|---|---|
| `docs/ARCHITECTURE.md` | how the app is built: layers, files, the JNI bridge, threads, data flow, build chain |
| `docs/SERVER_API.md` | the sync API the app uses and how each field is used (the source of truth is MikroBase `docs/VPN_APP_API.md`) |
| `docs/UI_SPEC.md` | the design contract shared with the future iOS app: tokens, screens, texts, rules |
| `docs/ROADMAP.md` | what is done, what is open, known problems, the next tasks |
| `README.md` | build and CI instructions |

## The ecosystem (all under github.com/crazyfull)

| Repo | Visibility | Role |
|---|---|---|
| **ArsPandCore** | public or private (the owner switches it) | static core library + C API (`src/ArsPandCore.h`) + CLI. Dependencies: netRectorClient, RizWEB, patched BoringSSL. CI builds Linux/macOS/Windows (x86_64, arm64) and Android (4 ABIs). |
| **ArsPandServer** | public | the tunnel server (was `mux-tunnelServer`). Accepts any handshake, then the auth packet, then the mux. RADIUS (libEZRadius) will be added later. |
| **netRectorClient** | public | portable poll-based network library used by the core (sockets, TLS wrapper). |
| **RizWEB** | public | HTTP client used by the core's `AuthClient`. |
| **netRector** | public | the Linux epoll library (the server side uses it). |
| **MikroBase** | public | the panel (MikroTik user management). `docs/VPN_APP_API.md` defines the API this app calls. |
| **ArsPand-Android** | private | this repo. |

ArsPandCore and this app depend on one **patched BoringSSL** (adds `SSL_set_record_protocol_version` and
`TLS_CL_VERSION`). ArsPandCore applies the patch itself during its build; this app never builds BoringSSL.

## Rules the owner has set (follow them)

1. **UI rules:** no blue anywhere; the server's address, port, protocol and SNI are private and never shown, logged in
   the UI or copied; the app name and icon live in one place each; English and Persian (RTL) strings together.
2. **Reply language:** the owner writes Finglish (Persian in Latin letters) and wants replies in **Persian script**.
   Docs, README and code comments in the repos are **English**.
3. **GitHub Actions are manual** (`workflow_dispatch`) in every repo. Do not add push or PR triggers.
4. **The owner merges PRs himself.** Open a PR, never merge it. Work on a branch; `master` is the owner's.
5. Commit messages and PR bodies end with the attribution lines the session gives (Co-Authored-By and the session link).
6. Passwords are never logged, TLS verification is never disabled.
7. Do not reveal the owner's private data (email, addresses) in any file.

## Working in this repo

* **There is no local Android build in Claude's sandbox** (Google and Maven hosts are blocked). The only compile check of
  the app is **GitHub Actions** (about 12 minutes; read the log with
  `gh api repos/crazyfull/ArsPand-Android/actions/runs/<id>/jobs` before reporting success).
  **The owner's Actions quota is limited** (said on 2026-12-26): do not start a run unless he asks. He builds by hand. Say
  clearly in the report when the Kotlin code was not compiled.
* **ArsPandCore does build and test in the sandbox** (Linux): `cmake -S . -B <dir> -G Ninja -DARSPAND_BUILD_TESTS=ON`,
  `cmake --build <dir>`, `ctest --test-dir <dir>`. Do this for every core change.
* Two workflows: **Android APK** (`android.yml`, needs the secret `ARSPAND_CORE_TOKEN`, for a private core) and **Android APK
  (public core)** (`android-public-core.yml`, no token, for a public core). A new workflow file can only be run from Actions
  after it is on `master`.
* `gh` GraphQL may be blocked in the sandbox: open and read PRs with `gh api repos/<owner>/<repo>/pulls`.
* Start every change from a fresh `origin/master` on a new branch: the owner merges quickly and pushes his own commits
  (version bumps) in between.
* Quick JNI syntax check on the host: compile `app/src/main/jni/arspand_jni.cpp` with `g++ -fsyntax-only -fpermissive`
  with a stub `android/log.h`, the JDK's `jni.h` and `ArsPandCore/src` on the include path (the JDK's
  `AttachCurrentThread(void**)` differs from the NDK's `JNIEnv**`, hence `-fpermissive`).
* The `third_party/hev-socks5-tunnel` submodule is only a gitlink in the sandbox; `git status` shows it as deleted when
  the directory is absent. That is not a change; do not "fix" it.
* Check that every `R.string`, `R.plurals`, `R.drawable` used in Kotlin exists in both `values` and `values-fa` (there
  was a script for it; the rule is simple: same keys in both languages).
* A passing build is not a working VPN. Test on a device with a real account.

## The owner's habits and decisions

He reports problems as numbered lists, often with screenshots from his phone (a Galaxy S4, 360 dp wide, is the narrow test
case), and tests on a real device with a RADIUS server behind ArsPandServer. He raises the version in `version.properties`
himself: do not change it. Decisions already taken (details in `docs/UI_SPEC.md`; do not undo them without asking):

* The app follows the phone's light / dark theme. Greens `#3EA857`, Connect button `#409456`.
* Dates `2026-12-21`; sizes without trailing zeros (`1 GB`); durations in two units, no zero unit.
* A waiting plan allows Connect. A suspended account or no usable plan never reaches the server or RADIUS.
* The system VPN starts only after a tunnel is up, and stays up while a lost tunnel reconnects (no traffic outside it).
* Duration and traffic on the Connected page must match the server's (RADIUS) session.
* Retries of a lost tunnel: 5, 10, ... 30 s (in the core).
* Sign out keeps the server address. The keyboard closes when a form button is tapped.
* No sample text in the server field. No "disconnect to change the server" text. Copy logs lives in Settings (gear).

## Testing history worth knowing

* The first real device test failed with "tunnel connection closed while waiting for the answer to the login
  (error 110)" for every tunnel. The cause was an **old ArsPandServer** that did not know the auth step. With the
  new server it worked. If you see that log again, first check the server version.
