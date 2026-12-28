import { strict as assert } from "node:assert";
import { test } from "node:test";
import {
  APP_TITLE,
  APP_VERSION,
  DEFAULT_PANEL_STATE,
  HELP_SECTIONS,
  WEB_PANELS,
  buildPanelsReadyMessage,
  parsePanelState,
  profileLines,
  readMessageType,
} from "./status";

test("title is name and version", () => {
  assert.equal(APP_VERSION, "0.5.1");
  assert.equal(APP_TITLE, "Wiccan Sanctuary 0.5.1");
});

test("both web panels are listed once and live", () => {
  assert.deepEqual(
    WEB_PANELS.map((panel) => panel.name),
    ["Profile", "Help"],
  );
  for (const panel of WEB_PANELS) {
    assert.ok(panel.state.includes("Live in the app"));
  }
});

test("ready message carries its type", () => {
  assert.equal(readMessageType(buildPanelsReadyMessage()), "web.ready");
});

test("unknown shapes read as null", () => {
  assert.equal(readMessageType('{"other":1}'), null);
  assert.equal(readMessageType("[1,2]"), null);
  assert.equal(readMessageType("not json"), null);
});

test("logged-in panel state parses and shows profile lines", () => {
  const state = parsePanelState({
    version: "0.5.1",
    gridName: "Elysium Isles",
    avatarName: "Example Avatar",
    friendsCount: 21,
    onlineCount: 2,
  });
  assert.deepEqual(profileLines(state), [
    "Avatar: Example Avatar",
    "Grid: Elysium Isles",
    "Friends: 21 friends, 2 online",
  ]);
});

test("logged-out panel state says Not logged in with zero counts", () => {
  const state = parsePanelState({
    version: "0.5.1",
    gridName: "Elysium Isles",
    avatarName: null,
    friendsCount: 21,
    onlineCount: 2,
  });
  assert.equal(state.friendsCount, 0);
  assert.equal(state.onlineCount, 0);
  assert.equal(profileLines(state)[0], "Not logged in.");
});

test("bad panel state falls back to the logged-out default", () => {
  assert.deepEqual(parsePanelState(undefined), DEFAULT_PANEL_STATE);
  assert.deepEqual(parsePanelState("nope"), DEFAULT_PANEL_STATE);
  assert.deepEqual(parsePanelState(42), DEFAULT_PANEL_STATE);
  const state = parsePanelState({
    version: 7,
    gridName: "",
    avatarName: "   ",
    friendsCount: "21",
    onlineCount: -3,
  });
  assert.equal(state.version, APP_VERSION);
  assert.equal(state.gridName, "Elysium Isles");
  assert.equal(state.avatarName, null);
});

test("counts are clamped to whole non-negative numbers", () => {
  const state = parsePanelState({
    avatarName: "Ada Resident",
    friendsCount: 3.9,
    onlineCount: 99,
  });
  assert.equal(state.friendsCount, 3);
  assert.equal(state.onlineCount, 3);
  const nanState = parsePanelState({
    avatarName: "Ada Resident",
    friendsCount: Number.NaN,
    onlineCount: Number.POSITIVE_INFINITY,
  });
  assert.equal(nanState.friendsCount, 0);
  assert.equal(nanState.onlineCount, 0);
});

test("hostile names stay plain data in profile lines", () => {
  const hostile = '"><script>alert(1)</script>';
  const state = parsePanelState({
    avatarName: hostile,
    friendsCount: 1,
    onlineCount: 0,
  });
  // React renders these lines as text; the value is carried
  // verbatim as data and never interpreted as markup here.
  assert.equal(profileLines(state)[0], `Avatar: ${hostile}`);
});

test("help covers login, chat, friends, add friend and logout", () => {
  assert.deepEqual(
    HELP_SECTIONS.map((section) => section.title),
    ["Log in", "Chat", "Friends", "Add a friend", "Inventory", "Log out"],
  );
  const allSteps = HELP_SECTIONS.flatMap((section) => section.steps).join(
    "\n",
  );
  assert.ok(allSteps.includes("Show password"));
  assert.ok(allSteps.includes("Sending really sends it."));
  assert.ok(allSteps.includes("Log in first"));
  assert.ok(!allSteps.includes("://"));
});
