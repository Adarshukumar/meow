import type { AppState } from './types';
import { exportState, parseState } from './domain';
import { seedState } from './seed';

const STATE_KEY = 'rea-desk:state:v1';
const THEME_KEY = 'rea-desk:theme';

export type Theme = 'dark' | 'light';

export function loadState(): AppState {
  try {
    const raw = window.localStorage.getItem(STATE_KEY);
    if (!raw) return seedState();
    return parseState(raw);
  } catch {
    // Corrupt or unreadable data: fall back to the demo workspace instead of crashing.
    return seedState();
  }
}

export function saveState(state: AppState): void {
  try {
    window.localStorage.setItem(STATE_KEY, exportState(state, new Date().toISOString()));
  } catch {
    // Storage full or disabled. The app keeps working in memory.
  }
}

export function loadTheme(): Theme {
  try {
    return window.localStorage.getItem(THEME_KEY) === 'light' ? 'light' : 'dark';
  } catch {
    return 'dark';
  }
}

export function saveTheme(theme: Theme): void {
  try {
    window.localStorage.setItem(THEME_KEY, theme);
  } catch {
    /* ignore */
  }
}
