# ArsPand UI specification (Android and iOS)

The Android app (Jetpack Compose) and the iOS app (SwiftUI) must look and behave the same. This file is the shared
contract: tokens, screens, texts and rules. Change it first, then both apps.

## Rules

1. **No blue** anywhere. The palette is near-black graphite, green for "connected" and the Connect button, amber for warnings,
   red for errors and Disconnect.
2. **The server details are private.** The address, port, protocol and SNI of a server entry are never shown, logged in the
   UI, or copied to the clipboard. A server is shown by its name, a flag and the country code only.
3. **The name and the icon are placeholders.** The name lives in one place per app (Android: `app_name` in
   `res/values*/strings.xml`; iOS: the display name and `Localizable.strings`). The icon is `ic_shield` / one asset.
4. **The app follows the theme of the phone** (dark or light, the same layout and the same greens and reds). English and
   Persian (RTL) from the start. Texts come from string resources, never inline.
5. The password is never shown after it is entered, never logged, and stored only in the app-private store.
6. **Small screens first.** Every screen must work on an iPhone 6s (375 x 667 pt) and on a 360 x 640 dp Android phone: content
   scrolls, the main button (Connect / Disconnect / Sign in) never scrolls away, and sizes shrink when the screen is under
   700 dp tall.
7. **Errors are never hidden by the keyboard.** A message about a form sits between the fields and the button and scrolls
   itself into view.

## Tokens

| Token | Dark | Light |
|---|---|---|
| background | `#0C1014` | `#F3F4F6` |
| surface (cards, server card) | `#1B1E23` | `#FFFFFF` |
| account card / avatar circle | `#121C1E` / `#263230` | `#EAF4EE` / `#D3E9DA` |
| surface muted | `#262A30` | `#E8E9ED` |
| outline (dividers) / outline variant (card border) | `#2A2D32` / `#24282B` | `#C9CBD2` / `#E3E4E9` |
| selected server row | no fill, no border: a green bar and a check | the same |
| text | `#F3F3F5` | `#17181B` |
| text muted | `#A7AAAF` | `#666A73` |
| green (text, ring, dots, bar, check, primary) | `#3EA857` | `#3EA857` |
| connect button | `#409456` (white text) | `#409456` (white text) |
| disconnect button | `#C2454A` (white text) | `#C2454A` (white text) |
| traffic ring track | `#4A4A4F` | `#D9DBE1` |
| warning | `#E0A93B` | `#B7791F` |
| upload arrow | `#F5A524` | `#D97706` |
| error | `#EF6B6B` (container `#3F2124`) | `#C73E3E` (container `#FBE4E4`) |

The exact values are in `ui/Theme.kt`; keep this table equal to it.

**Narrow screens (360 dp wide, e.g. a Galaxy S4 at 1080x1920 / 441 ppi, and an iPhone 6s):** in a label + value row the label never wraps or shrinks (one line) and the value takes the rest, right aligned, and may wrap to a second line (so a long sentence such as "Starts when the current plan ends" never squeezes the label into a column). On Home, below 400 dp the account card uses a smaller avatar and puts the shared users as the people icon + number with the words under them, so the user name and the state stay whole. A server name and a reason in the sessions list ellipsize before anything else is cut.

**Formats (everywhere in the app, in both languages, Latin digits):** dates `2026-12-21` (year-month-day), with a time `2026-12-21 08:45`. Sizes have at most two decimals and no trailing zero (`1 GB`, `1.5 GB`, `12.34 GB`). Durations show the two largest units and leave out a unit that is zero (`2 days 11 hours`, `1 day`, `5 hours 3 minutes`).

Shape (small radii): cards 12 pt, server rows and the big buttons 10 pt, small elements 6-8 pt; cards have a 1 pt outline, no shadows. Server rows are 48 pt high (42 pt on small screens), always lower than the 56 pt Connect button. The traffic ring is thin (stroke = diameter / 16); on Home it is small (72 pt, 64 pt on small screens) with the "left" word in the ring color (green), on Usage it is 120 pt. Spacing: 20 pt screen
margin, 16 pt (12 pt on small screens) between cards, 16 pt inside cards. Type: the platform font; titles semibold; body
14-16 pt.

## Screens

### Loading (every start of the app that has a saved account)

- The app mark, a spinner and "Loading your account…" until the server has answered the first request (at most 15 s).
- If the server cannot be reached: a warning icon and the reason in words. **The page never closes by itself.** It has
  **Try again**; **with saved data** also **Continue with saved data** (the app opens with that data, the Home page keeps a
  "Could not refresh" line); **without saved data** also **Use another account**. If a later try succeeds, the app opens.
- A refused password goes straight to the Add account screen in re-auth mode.

### Add account (shown while there is no account, and again when the password is refused)

