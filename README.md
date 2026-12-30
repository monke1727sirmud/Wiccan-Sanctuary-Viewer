# Wiccan Sanctuary 0.5.1

An OpenSimulator viewer for Android, for the Elysium Isles grid.

## Version notes

### 0.5.1 — Inventory fetch fallbacks (current)
- Fixes the 0.5.0 inventory fetch with fallbacks and plain errors that name the failing stage.
- Fetch order: FetchInventoryDescendents2 capability, then the older WebFetchInventoryDescendents name OpenSim also registers.
- A folders-only retry runs when an answer is too large to read.
- Redirects are followed and keep the method and body, except a 303 reply, which becomes a GET. Reads use a longer timeout.
- The older UDP FetchInventoryDescendents route (Low 277/278, split replies merged) is the next fallback.
- Last is a clearly labelled folder-names-only view from the login skeleton. It names the failing stage in plain words ("didn't offer inventory fetching", "didn't answer", "refused", "answer couldn't be read", "too large") and offers Retry.
- Items are never invented. An unknown item count never reads as zero.
- Everything else is kept. The live fetch is still not proven until checks on the phone show your own folders.

### 0.5.0 — Real inventory, read-only
- The Flutter Inventory & settings panel shows your real top-level folders with counts.
- Tap a folder to open its subfolders and items. Names and plain-words types only, never UUIDs. Back returns.
- Search filters the folder you are looking at.
- Loading, empty-folder and error-with-Retry states use plain words.
- Folders are fetched lazily, one at a time, through the FetchInventoryDescendents2 capability, using the folder skeleton from the login reply.
- Very large folders show the first 1,000 rows and say so.
- Browsing is read-only: wearing, rezzing, moving and deleting are not built yet.
- Logout clears the inventory from the app.
- Everything else is kept.
- On the phone, the fetch failed live with "Could not fetch your inventory from the grid" and Retry. Login, chat, private messages, Friends (now 22), both panels, Status and Logout were correct. One generic message hid the failing stage.

### 0.4.2 — Private message delivery fix
- Fixes private message delivery for real.
- 0.3.1 was proven live. The IM construction and dispatch code in 0.4.0 and 0.4.1 was byte-identical; only the toolchain, password field and Flutter embedding had changed.
- The missing parts were reliability steps. Reliable outbound packets were one UDP shot, inbound acks were stripped and ignored, and nothing was retransmitted. One lost datagram silently ate an IM round trip while local chat kept working. AgentThrottle was never sent.
- Unacked reliable packets now retransmit with the same sequence number and the resent flag until the sim acks them. Appended-ack trailers and PacketAck packets are parsed.
- AgentThrottle is sent after CompleteAgentMovement.
- If a self private message does not return in 30 seconds, the waiting note says so plainly and gives a next step. No fake delivered line is shown.
- Everything else is kept.
- Proven live: "You → Myself" once, delivered "Example Avatar" line exactly once, waiting note gone, one Say echo, Friends 21, both panels and Status shown.

### 0.4.1 — Private message visibility fix
- Fixes a visibility fault. An audit found no drop in the private-message path: still Low 254, fresh random message ID per send, and the sent record never suppresses the delivered copy.
- The delivered line was below the fold. Private messages sat under the whole Local chat list on one scrolling page.
- Each log now sits directly under its own input and shows the newest lines. A new private line scrolls into view. A message to yourself shows a plain waiting note until the grid delivers it back.
- Everything else is kept.
- Proven on the phone for layout only: logs under their own inputs, one Say echo, waiting note visible. The delivered private line still did not arrive. Delivery was really broken in 0.4.x, and the 0.4.1 audit conclusion was incomplete.

### 0.4.0 — Flutter panel embedded
- Completes Stage 3. The Flutter Inventory & settings panel is embedded as an add-to-app module and opens from the Panels tab.
- This needed a deliberate toolchain upgrade: Gradle 9.5, AGP 9.3.1, Kotlin 2.4.20, compile/target SDK 36 and NDK 28.2.
- Inventory is not fetched from the grid yet. The panel says so and shows no fake items. Its settings are local to the panel only.
- Everything proven in 0.3.1 is kept.
- Proven live: both states, React kept, one Say echo, Logout tapped and Panels back to Not logged in. Fault: Chat showed "You → Myself" without the delivered private line.

