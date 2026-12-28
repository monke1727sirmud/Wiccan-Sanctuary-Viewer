import { useEffect, useState } from "react";
import type { ReactElement } from "react";
import {
  APP_TITLE,
  HELP_SECTIONS,
  parsePanelState,
  profileLines,
} from "./status";
import type { PanelState } from "./status";

declare global {
  interface Window {
    __wiccanPanelState?: unknown;
  }
}

function readShellState(): PanelState {
  return parsePanelState(window.__wiccanPanelState);
}

/**
 * Profile & help (React), shown live in the app's Panels tab.
 * The Kotlin shell sets window.__wiccanPanelState (names and
 * counts only) and fires 'wiccan-panel-state' whenever it
 * changes, including after Logout. Every value is rendered
 * as text, never as HTML.
 */
export function App(): ReactElement {
  const [panelState, setPanelState] = useState<PanelState>(readShellState);

  useEffect(() => {
    const onState = (): void => {
      setPanelState(readShellState());
    };
    window.addEventListener("wiccan-panel-state", onState);
    // The shell may have set the state before this mounted.
    onState();
    return () => {
      window.removeEventListener("wiccan-panel-state", onState);
    };
  }, []);

  return (
    <main>
      <h1>{APP_TITLE}</h1>
      <p>Profile &amp; help (React)</p>
      <h2>Profile</h2>
      {profileLines(panelState).map((line) => (
        <p key={line}>{line}</p>
      ))}
      <h2>Help</h2>
      {HELP_SECTIONS.map((section) => (
        <section key={section.title}>
          <h3>{section.title}</h3>
          <ul>
            {section.steps.map((step) => (
              <li key={step}>{step}</li>
            ))}
          </ul>
        </section>
      ))}
    </main>
  );
}