- Title and one-line subtitle. A two-segment control: **Manual** | **Import code**.
- Manual: Server (`host`, `host:port` or `https://host:port`; default port 443; **no sample text in the field**), Username,
  Password (show/hide; the keyboard's Done signs in). Button **Sign in**.
- Import code: a multi-line field for a Base64 JSON `{server, username, password[, seller]}`, a **Paste** button
  (reads the clipboard) and **Sign in**. A raw JSON is accepted too.
- A tap on **Sign in** (or on Change password) closes the keyboard first.
- Errors are shown in a red box **above the Sign in button** (never below it, the keyboard would hide it), in plain words:
  wrong user/password, account disabled, too many attempts, no network, server error. A server that needs a seller name opens
  a dialog asking for it.
- Re-auth mode (password refused by the server): the server and username are kept and shown, only the password is asked.
  **Use another account** clears everything.

### Home (not connected)

Scrolling content with the **Connect** button pinned to the bottom of the screen:

1. Header: the app mark, the name with the app version under it, and a gear (Settings) and a bell with a red dot while there is a notice the user has not opened yet (opening them clears the dot for good, also after a restart; the opened ids are kept on the phone per account). The gear opens
   **Settings**: app version, core version and **Copy logs** (the diagnostic log for support; it holds no password). New settings go there.
2. **Notice banner, first below the header:** the newest notice (title and first line); tapping opens a dialog with all notices
   in the Markdown subset of the API. Showing them reports them as seen.
3. Account card (a slightly green card): a green-tinted circle with a green person icon, the username in bold, the state with a dot, a thin vertical line, and the people icon with "N Shared users". The state text has the color of its dot and the same size as the "Shared users" words (body small on narrow phones). The state is **Active account**
   (green) only when the account is enabled **and has an active plan**; otherwise **Plan ready** (green; a plan waits and starts with the connection), **No active plan** (red) or **Suspended** (red).
4. Plan card: plan name, "Expires in N days" (or Expired / waiting / no time limit), the end date and time, and a ring with the
   traffic left in the middle (green; amber under 25%, red under 10% or when expired).
5. Warning cards: account suspended; **"Your plan has expired"** (short, no "may not work").
6. Servers: **one card** with a muted "Server" title (and the refresh icon) and the rows between thin lines. A row is the name, then the flag (a **globe** drawn as an icon when the server has no country) and a slot for the check. The selected row has **no background and no border**: a 3 pt green bar on the card's edge and a green check at the end. The old stacked-servers icon is not used anywhere. Selecting
   stores the choice. The list is locked while connecting (no explanation text). A refresh button syncs the account again.
7. Connect button (green, rounded rectangle): **Connect**. While connecting it is an **outlined green** button with a spinner and "Connecting…" (a tap cancels) and, under it, the core's own schedule: **"Next try in N s"**, or "Trying now…" while an attempt runs (from `arspand_core_next_retry_ms`). When disabled it is the same green, faded (never grey: grey is the selected-row look). **It is disabled without
   an enabled account and a plan that is active or waiting; with neither, the app asks the server again every 30 s, so a plan added in the panel unlocks the button without a manual refresh.** A failure shows one line in red under the button.

### Connected (Home while the VPN is connected)

Scrolling content with the red **Disconnect** button pinned to the bottom:

- The big green shield with a check mark, and "Connected" under it.
- A card with: **Server** (name and flag), **Account** (username), **Duration** (`00:12:34`); a divider; then **Downloaded**
  (green arrow) and **Uploaded** (orange arrow) of this connection.
- The bottom bar stays; the other tabs work as usual.

### Usage

- Traffic card: ring plus Used, Remaining, Total (or Unlimited).
- Time left, and the download / upload limits when the plan has them.
- **Sessions**: the user's connections, newest first, one card with rows: start time and duration (green dot + "Online now" for
  an active one), download / upload with the arrows, and why it ended in words. Loaded when the screen opens; a refresh icon in the
  header; **Show more** for older pages; a spinner while loading; an error card with **Try again**; an empty state when there are none.

### Plans

Every plan of the account, active first: name, status chip (Active green, Waiting amber, **Expired red**), traffic as
**"used of total used"** with a thin bar (the same for an expired plan), valid-for, started, and for an active plan **"Time left: 2 days 11 hours"** (not the end date); an expired plan shows when it expired.

### Account

Only what belongs to the signed-in user: avatar, username, the account state (as on Home), shared users, the current plan, and
**Sign out** (confirmation dialog). **Change password** opens a page of its own, drawn outside the tab bar with the status-bar / keyboard insets of the sign-in screen (back arrow): Current password, New password, Repeat (one Show/Hide toggle for all three), the message between the fields and the button (never behind the keyboard), the button with a spinner. The current password is checked on the phone; 4 to 64 characters; the two new ones must match and differ from the current one. Success: a dialog says the VPN was disconnected. No app info, no refresh button, no diagnostics.

### Navigation

Bottom bar with four tabs: Home, Usage, Plans, Account. The selected tab has a muted-surface indicator, not a colored one.

## Behaviour both apps share

- Every time the app comes to the foreground it syncs the account (the core also syncs on a timer from the server's
  `refreshIntervalSeconds`).
- A refused password (`invalid_credentials` on a refresh) disconnects the tunnel, deletes the saved data, keeps the
  server and username and returns to the Add account screen in re-auth mode.
- A disabled account keeps its data, shows **Suspended** (red) and the warning card, cannot connect, and a running tunnel is
  stopped. The app asks the server again every 30 s while Connect is unavailable.
- The system VPN is switched on only after a tunnel is connected. Duration and traffic are those of the server's session: a short drop continues them; a disconnect by the server or
  an outage of 60 s or more restarts them at zero.
- Sign out keeps the server address for the next sign-in.
- The screen on/off state is passed to the core, which opens `maxTunnels` tunnels with the screen on and `minTunnels`
  with the screen off.
- DNS: the core uses the `settings.dns` of the server for its own name resolution; the tunnel's DNS inside the VPN is
  the app's job (Android: `198.18.0.2` mapped by the tunnel; iOS: the same in `NEPacketTunnelNetworkSettings`).
