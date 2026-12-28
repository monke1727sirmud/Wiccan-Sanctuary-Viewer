# Wiccan Sanctuary — bridge contract

The Kotlin Android shell is the only main UI. Every other stack talks to
it through small JSON messages with a `"type"` field. No module gets its
own competing main screen.

| Message type | From → To | Meaning |
|---|---|---|
| `world.ready` | Unity (C#) → shell | Unity world loaded; carries `unityVersion` |
| `world.showPlaceholder` | shell → Unity (C#) | Show the placeholder world |
| `world.hide` | shell → Unity (C#) | Hide the world |
| `panels.ready` | Flutter (Dart) → shell | Companion panels loaded |
| `panels.state` | shell → Flutter (Dart) | Profile state for the panel (below) |
| `panels.inventoryFolder` | Flutter (Dart) → shell → Flutter | Fetch one read-only inventory folder by opaque handle (below) |
| `panels.showInventory` | shell → Flutter (Dart) | Show inventory panel |
| `panels.showSettings` | shell → Flutter (Dart) | Show settings panel |
| `web.ready` | React (TypeScript) → shell | Web panels loaded |
| `web.state` | shell → React (TypeScript) | Profile state for the panel (below) |

Rules:

- Passwords never cross any bridge and are never stored.
- Messages carry names and counts only — never credentials,
  UUIDs, network addresses, or capability URLs.
- Unknown message types are ignored, not treated as errors.

## React panel state (`web.state`, live since 0.3.0)

The React Profile & help panel runs in a locked-down WebView
on the Panels tab: bundled assets only, no external network
loads, navigation restricted to the bundled page. The shell
hands it one JSON object, assigned to
`window.__wiccanPanelState`, then fires a
`wiccan-panel-state` event. It re-sends on login, presence
changes, and logout.

```json
{
  "version": "0.5.1",
  "gridName": "Elysium Isles",
  "avatarName": "Example Avatar",
  "friendsCount": 22,
  "onlineCount": 0
}
```

`avatarName` is `null` and the counts are `0` when logged
out, so the panel says "Not logged in." Every string is
JSON-escaped by the shell (including `<`, `>`, `&` and line
separators) and rendered by React as text, never HTML, so a
hostile avatar name stays inert data.

## Flutter panel state (`panels.state`, live since 0.4.0)

The Flutter Inventory & settings panel is embedded in the
app (add-to-app module) and opens from the Panels tab in
its own activity. The shell passes the same names/counts
profile as intent extras; the panel reads it back over
the `wiccan_sanctuary/panels` method channel by calling
`getPanelState`, which returns one map:

```json
{
  "version": "0.5.1",
  "gridName": "Elysium Isles",
  "avatarName": "Example Avatar",
  "friendsCount": 22,
  "onlineCount": 0
}
```

`avatarName` is `null` and the counts are `0` when logged
out (including after Logout, since each open starts from
the extras the Panels tab passes then), so the panel says
"Not logged in." The panel calls `close` on the same
channel to return to Panels; the phone Back button does
the same. A missing channel or bad reply leaves the
panel on its honest logged-out default instead of
crashing.

## Flutter inventory fetch (`panels.inventoryFolder`, live since 0.5.0, fallbacks 0.5.1)

The panel fetches the real inventory read-only, one
folder at a time. It calls `getInventoryFolder` on the
same method channel with an opaque handle — never a
UUID — plus a retry flag:

```json
{ "folder": "root", "retry": false }
```

`folder` is `null` or `"root"` for the top level, or a
handle from a previous reply (`"folder-3"`). The shell
maps handles to internal folder IDs, fetches that folder
from the grid (FetchInventoryDescendents2 capability,
then WebFetchInventoryDescendents, then the UDP
FetchInventoryDescendents route, then a clearly labelled
folder-names-only view from the login skeleton; the seed
capability and every ID stay inside Kotlin),
and replies with names, plain-words types and counts
only:

```json
{
  "status": "ok",
  "folderName": "My Inventory",
  "folders": [
    { "handle": "folder-1", "name": "Objects", "subfolderCount": 2 }
  ],
  "items": [
    { "name": "Welcome Note", "type": "notecard" }
  ],
  "folderCount": 1,
  "itemCount": 1,
  "shownCount": 2,
  "totalCount": 2,
  "truncated": false,
  "itemsKnown": true,
  "note": "",
  "message": ""
}
```

When only folder names could be fetched, `itemsKnown`
is `false` (the item count is unknown, never a real
zero) and `note` says so plainly with Retry offered.
Failures reply `status: "error"` with a plain
stage-specific `message` (no address or ID in it:
didn't offer fetching / didn't answer / refused /
answer couldn't be read / too large) and the panel
offers Retry,
which re-asks with `retry: true` to skip the shell's
per-folder cache. Very large folders show at most 1,000
rows with `truncated: true` and the real counts, and the
panel says so. Logout clears the shell's inventory
store, so a fetch after logout reads as not logged in.
Browsing is read-only: no message on this bridge can
wear, rez, move, rename, give or delete anything.

## Stage state

- React (TypeScript): **live in the app** since 0.3.0
  (Panels tab → Profile & help).
- Flutter (Dart): **live in the app** since 0.4.0
  (Panels tab → Inventory & settings, embedded
  add-to-app module in `flutter_module/`).
- Unity (C#): source and contract only; embedding lands in
  the world stage.
