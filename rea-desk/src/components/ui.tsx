import { useEffect, type ReactNode } from 'react';
import { LABELS } from '../domain';
import type { Severity, Status } from '../types';

export function Modal(props: {
  title: string;
  onClose: () => void;
  children: ReactNode;
  footer?: ReactNode;
  wide?: boolean;
}) {
  const { title, onClose, children, footer, wide } = props;
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  return (
    <div
      className="overlay"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className={`modal${wide ? ' wide' : ''}`} role="dialog" aria-modal="true" aria-label={title}>
        <header className="modal-head">
          <h2>{title}</h2>
          <button className="icon-btn" onClick={onClose} aria-label="Close dialog">×</button>
        </header>
        <div className="modal-body">{children}</div>
        {footer && <footer className="modal-foot">{footer}</footer>}
      </div>
    </div>
  );
}

export function SeverityBadge({ severity }: { severity: Severity }) {
  return <span className={`badge sev sev-${severity}`}>{LABELS.severity[severity]}</span>;
}

export function StatusBadge({ status }: { status: Status }) {
  return <span className={`badge status status-${status}`}>{LABELS.status[status]}</span>;
}

export function Field(props: { label: string; error?: string; hint?: string; children: ReactNode; wide?: boolean }) {
  return (
    <label className={`field${props.wide ? ' wide' : ''}${props.error ? ' has-error' : ''}`}>
      <span className="field-label">{props.label}</span>
      {props.children}
      {props.error ? <span className="field-error">{props.error}</span> : props.hint ? <span className="field-hint">{props.hint}</span> : null}
    </label>
  );
}

export function SeverityBars({ counts }: { counts: Record<Severity, number> }) {
  const max = Math.max(1, ...Object.values(counts));
  const order: Severity[] = ['critical', 'high', 'medium', 'low', 'info'];
  return (
    <div className="bars">
      {order.map((s) => (
        <div className="bar-row" key={s}>
          <span className="bar-label">{LABELS.severity[s]}</span>
          <div className="bar-track">
            <div className={`bar-fill sev-bg-${s}`} style={{ width: `${(counts[s] / max) * 100}%` }} />
          </div>
          <span className="bar-value">{counts[s]}</span>
        </div>
      ))}
    </div>
  );
}

export function Stat(props: { label: string; value: ReactNode; sub?: string; tone?: 'danger' | 'ok' | 'accent' }) {
  return (
    <div className={`stat${props.tone ? ` tone-${props.tone}` : ''}`}>
      <span className="stat-label">{props.label}</span>
      <span className="stat-value">{props.value}</span>
      {props.sub && <span className="stat-sub">{props.sub}</span>}
    </div>
  );
}

export function formatDate(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' });
}
