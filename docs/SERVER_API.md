# Server API as the app uses it

Source of truth: MikroBase `docs/VPN_APP_API.md`. The core (`AuthClient`) makes the call; the app reads the result through
`arspand_auth_data_json`. This file only records how the app uses each part.

## Request

`POST https://<server>/api/client/v1/sync` with `{"username","password","etag"?,"seller"?,"platform"?,"osVersion"?,"appVersion"?,"coreVersion"?}`. `server` is what the user
types: `host`, `host:port` (default 443) or `https://host:port/path`. The core verifies the TLS certificate; the password
is never logged. Redirects are not followed.

Optional fields that tell the panel who asks (also sent with `notices/seen`): `platform` (`"android"`), `osVersion`
(`"Android 14 (API 34)"`), `appVersion` (the app's `versionName`, e.g. `"0.1.0"`) and `coreVersion` (the ArsPandCore inside the
app, added by the core itself, e.g. `"1.0.0"`). The same data is in the request header `User-Agent: ArsPand/0.1.0 (android;
Android 14 (API 34)) core/1.0.0`. The app sets the first three once with `arspand_auth_set_client_info`. The panel documents and counts them
(MikroBase `docs/VPN_APP_API.md`, "Client info"); an older server ignores them.

## Result codes (`arspand_auth_*` callbacks)

| Code | Meaning | App behaviour |
|---|---|---|
| OK | signed in or refreshed | publish the snapshot |
| INVALID_CREDENTIALS (401) | wrong user or password | at sign-in: show the error; on a refresh: stop the tunnel, delete data, keep server and username, show the re-auth screen |
| ACCOUNT_DISABLED (403) | account disabled | keep the data, show Suspended (red) and the warning card, Connect disabled, stop the tunnel |
| SELLER_REQUIRED (409) | the panel needs a seller name | ask for it in a dialog, sign in again with `seller` |
| TOO_MANY_ATTEMPTS (429) | rate limit | say so, no automatic retry loop |
| BAD_REQUEST, SERVER_ERROR, NETWORK_ERROR | transient | keep the old data, show "could not refresh" |

## `data` fields

* `etag`, `serverTime` (Unix seconds; the app uses `max(serverTime, now)` for "is this notice still valid"),
  `changed` (false = nothing new, the core keeps the old data).
* `account`: `username`, `enable`, `sharedUsers`, `profiles[]` (`id`, `profileId`, `name`, `nameForUsers`, `status`
  = active | waiting | expired, `assignedAt`, `startedAt`, `expiresAt`, `endedAt`, `remainingSeconds` (-1 unlimited),
  `validitySeconds`, `totalLimit`, `totalRemaining`, `downloadLimit/Remaining`, `uploadLimit/Remaining`, `rateLimit`,
  `rateUpload`, `rateDownload`). The app shows `nameForUsers` when it is set.
* `settings`: `dns` (used by the core for name resolution; empty = system), `refreshIntervalSeconds` (the core's timer).
* `configs[]`: `id`, `name`, `host`, `port`, `country`, `protocol` (tcp | tls), `sni`, `header` (Base64 raw handshake),
  `udpOverTcp`, `minTunnels`, `maxTunnels`. **Only `id`, `name`, `country` reach the UI.** The rest is used by the core
  when the app calls `coreCreate(auth, configId, ...)`.
* `notices[]`: `id`, `title`, `body` (Markdown subset: headings, bold, italic, strike, code, links http/https/tg/mailto,
  bullets, quotes), `format`, `direction` (auto | ltr | rtl), `maxViews`, `endsAt`. Showing a notice is reported with
  `arspand_auth_mark_notices_shown` (the server counts views against `maxViews`).

Unknown fields are kept in the raw JSON, so a new server field needs no new core.

## Sessions and password (MikroBase `docs/VPN_APP_API.md` sections 5a and 5b)

**`POST sessions`** (the Usage tab): `{"username","password","limit","before","seller"?}`; the app asks for 30 per page. The answer
is `{"ok":true,"data":{"serverTime","nextBefore","sessions":[{"id","active","startedAt","endedAt","durationSeconds","framedIp",
"downloadBytes","uploadBytes","terminateCause"}]}}`, newest first. `nextBefore` is `0` on the last page, otherwise it is sent as
`before` for the next (older) page (never computed by the app). The app calls it **only when the Usage screen opens** (or the
user taps the refresh icon / "Show more"), never in the background and never as part of a refresh. Nothing is saved. A `401` here
asks for a sync (the same rule as 7.3 of the API document).
The row shows: start time, the duration (or "Online now" for `active`), download / upload and the `terminateCause` in words
(`User-Request` Disconnected, `Session-Timeout` / `Idle-Timeout` Timed out, `Lost-Carrier` / `Lost-Service` / `NAS-Error`
Connection lost, `Admin-*` Reset by the provider; an unknown code is not shown).

**`POST password`** (Account tab -> Change password): `{"username","password":<saved>,"newPassword","seller"?}`.
* The app asks for the current password and compares it with the **saved** one on the phone (a typo never reaches the server),
  checks 4 to 64 characters and the repetition of the new one, and sends the saved password as the old one.
* `200`: the core uses the new password at once; the app **saves it first of all** and stops the VPN (the tunnels log in with the
  password; connect again to use the new one). Other devices get `401` on their next sync and ask for the new password.
* `400 weak_password`, `429`, `403`, `401` (the saved password is no longer valid: a sync follows and the app asks for a
  password) as in the API document.
* No answer (timeout): the core asks the server with the **new** password (a sync with the etag): `200` = it was changed (Ok),
  `401` = not changed (network error), no answer again = **unknown** (`ARSPAND_PASSWORD_UNKNOWN`): the old password stays; the
  dialog says so, and a later `401` of a sync leads to the "enter your password" screen where the new one is typed.