### 0.3.1 — Duplicate echo fix
- Fixes duplicate echoes. The sim resends reliable chat/IM packets until acked, and acks only piggybacked on AgentUpdate about once a second. Each packet arrived twice and both copies showed.
- Acks now go out promptly as PacketAck.
- Each inbound packet is processed once per circuit by sequence number. Duplicates are still acked.
- Private messages are also deduped by message ID. Saying the same line twice on purpose still shows twice.
- Flutter wording catches up: the panel is built and tested, and embedding is the next step.
- Everything else is kept.
- Proven live: one Say, one grid echo; one private message, one delivered line; HUD lines once each.

### 0.3.0 — Stage 3 panels
- Adds a Panels tab (six tabs now).
- Profile & help (React) opens live inside the app. It shows your avatar name, grid name and friends counts (names and counts only, never UUIDs), plus plain help for login, chat, friends, add friend and logout.
- The Flutter inventory & settings panel source is upgraded and ready, but not embedded yet. The Panels tab says so in plain words (see Honest limits).
- Everything proven in 0.2.4 is kept.
- Proven live: Not logged in before login; avatar, grid and friends count after. Fault: too many echoes. One Say showed "You (sent)" once and the grid echo twice. A self private message did the same, and object/HUD lines repeated exactly.

### 0.2.4 — Search fix
- Searches the grid's AvatarPickerSearch capability first. OpenSim answers this route with a definite result, including "nobody matched".
- Keeps the UDP avatar picker as fallback.
- Matches UDP replies by QueryID alone.
- Add a friend explains itself in numbered steps. Send friend request stays disabled until a name is selected.
- Everything else is kept.
- Proven live: search found the person, the request was sent and shows as offer pending, local chat echoes, and private messages are delivered by the grid.

### 0.2.3 — Add friend by name
- Adds Add friend by name: search for a person on the Friends tab and send a friend request.
- Fixes the ImprovedInstantMessage message number to Low 254. It was 7 (SubscribeLoad), so the sim ignored our IMs and friendship dialogs, and inbound IMs were dropped. The self-IM line seen before was only the app's own local record.
- On the phone, login, Friends and Status were fine. A partial-name search got only "No answer from the grid". The UDP avatar picker gives no definite empty answer on OpenSim, so no-match and no-answer looked the same.

### 0.2.2 — Local chat fix
- Fixes local chat. The grid null-terminates chat names and messages, and the strict chat check rejected them.
- Outbound packets are no longer zerocoded. A zerocoded packet carrying appended acks can be mangled by the sim.
- Appended ack numbers are now big-endian, as the packet layout specifies.
- Fixes the squeezed Logout and Remove buttons.
- Stops hypergrid friend names showing a grid address.
- Stage 2 proven live: login, local chat echo, Friends and Status on the phone.

### 0.2.1 — Login crash fix
- Fixes the 0.2.0 login crash and login.
- Friends and private messages proven live on the phone.
- Local chat Say did not appear.

### 0.2.0 — Stage 2
- Adds real grid login, local chat, private messages and the friends list for Elysium Isles.

### 0.1.0 — Stage 1
- Skeleton that builds and opens. Proven on the phone 2026-12-27.

## Architecture — one job per stack

| Stack | Job | Stage 3 state |
|---|---|---|
| Kotlin + Jetpack Compose | Main Android app: Login / Chat / Friends / Panels / World / Status tabs | Built into the APK; login, chat, IM, friends and panels are live |
| C/C++ (JNI) + GLSL | Native core: LLUDP zerocoding, shader effects | Built into the APK; inbound zerocoding decoded in the native core, Status tab runs the shader check |
| C# + Unity | 3D world rendering (Unity as a library, later) | C# source + bridge contract in `unity/` — **not compiled yet** (Unity is not installed in the build environment) |
| Dart + Flutter | Companion panels: inventory, settings | **Live in the app** since 0.4.0: Panels tab → Inventory & settings, embedded add-to-app module in `flutter_module/`; real inventory fetched read-only since 0.5.0, fetch fallbacks 0.5.1 (see Honest limits) |
| TypeScript + React | Web panels: profile, help | **Live in the app** since 0.3.0: Panels tab → Profile & help, in a locked-down WebView showing only the bundled page |

