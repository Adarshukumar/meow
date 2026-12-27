import { useMemo, type RefObject } from 'react';
import {
  CATEGORIES, DEFAULT_FILTER, LABELS, SEVERITIES, STATUSES, filterFindings, formatBytes,
  sortFindings, summarize, type FindingFilter, type SortKey,
} from '../domain';
import type { Finding, Target } from '../types';
import { Header } from './Dashboard';
import { SeverityBadge, SeverityBars, Stat, StatusBadge, formatDate } from './ui';

interface Props {
  target: Target;
  findings: Finding[];
  filter: FindingFilter;
  sort: SortKey;
  searchRef: RefObject<HTMLInputElement>;
  onFilter: (f: FindingFilter) => void;
  onSort: (s: SortKey) => void;
  onEditTarget: () => void;
  onDeleteTarget: () => void;
  onNewFinding: () => void;
  onOpenFinding: (f: Finding) => void;
  onExportReport: () => void;
}

export function TargetView(p: Props) {
  const { target, findings } = p;
  const summary = useMemo(() => summarize(findings), [findings]);
  const visible = useMemo(
    () => sortFindings(filterFindings(findings, p.filter), p.sort),
    [findings, p.filter, p.sort],
  );
  const filtersActive = JSON.stringify(p.filter) !== JSON.stringify(DEFAULT_FILTER);

  return (
    <div className="page">
      <Header
        title={target.name}
        subtitle={target.fileName || 'No file name recorded'}
        actions={
          <>
            <button className="btn ghost" onClick={p.onExportReport}>Export report</button>
            <button className="btn ghost" onClick={p.onEditTarget}>Edit target</button>
            <button className="btn primary" onClick={p.onNewFinding}>+ New finding</button>
          </>
        }
      />

      <section className="meta card">
        <div><span className="muted">Format</span><strong>{target.format}</strong></div>
        <div><span className="muted">Size</span><strong>{formatBytes(target.sizeBytes)}</strong></div>
        <div className="grow"><span className="muted">SHA-256</span><code className="hash">{target.sha256 || '—'}</code></div>
        <div className="tags">{target.tags.map((t) => <span className="tag" key={t}>{t}</span>)}</div>
        <button className="btn ghost small-btn danger-text" onClick={p.onDeleteTarget}>Delete target</button>
      </section>

      <section className="stats">
        <Stat label="Findings" value={summary.total} />
        <Stat label="Active" value={summary.active} tone={summary.active ? 'danger' : 'ok'} />
        <Stat label="Risk score" value={summary.risk} tone="accent" />
        <Stat label="Resolved" value={`${Math.round(summary.resolvedRatio * 100)}%`} tone="ok" />
      </section>

      <div className="grid-2 align-start">
        <section className="card">
          <h3>By severity</h3>
          <SeverityBars counts={summary.bySeverity} />
        </section>
        <section className="card">
          <h3>Notes</h3>
          {target.notes ? <p className="pre-wrap">{target.notes}</p> : <p className="muted">No notes yet. Edit the target to add some.</p>}
        </section>
      </div>

      <section className="card">
        <div className="toolbar">
          <input
            ref={p.searchRef}
            className="input search"
            type="search"
            placeholder="Search findings…  ( / )"
            aria-label="Search findings"
            value={p.filter.query}
            onChange={(e) => p.onFilter({ ...p.filter, query: e.target.value })}
          />
          <select className="input" aria-label="Filter by status" value={p.filter.status}
            onChange={(e) => p.onFilter({ ...p.filter, status: e.target.value as FindingFilter['status'] })}>
            <option value="all">All statuses</option>
            {STATUSES.map((s) => <option key={s} value={s}>{LABELS.status[s]}</option>)}
          </select>
          <select className="input" aria-label="Filter by severity" value={p.filter.severity}
            onChange={(e) => p.onFilter({ ...p.filter, severity: e.target.value as FindingFilter['severity'] })}>
            <option value="all">All severities</option>
            {SEVERITIES.map((s) => <option key={s} value={s}>{LABELS.severity[s]}</option>)}
          </select>
          <select className="input" aria-label="Filter by category" value={p.filter.category}
            onChange={(e) => p.onFilter({ ...p.filter, category: e.target.value as FindingFilter['category'] })}>
            <option value="all">All categories</option>
            {CATEGORIES.map((c) => <option key={c} value={c}>{LABELS.category[c]}</option>)}
          </select>
          <select className="input" aria-label="Sort findings" value={p.sort}
            onChange={(e) => p.onSort(e.target.value as SortKey)}>
            <option value="severity">Sort: severity</option>
            <option value="updated">Sort: recently updated</option>
            <option value="created">Sort: recently created</option>
            <option value="title">Sort: title</option>
          </select>
          {filtersActive && (
            <button className="btn ghost" onClick={() => p.onFilter(DEFAULT_FILTER)}>Clear filters</button>
          )}
        </div>

        {findings.length === 0 ? (
          <div className="empty">
            <h3>No findings yet</h3>
            <p className="muted">Log what you observed, with the evidence that supports it.</p>
            <button className="btn primary" onClick={p.onNewFinding}>Add the first finding</button>
          </div>
        ) : visible.length === 0 ? (
          <div className="empty">
            <p className="muted">No findings match these filters.</p>
          </div>
        ) : (
          <ul className="finding-list">
            {visible.map((f) => (
              <li key={f.id}>
                <button className="finding-row" onClick={() => p.onOpenFinding(f)}>
                  <SeverityBadge severity={f.severity} />
                  <span className="finding-main">
                    <span className="finding-title">{f.title}</span>
                    <span className="muted small">
                      {LABELS.category[f.category]}{f.location ? ` · ${f.location}` : ''} · updated {formatDate(f.updatedAt)}
                    </span>
                  </span>
                  <StatusBadge status={f.status} />
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
