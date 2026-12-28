export interface WebPanelInfo {
  name: string;
  job: string;
  state: string;
}

export const APP_VERSION = "0.5.1";
export const APP_TITLE = `Wiccan Sanctuary ${APP_VERSION}`;

export const WEB_PANELS: WebPanelInfo[] = [
  {
    name: "Profile",
    job: "Avatar profile panel",
    state: "Live in the app: Panels tab, Profile & help (React)",
  },
  {
    name: "Help",
    job: "Help and about panel",
    state: "Live in the app: Panels tab, Profile & help (React)",
  },
];

/**
 * State the Kotlin shell passes to this panel. Names and
 * counts only — never UUIDs, network addresses, capability
 * URLs, or the password.
 */
export interface PanelState {
  version: string;
  gridName: string;
  avatarName: string | null;
  friendsCount: number;
  onlineCount: number;
}

export const DEFAULT_PANEL_STATE: PanelState = {
  version: APP_VERSION,
  gridName: "Elysium Isles",
  avatarName: null,
  friendsCount: 0,
  onlineCount: 0,
};

function cleanCount(value: unknown): number {
  if (typeof value !== "number" || !Number.isFinite(value)) {
    return 0;
  }
  return Math.max(0, Math.floor(value));
}

function cleanText(value: unknown, fallback: string): string {
  return typeof value === "string" && value.trim() !== ""
    ? value
    : fallback;
}

/**
 * Validates bridge state from the shell. Anything missing or
 * the wrong shape falls back to the logged-out default, so a
 * bad payload can never show invented profile data. Values
 * are rendered as React text, never as HTML.
 */
export function parsePanelState(raw: unknown): PanelState {
  if (typeof raw !== "object" || raw === null) {
    return { ...DEFAULT_PANEL_STATE };
  }
  const record = raw as Record<string, unknown>;
  const avatarName =
    typeof record.avatarName === "string" &&
    record.avatarName.trim() !== ""
      ? record.avatarName
      : null;
  const friendsCount =
    avatarName === null ? 0 : cleanCount(record.friendsCount);
  const onlineCount =
    avatarName === null
      ? 0
      : Math.min(cleanCount(record.onlineCount), friendsCount);
  return {
    version: cleanText(record.version, APP_VERSION),
    gridName: cleanText(record.gridName, DEFAULT_PANEL_STATE.gridName),
    avatarName,
    friendsCount,
    onlineCount,
  };
}

/** Plain profile lines, in the order the panel shows them. */
export function profileLines(state: PanelState): string[] {
  if (state.avatarName === null) {
    return [
      "Not logged in.",
      `Grid: ${state.gridName}`,
      "Log in on the Login tab, then come back here.",
    ];
  }
  return [
    `Avatar: ${state.avatarName}`,
    `Grid: ${state.gridName}`,
    `Friends: ${state.friendsCount} friends, ${state.onlineCount} online`,
  ];
}

export interface HelpSection {
  title: string;
  steps: string[];
}

/** Plain help, in the same words the app uses on screen. */
export const HELP_SECTIONS: HelpSection[] = [
  {
    title: "Log in",
    steps: [
      "Tap the Login tab.",
      "Type your first name, last name and password.",
      "Tap Log in. Read the http warning and tap Log in anyway only on a network you trust.",
      "It should say In world. Your password is cleared and never stored.",
      "Untick Show password before taking any screenshot.",
    ],
  },
  {
    title: "Chat",
    steps: [
      "Tap the Chat tab.",
      "Type in Say (local chat) and tap Say. Your line shows as You (sent), then the grid echo shows with your name.",
      "For a private message, tap a friend on the Friends tab first, then type under Private message and tap Send private message.",
      "Emoticons like :) and shortcodes like :smile: convert when you send. Web addresses are left alone.",
      "Before you log in, Say and private messages say Log in first.",
    ],
  },
  {
    title: "Friends",
    steps: [
      "Tap the Friends tab. Every friend is listed, online first, names only.",
      "Tap a friend to select them, then tap Message, Accept, Decline or Remove.",
      "If someone sends you a friend request, it shows at the top of the app. Select their name and tap Accept or Decline.",
    ],
  },
  {
    title: "Add a friend",
    steps: [
      "On the Friends tab, scroll down to Add a friend.",
      "1. Type part of their name.",
      "2. Tap Search. Searching is safe — it sends no friend request.",
      "3. Tap their name in the results.",
      "4. Tap Send friend request and confirm. Sending really sends it.",
      "They still have to accept it before you are friends.",
    ],
  },
  {
    title: "Inventory",
    steps: [
      "Tap the Panels tab, then Open inventory & settings.",
      "Your real folders and items are fetched from the grid. Tap a folder to open it, and Back to return.",
      "Search this folder filters the folder you are looking at.",
      "Inventory is read-only for now: you can look, but not wear, rez, move or delete anything yet.",
    ],
  },
  {
    title: "Log out",
    steps: [
      "Tap Logout at the top. It is on every tab.",
      "Logout clears your session, password, chat, friends and inventory.",
      "Wait a minute or two before logging in again, so the grid can clear your presence.",
    ],
  },
];

/** Reads the "type" field of a bridge message, or null. See docs/bridge-contract.md. */
export function readMessageType(json: string): string | null {
  let decoded: unknown;
  try {
    decoded = JSON.parse(json);
  } catch {
    return null;
  }
  if (typeof decoded === "object" && decoded !== null && "type" in decoded) {
    const type = (decoded as { type: unknown }).type;
    return typeof type === "string" ? type : null;
  }
  return null;
}

export function buildPanelsReadyMessage(): string {
  return JSON.stringify({ type: "web.ready" });
}