All modules talk to the Kotlin shell through the small JSON bridge in
`docs/bridge-contract.md`. Passwords never cross any bridge and are
never stored.

## What the app does

- **Login** to Elysium Isles (grid shown by name only; no network
  address appears anywhere on screen). First/Last/Password start
  empty, **Show password** starts unticked. Because this grid logs
  in over http, not https, the app warns you and asks you to
  confirm before anything is sent. Cleartext http is permitted by
  the network security config for this grid host only; everything
  else stays https-only. The password is cleared after a
  successful login and is never stored or logged.
- **Chat**: Say (local chat, send and receive) and private
  messages — to yourself by default, or to a friend you tap on
  the Friends tab. Each log sits directly under its own
  input and shows the newest lines, so the latest line is
  visible without hunting; a new private line scrolls into
  view, and a message to yourself shows a waiting note
  until the grid delivers it back. Emoticons and `:shortcodes:` convert on send;
  URLs are never touched. Say/IM before login refuse plainly with
  "Log in first".
- **Friends**: every friend listed whether online or offline,
  online first then offline alphabetical, **names only — never
  UUIDs**. Names still resolving show numbered "Loading…"
  placeholders. The header count always matches the rows. Tap a
  friend to select them, then Message / Accept / Decline / Remove.
- **Add a friend** (0.2.3, search fixed in 0.2.4): on the
  Friends tab, follow the numbered steps shown there: type
  part of a name, tap **Search**, tap their name in the
  results, then **Send friend request** (disabled until a
  name is selected) and confirm. Searching is safe -- it
  only asks the grid for matching names (the
  AvatarPickerSearch capability, with the UDP avatar picker
  as fallback) and sends no request. "No one found with
  that name" means the grid answered and nobody matched;
  "No answer from the grid" means it did not answer. Results show **names only, never UUIDs**,
  with a count; people who are already your friend, who already
  sent you a request, who you already sent a request to, and
  yourself are marked as such and cannot be added again. Tap a
  name, tap **Send friend request**, and confirm. **Sending a
  request really sends it.** It says "Friend request sent to
  Name. They still have to accept it." -- they are not your
  friend until they accept. If someone sends you a request, it
  appears at the top of the app and in Private messages, and
  Accept / Decline on the Friends tab work on it.
- **Logout**: always-visible Logout button on every tab. It closes
  the circuit, clears session, password, chat and friends, and is
  safe to tap twice. Presence may take a minute or two to clear
  after logout, so an immediate re-login can fail once — wait,
  then try again.
