import type { AppState, FindingDraft, TargetDraft } from './types';
import { deleteFinding, deleteTarget, parseState, saveFinding, saveTarget } from './domain';
import { seedState } from './seed';

export type Action =
  | { type: 'saveTarget'; id: string; draft: TargetDraft; now: string }
  | { type: 'deleteTarget'; id: string }
  | { type: 'saveFinding'; id: string; targetId: string; draft: FindingDraft; note: string; now: string }
  | { type: 'deleteFinding'; id: string }
  | { type: 'replace'; state: AppState }
  | { type: 'resetDemo' }
  | { type: 'clearAll' };

/** Pure reducer. Every mutation goes through the domain layer, which validates its input. */
export function reducer(state: AppState, action: Action): AppState {
  switch (action.type) {
    case 'saveTarget':
      return saveTarget(state, action.id, action.draft, action.now);
    case 'deleteTarget':
      return deleteTarget(state, action.id);
    case 'saveFinding':
      return saveFinding(state, action.id, action.targetId, action.draft, action.note, action.now);
    case 'deleteFinding':
      return deleteFinding(state, action.id);
    case 'replace':
      return parseState(JSON.stringify(action.state));
    case 'resetDemo':
      return seedState();
    case 'clearAll':
      return { targets: [], findings: [] };
  }
}
