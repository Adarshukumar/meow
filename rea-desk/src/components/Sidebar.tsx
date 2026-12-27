import { summarize } from '../domain';
import type { Finding, Target } from '../types';
import type { Theme } from '../storage';

interface Props {
  targets: Target[];
  findings: Finding[];
  view: string;
  theme: Theme;
  onView: (view: string) => void;
  onNewTarget: () => void;
  onToggleTheme: () => void;
  onExport: () => void;
  onImport: () => void;
  onReset: () => void;
  onClear: () => void;
}

export function Sidebar(p: Props) {
  return (
    <aside className="sidebar">
      <div className="brand">
        <span className="brand-mark" aria-hidden="true">◈</span>
        <div>
          <div className="brand-name">REA Desk</div>
          <div className="brand-sub">Reverse-engineering workspace</div>
        </div>
      </div>

      <nav className="nav" aria-label="Main">
        <button className={`nav-item${p.view === 'dashboard' ? ' active' : ''}`} onClick={() => p.onView('dashboard')}>
          <span>Overview</span>
        </button>
        <div className="nav-section">
          <span>Targets</span>
          <button className="link-btn" onClick={p.onNewTarget} title="Add a target">+ New</button>
        </div>
        {p.targets.length === 0 && <p className="muted small pad">No targets yet.</p>}
        {p.targets.map((t) => {
          const s = summarize(p.findings.filter((f) => f.targetId === t.id));
          return (
            <button
              key={t.id}
              className={`nav-item target${p.view === t.id ? ' active' : ''}`}
              onClick={() => p.onView(t.id)}
            >
              <span className="truncate">{t.name}</span>
              <span className={`pill${s.risk >= 10 ? ' hot' : ''}`} title={`${s.active} active findings, risk ${s.risk}`}>{s.active}</span>
            </button>
          );
        })}
      </nav>

      <div className="sidebar-foot">
        <button className="btn ghost block" onClick={p.onToggleTheme}>
          {p.theme === 'dark' ? '☀ Light theme' : '☾ Dark theme'}
        </button>
        <div className="row-btns">
          <button className="btn ghost" onClick={p.onExport}>Export</button>
          <button className="btn ghost" onClick={p.onImport}>Import</button>
        </div>
        <div className="row-btns">
          <button className="btn ghost danger-text" onClick={p.onReset}>Reset demo</button>
          <button className="btn ghost danger-text" onClick={p.onClear}>Clear all</button>
        </div>
      </div>
    </aside>
  );
}