- **Panels** (0.3.0): **Profile & help (React)** opens the
  bundled React panel inside the app. It shows your avatar
  name, grid name and friends counts when logged in, or
  **Not logged in.** before login and after logout — names
  and counts only, never UUIDs, network addresses or your
  password — plus plain help. The WebView can only show
  the bundled page; it loads nothing from the network.
  **Close** (or the phone Back button) returns to Panels.
  **Inventory & settings (Flutter)** (0.4.0) opens the
  embedded Flutter panel inside the app. It shows
  **Not logged in.** before login and after logout, or
  your avatar name, grid name and friends counts when
  logged in — names and counts only, never UUIDs,
  network addresses or your password. Since 0.5.0 the
  Inventory section shows your **real inventory**,
  fetched from the grid one folder at a time: top-level
  folders with counts, tap a folder to open its
  subfolders and items (names and plain-words types
  like object, clothing, notecard, script, texture,
  sound, landmark, gesture), **Back** to return, and
  **Search this folder** to filter by name. It says
  "Fetching your inventory…" while loading, "This
  folder is empty." for an empty folder, and offers
  **Retry** with a plain stage-specific message if
  fetching fails (didn't offer / didn't answer /
  refused / couldn't be read / too large). If only
  folder names could be fetched it says so plainly
  ("Folder names only") instead of inventing items. Very large folders show the first 1,000 rows
  and say so. Browsing is **read-only for now**: you
  can look, but not wear, rez, move or delete anything
  yet. Its settings (larger panel text, show help
  tips) change that panel only. **Close** (or the phone
  Back button) returns to Panels. If the panel cannot
  open, a plain message says so and the app stays open.
- **Status** still shows the native core version and shader check.
  **World** is still a labelled placeholder.

## Stage plan

1. **Stage 1 (0.1.0)** — skeleton that builds and opens. Proven on
   the phone 2026-12-27.
2. **Stage 2 (0.2.0; crash fix 0.2.1; local-chat fix 0.2.2,
   proven live; Add friend by name 0.2.3, search fix 0.2.4,
   proven live)** — real grid login, local chat, private
   messages, friends list, add friend by name.
3. **Stage 3 (0.3.0; duplicate-echo fix 0.3.1, proven
   live; Flutter embedding 0.4.0, proven live;
   private-message visibility fix 0.4.1;
   private-message delivery fix 0.4.2, proven live;
   real read-only inventory fetch 0.5.0, fetch
   fallbacks 0.5.1 — this build)** — Panels
   tab with the React profile & help panel live in the
   app (proven live in 0.3.0) and the Flutter inventory
   & settings panel embedded in the app (proven live
   in 0.4.0).
4. **Stage 4** — embed the Unity 3D world with C/C++ + GLSL effects.

## Test it on your phone (exact steps)

**Privacy first:** your inventory will show your
folder and item names, so check it somewhere private.
Keep **Show password** unticked, and never share your
password with anyone.

1. If you are still logged in on 0.5.0, tap **Logout**
   first and wait a minute or two so the grid clears
   your presence.
2. Copy `wiccan-sanctuary-0.5.1.apk` to your phone and
   tap it. It installs **over** 0.5.0 (same app, newer
   version); tap **Install** / **Update** if asked. It
   is a big download again because the Flutter panel
   lives inside it.
3. Open **Wiccan Sanctuary**. Check first: the title
   reads **Wiccan Sanctuary 0.5.1**, First name, Last
   name and Password are empty, **Show password** is
   unticked, a **Logout** button reads on one line at
   the top, and all six tab labels are readable, none
   squeezed.
4. Log in. Read the http warning and tap **Log in
   anyway** only on a network you trust. It should say
   **In world.** and the password field should be empty
   again. Keep **Show password** unticked.
5. Tap **Panels**, then **Open inventory & settings**.
   It should say **Signed in as Example Avatar on
   Elysium Isles**, then **Fetching your inventory…**
   briefly, then your real top-level folders with a
   counts line (for example "12 folders, 3 items") —
   names only, **no UUIDs**. Check the top-level
   folders and their names.
   If it shows "Folder names only" or a plain error
   with **Retry** instead, note that exact
   wording -- it now names the failing stage.
6. Tap one folder that has things in it. Its
   subfolders and items should list with plain-words
   types (object, clothing, notecard, and so on).
   Check the contents and their names. Then tap **Back to My
   Inventory** and check the top level returns. Close
   the panel.
7. Tap **Chat**. Send ONE Say line and ONE private
   message to yourself, once each. Correct is exactly
   one grid echo and exactly one delivered private
   line, waiting note gone.
8. Tap **Friends**. The header count should match the
   friend lines shown (22 friends at the last test),
   names only, no UUIDs.
9. Tap **Status** — it should show
   `Native core: wiccan-core 0.5.1`, `ok` for both
   shader files, and the Flutter panel live with real
   inventory fetched read-only.
10. Tap **Logout** last. It should say **Logged out**
    with the minute-or-two presence note, and
    **Panels → Open inventory & settings** should say
    **Not logged in.** again, with no inventory shown.
11. Check whether every step matched, including the
    inventory in steps 5 and 6. If anything fails,
    the app should stay open and show a plain message.
    Note that exact message wording — and keep
    **Show password** unticked and your password to
    yourself.

## Build it yourself

Needs JDK 17, the Flutter SDK (3.50.4), Android SDK
platform 36, build-tools 36.0.0, NDK 28.2.13676358 and
CMake 3.22.1. First create `local.properties` in this
folder with your own paths (it is not included in
the repository):

```
sdk.dir=/path/to/android-sdk
flutter.sdk=/path/to/flutter
```

Then fetch the Flutter packages once — this also
generates the embedded module's Android library under
`flutter_module/.android/` — and build the app:

```
cd flutter_module && flutter pub get && flutter analyze && flutter test && cd ..
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Native core host test (any C++17 compiler):

```
sh native-tests/run.sh
```

Web panels (Node 18+):

```
cd web && npm install && npm run typecheck && npm test && npm run build
```

## Privacy and copyright

See the [Privacy Policy](PRIVACY.md): the developer does not
collect, sell, or share your personal data, and the app has no
analytics, advertising, or tracking. Copyright © 2026 Mael.
All rights reserved. See [COPYRIGHT.md](COPYRIGHT.md).

## Honest limits

- Stage 2 and Add friend by name were proven live on the
  phone in 0.2.4 (login, local chat echo, real private
  messages, Friends, search, friend request sent).
- The React Profile & help panel was proven live on the
  phone in 0.3.0: Not logged in before login, then
  avatar/grid/friends count after login, names and counts
  only, no UUIDs.
- The duplicate-echo fix was proven live on the phone
  in 0.3.1: one Say, one grid echo; one private
  message, one delivered line; HUD lines once each.
- The Flutter panel is **embedded in the app since
  0.4.0** (add-to-app module), after the deliberate
  toolchain upgrade to Gradle 9.5, AGP 9.3.1, Kotlin
  2.4.20, compile/target SDK 36 and NDK 28.2. It was
  **proven live on the phone in 0.4.0**: Not logged in
  before login, signed in with friends count after,
  honest inventory wording, toggles, React panel kept,
  one Say echo, and Logout returning Panels to
  Not logged in. Its settings are local to the panel
  only and reset each time it opens.
- The 0.4.1 private-message visibility fix (each log
  under its own input, newest lines, scroll into view,
  waiting note) was proven live on the phone for layout,
  but the delivered private line still did not arrive:
  the 0.4.1 audit conclusion was incomplete.
- The 0.4.2 private-message delivery fix (retransmit
  unacked reliable packets until acked, parse inbound
  acks, send AgentThrottle, plain still-waiting wording
  after 30 seconds) was **proven live on the phone**:
  both private lines exactly once, waiting note gone,
  one Say echo, Friends 21, both panels, Status ok.
- The 0.5.0 real inventory fetch **failed live on the
  phone** ("Could not fetch your inventory from the
  grid" with Retry; everything else in 0.5.0 was
  correct, Friends now 22). The 0.5.1 fix adds the
  fallback order and stage-specific plain errors
  described above (second capability name, folders-only
  retry, redirect following, longer read timeout, UDP
  route, labelled skeleton-only view). It is **not
  proven live until checks on the phone show your own
  top-level folders and one folder's contents**, or the
  exact stage wording if it still fails. Automated
  proof is fixture-based parsing, fallback-flow and
  widget tests only; the fetch cannot be live-tested
  without a grid login. Browsing is
  read-only: wearing, rezzing, moving, renaming, giving
  and deleting are not built yet, and the library
  inventory is not shown.
- The Unity (C#) code is still source only, not compiled
  or run anywhere yet.
- Friend name lookup tries CAPS GetDisplayNames and UDP
  UUIDNameRequest; if the grid offers neither for a friend, that
  line stays "Loading…" rather than ever showing a UUID.
- Search tries the AvatarPickerSearch capability first and
  the UDP avatar picker as fallback; if neither answers it
  gives "No answer from the grid — try again" and the app
  stays open.
- The avatar does not walk yet and there is no 3D world in this
  stage; AgentUpdate keeps the circuit alive only.
- The GLSL check is still a source sanity check, not a full GPU
  shader compile; that comes with the world stage.
