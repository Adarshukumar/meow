import { useCallback, useEffect, useMemo, useReducer, useRef, useState } from 'react';
import { Dashboard } from './components/Dashboard';
import { Sidebar } from './components/Sidebar';
import { TargetView } from './components/TargetView';
import { FindingEditor, TargetEditor } from './components/Editors';
import { Modal } from './components/ui';
import {
  DEFAULT_FILTER, buildMarkdownReport, createId, exportState, parseState, type FindingFilter, type SortKey,
} from './domain';
import { loadState, loadTheme, saveState, saveTheme, type Theme } from './storage';
import { reducer } from './store';
import type { Finding, FindingDraft, Target, TargetDraft } from './types';

type ModalState =
  | { kind: 'finding'; id: string; finding?: Finding }
  | { kind: 'target'; target?: Target }
  | { kind: 'confirm'; title: string; body: string; label: string; run: () => void }
  | null;

interface Toast { id: number; text: string; tone: 'ok' | 'error' }

function download(name: string, text: string, type: string) {
  const url = URL.createObjectURL(new Blob([text], { type }));
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 0);
}

const stamp = () => new Date().toISOString().slice(0, 10);
const isTyping = (el: EventTarget | null) =>
  el instanceof HTMLElement && (el.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(el.tagName));

export default function App() {
  const [state, dispatch] = useReducer(reducer, undefined, loadState);
  const [theme, setTheme] = useState<Theme>(loadTheme);
  const [view, setView] = useState<string>('dashboard');
  const [filter, setFilter] = useState<FindingFilter>(DEFAULT_FILTER);
  const [sort, setSort] = useState<SortKey>('severity');
  const [modal, setModal] = useState<ModalState>(null);
  const [toasts, setToasts] = useState<Toast[]>([]);
  const searchRef = useRef<HTMLInputElement>(null);
  const importRef = useRef<HTMLInputElement>(null);

  // Persist workspace and theme on every change.
  useEffect(() => saveState(state), [state]);
  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    saveTheme(theme);
  }, [theme]);

  const toast = useCallback((text: string, tone: Toast['tone'] = 'ok') => {
    const id = Date.now() + Math.random();
    setToasts((t) => [...t, { id, text, tone }]);
    setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 3500);
  }, []);

  const activeTarget = useMemo(
    () => (view === 'dashboard' ? undefined : state.targets.find((t) => t.id === view)),
    [state.targets, view],
  );
  const targetFindings = useMemo(
    () => (activeTarget ? state.findings.filter((f) => f.targetId === activeTarget.id) : []),
    [state.findings, activeTarget],
  );

  const openTarget = (id: string) => {
    setView(id);
    setFilter(DEFAULT_FILTER);
  };

  // Keyboard shortcuts: "/" search, "n" new finding, "t" new target. Ignored while typing.
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (modal || isTyping(e.target) || e.metaKey || e.ctrlKey || e.altKey) return;
      if (e.key === '/' && activeTarget) {
        e.preventDefault();
        searchRef.current?.focus();
      } else if (e.key === 'n' && activeTarget) {
        setModal({ kind: 'finding', id: createId('fnd') });
      } else if (e.key === 't') {
        setModal({ kind: 'target' });
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [modal, activeTarget]);

  const closeModal = useCallback(() => setModal(null), []);

  const saveTargetDraft = (draft: TargetDraft, existing?: Target) => {
    try {
      const id = existing?.id ?? createId('tgt');
      dispatch({ type: 'saveTarget', id, draft, now: new Date().toISOString() });
      setView(id);
      setModal(null);
      toast(existing ? 'Target updated' : 'Target added');
    } catch (err) {
      toast(err instanceof Error ? err.message : 'Could not save target', 'error');
    }
  };

  const saveFindingDraft = (id: string, draft: FindingDraft, note: string) => {
    if (!activeTarget) return;
    try {
      dispatch({ type: 'saveFinding', id, targetId: activeTarget.id, draft, note, now: new Date().toISOString() });
      setModal(null);
      toast(modal?.kind === 'finding' && modal.finding ? 'Finding saved' : 'Finding created');
    } catch (err) {
      toast(err instanceof Error ? err.message : 'Could not save finding', 'error');
    }
  };

  const exportReport = () => {
    if (!activeTarget) return;
    const md = buildMarkdownReport(activeTarget, targetFindings, new Date().toISOString());
    download(`${activeTarget.name.replace(/[^\w.-]+/g, '_')}_report_${stamp()}.md`, md, 'text/markdown');
    toast('Report downloaded');
  };

  const exportBackup = () => {
    download(`rea-desk-backup_${stamp()}.json`, exportState(state, new Date().toISOString()), 'application/json');
    toast('Backup downloaded');
  };

  const onImportFile = async (file: File) => {
    try {
      const parsed = parseState(await file.text());
      setModal({
        kind: 'confirm',
        title: 'Replace workspace?',
        body: `This replaces your current ${state.targets.length} targets and ${state.findings.length} findings with ${parsed.targets.length} targets and ${parsed.findings.length} findings from "${file.name}".`,
        label: 'Replace workspace',
        run: () => {
          dispatch({ type: 'replace', state: parsed });
          setView('dashboard');
          setModal(null);
          toast('Backup imported');
        },
      });
    } catch (err) {
      toast(err instanceof Error ? err.message : 'Could not read that file', 'error');
    }
  };

  const deleteTargetNow = (target: Target) => {
    const n = state.findings.filter((f) => f.targetId === target.id).length;
    setModal({
      kind: 'confirm',
      title: `Delete "${target.name}"?`,
      body: `This also deletes its ${n} finding${n === 1 ? '' : 's'}. You can restore them only from a backup.`,
      label: 'Delete target',
      run: () => {
        dispatch({ type: 'deleteTarget', id: target.id });
        setView('dashboard');
        setModal(null);
        toast('Target deleted');
      },
    });
  };

  const showing = activeTarget ? (
    <TargetView
      target={activeTarget}
      findings={targetFindings}
      filter={filter}
      sort={sort}
      searchRef={searchRef}
      onFilter={setFilter}
      onSort={setSort}
      onEditTarget={() => setModal({ kind: 'target', target: activeTarget })}
      onDeleteTarget={() => deleteTargetNow(activeTarget)}
      onNewFinding={() => setModal({ kind: 'finding', id: createId('fnd') })}
      onOpenFinding={(f) => setModal({ kind: 'finding', id: f.id, finding: f })}
      onExportReport={exportReport}
    />
  ) : (
    <Dashboard
      targets={state.targets}
      findings={state.findings}
      onOpenTarget={openTarget}
      onNewTarget={() => setModal({ kind: 'target' })}
    />
  );

  return (
    <div className="app">
      <Sidebar
        targets={state.targets}
        findings={state.findings}
        view={activeTarget ? activeTarget.id : 'dashboard'}
        theme={theme}
        onView={openTarget}
        onNewTarget={() => setModal({ kind: 'target' })}
        onToggleTheme={() => setTheme((t) => (t === 'dark' ? 'light' : 'dark'))}
        onExport={exportBackup}
        onImport={() => importRef.current?.click()}
        onReset={() => setModal({
          kind: 'confirm',
          title: 'Reset to demo data?',
          body: 'Your current workspace will be replaced with the demo investigations.',
          label: 'Reset',
          run: () => { dispatch({ type: 'resetDemo' }); setView('dashboard'); setModal(null); toast('Demo data restored'); },
        })}
        onClear={() => setModal({
          kind: 'confirm',
          title: 'Clear everything?',
          body: 'All targets and findings will be removed. Export a backup first if you might need them.',
          label: 'Clear all',
          run: () => { dispatch({ type: 'clearAll' }); setView('dashboard'); setModal(null); toast('Workspace cleared'); },
        })}
      />

      <input
        ref={importRef}
        type="file"
        accept="application/json,.json"
        hidden
        onChange={(e) => {
          const file = e.target.files?.[0];
          if (file) void onImportFile(file);
          e.target.value = '';
        }}
      />

      <main className="main">{showing}</main>

      {modal?.kind === 'finding' && activeTarget && (
        <FindingEditor
          key={modal.id}
          finding={modal.finding}
          onSave={(draft, note) => saveFindingDraft(modal.id, draft, note)}
          onDelete={modal.finding ? () => {
            dispatch({ type: 'deleteFinding', id: modal.id });
            setModal(null);
            toast('Finding deleted');
          } : undefined}
          onClose={closeModal}
        />
      )}
      {modal?.kind === 'target' && (
        <TargetEditor
          target={modal.target}
          onSave={(draft) => saveTargetDraft(draft, modal.target)}
          onClose={closeModal}
        />
      )}
      {modal?.kind === 'confirm' && (
        <Modal
          title={modal.title}
          onClose={closeModal}
          footer={
            <>
              <span className="grow" />
              <button className="btn ghost" onClick={closeModal}>Cancel</button>
              <button className="btn danger" onClick={modal.run}>{modal.label}</button>
            </>
          }
        >
          <p>{modal.body}</p>
        </Modal>
      )}

      <div className="toasts" role="status" aria-live="polite">
        {toasts.map((t) => (
          <div key={t.id} className={`toast ${t.tone}`}>{t.text}</div>
        ))}
      </div>
    </div>
  );
}
