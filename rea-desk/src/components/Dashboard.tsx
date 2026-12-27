import type { ReactNode } from 'react';
import { summarize } from '../domain';
import type { Finding, Target } from '../types';
import { SeverityBadge, SeverityBars, Stat, StatusBadge, formatDate } from './ui';

interface Props {
  targets: Target[];
  findings: Finding[];
  onOpenTarget: (id: string) => void;
  onNewTarget: () => void;
}

export function Dashboard({ targets, findings, onOpenTarget, onNewTarget }: Props) {
  const all = summarize(findings);
  const ranked = targets
    .map((t) => ({ target: t, s: summarize(findings.filter((f) => f.targetId === t.id)) }))
    .sort((a, b) => b.s.risk - a.s.risk);
  const recent = [...findings].sort((a, b) => (a.updatedAt < b.updatedAt ? 1 : -1)).slice(0, 6);
  const targetName = new Map(targets.map((t) => [t.id, t.name]));

  if (targets.length === 0) {
    return (
      <div className="page">
        <Header title="Overview" subtitle="Your investigations at a glance." />
        <div className="empty big">
          <h3>Start your first investigation</h3>
          <p className="muted">Add a binary or package you want to analyze, then log what you find.</p>
          <button className="btn primary" onClick={onNewTarget}>Add a target</button>
        </div>
      </div>
    );
  }

  return (
    <div className="page">
      <Header title="Overview" subtitle={`${targets.length} target${targets.length === 1 ? '' : 's'} · ${all.total} findings`} />

      <section className="stats">
        <Stat label="Total findings" value={all.total} />
        <Stat label="Active" value={all.active} tone={all.active ? 'danger' : 'ok'} sub="open, investigating or confirmed" />
        <Stat label="Risk score" value={all.risk} tone="accent" sub="weighted by severity" />
        <Stat label="Resolved" value={`${Math.round(all.resolvedRatio * 100)}%`} tone="ok" sub="fixed or false positive" />
      </section>

      <div className="grid-2">
        <section className="card">
          <h3>Severity across all targets</h3>
          <SeverityBars counts={all.bySeverity} />
        </section>

        <section className="card">
          <h3>Targets by risk</h3>
          <ul className="rank">
            {ranked.map(({ target, s }) => (
              <li key={target.id}>
                <button className="rank-row" onClick={() => onOpenTarget(target.id)}>
                  <span className="truncate">{target.name}</span>
                  <span className="rank-meta">{s.active} active · risk {s.risk}</span>
                </button>
              </li>
            ))}
          </ul>
        </section>
      </div>

      <section className="card">
        <h3>Recently updated</h3>
        {recent.length === 0 ? (
          <p className="muted">No findings yet. Open a target and add one.</p>
        ) : (
          <ul className="activity">
            {recent.map((f) => (
              <li key={f.id}>
                <button className="activity-row" onClick={() => onOpenTarget(f.targetId)}>
                  <SeverityBadge severity={f.severity} />
                  <span className="truncate grow">{f.title}</span>
                  <StatusBadge status={f.status} />
                  <span className="muted small">{targetName.get(f.targetId)} · {formatDate(f.updatedAt)}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}

export function Header(props: { title: string; subtitle?: string; actions?: ReactNode }) {
  return (
    <header className="page-head">
      <div>
        <h1>{props.title}</h1>
        {props.subtitle && <p className="muted">{props.subtitle}</p>}
      </div>
      {props.actions && <div className="page-actions">{props.actions}</div>}
    </header>
  );
}
