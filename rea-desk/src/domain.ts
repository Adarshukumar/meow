import type {
  AppState, Category, Finding, FindingDraft, FieldErrors, HistoryEntry,
  Severity, Status, Target, TargetDraft,
} from './types';

export const SEVERITIES: Severity[] = ['critical', 'high', 'medium', 'low', 'info'];
export const STATUSES: Status[] = ['open', 'investigating', 'confirmed', 'fixed', 'false_positive'];
export const CATEGORIES: Category[] = ['security', 'privacy', 'architecture', 'behavior', 'performance'];
export const FORMATS = ['apk', 'ipa', 'exe', 'elf', 'mach-o', 'asar', 'web-bundle', 'other'] as const;

export const LABELS = {
  severity: { critical: 'Critical', high: 'High', medium: 'Medium', low: 'Low', info: 'Info' } as Record<Severity, string>,
  status: {
    open: 'Open', investigating: 'Investigating', confirmed: 'Confirmed',
    fixed: 'Fixed', false_positive: 'False positive',
  } as Record<Status, string>,
  category: {
    security: 'Security', privacy: 'Privacy', architecture: 'Architecture',
    behavior: 'Behavior', performance: 'Performance',
  } as Record<Category, string>,
};

/** Weight of each severity in the risk score. */
const SEVERITY_WEIGHT: Record<Severity, number> = { critical: 10, high: 6, medium: 3, low: 1, info: 0 };
/** Statuses that still need attention. */
const ACTIVE: Status[] = ['open', 'investigating', 'confirmed'];
const RESOLVED: Status[] = ['fixed', 'false_positive'];

export const isActive = (s: Status): boolean => ACTIVE.includes(s);
export const isResolved = (s: Status): boolean => RESOLVED.includes(s);

export function createId(prefix: string): string {
  const cryptoObj = typeof globalThis !== 'undefined' ? (globalThis as { crypto?: Crypto }).crypto : undefined;
  const rand = cryptoObj && typeof cryptoObj.randomUUID === 'function'
    ? cryptoObj.randomUUID().slice(0, 8)
    : Math.random().toString(36).slice(2, 10);
  return `${prefix}_${rand}`;
}

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) return '—';
  const units = ['B', 'KB', 'MB', 'GB'];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit += 1;
  }
  return `${value.toFixed(unit === 0 ? 0 : 1)} ${units[unit]}`;
}

export function normalizeTags(raw: string): string[] {
  const seen = new Set<string>();
  for (const part of raw.split(',')) {
    const tag = part.trim().toLowerCase().replace(/\s+/g, '-');
    if (tag) seen.add(tag);
  }
  return [...seen];
}

export function validateFinding(d: FindingDraft): FieldErrors {
  const e: FieldErrors = {};
  const title = d.title.trim();
  if (title.length < 3) e.title = 'Title needs at least 3 characters.';
  else if (title.length > 120) e.title = 'Title must be 120 characters or fewer.';
  if (d.location.length > 200) e.location = 'Location must be 200 characters or fewer.';
  if (d.description.length > 5000) e.description = 'Description must be 5000 characters or fewer.';
  if (d.evidence.length > 5000) e.evidence = 'Evidence must be 5000 characters or fewer.';
  if (!SEVERITIES.includes(d.severity)) e.severity = 'Choose a severity.';
  if (!STATUSES.includes(d.status)) e.status = 'Choose a status.';
  if (!CATEGORIES.includes(d.category)) e.category = 'Choose a category.';
  if (d.tags.length > 10) e.tags = 'Use at most 10 tags.';
  else if (d.tags.some((t) => t.length > 24)) e.tags = 'Each tag must be 24 characters or fewer.';
  return e;
}

export function validateTarget(d: TargetDraft): FieldErrors {
  const e: FieldErrors = {};
  const name = d.name.trim();
  if (name.length < 2) e.name = 'Name needs at least 2 characters.';
  else if (name.length > 80) e.name = 'Name must be 80 characters or fewer.';
  if (d.fileName.length > 255) e.fileName = 'File name must be 255 characters or fewer.';
  if (d.sha256 && !/^[a-f0-9]{64}$/i.test(d.sha256.trim())) e.sha256 = 'SHA-256 must be 64 hex characters (or empty).';
  if (!Number.isInteger(d.sizeBytes) || d.sizeBytes < 0) e.sizeBytes = 'Size must be a whole number of bytes.';
  if (!(FORMATS as readonly string[]).includes(d.format)) e.format = 'Choose a format.';
  if (d.notes.length > 5000) e.notes = 'Notes must be 5000 characters or fewer.';
  if (d.tags.length > 10) e.tags = 'Use at most 10 tags.';
  return e;
}

function assertValid(errors: FieldErrors, what: string): void {
  const messages = Object.values(errors).filter(Boolean);
  if (messages.length) throw new Error(`Invalid ${what}: ${messages.join(' ')}`);
}

export function saveTarget(state: AppState, id: string, draft: TargetDraft, now: string): AppState {
  const clean: TargetDraft = {
    ...draft,
    name: draft.name.trim(),
    fileName: draft.fileName.trim(),
    sha256: draft.sha256.trim().toLowerCase(),
    notes: draft.notes.trim(),
  };
  assertValid(validateTarget(clean), 'target');
  const existing = state.targets.find((t) => t.id === id);
  const target: Target = {
    id,
    createdAt: existing ? existing.createdAt : now,
    name: clean.name,
    fileName: clean.fileName,
    sha256: clean.sha256,
    sizeBytes: clean.sizeBytes,
    format: clean.format,
    tags: clean.tags,
    notes: clean.notes,
  };
  const targets = existing
    ? state.targets.map((t) => (t.id === id ? target : t))
    : [...state.targets, target];
  return { ...state, targets };
}

export function deleteTarget(state: AppState, id: string): AppState {
  return {
    targets: state.targets.filter((t) => t.id !== id),
    findings: state.findings.filter((f) => f.targetId !== id),
  };
}

/**
 * Create or update a finding. Status changes are appended to the finding's
 * history together with an optional note, so the audit trail is never lost.
 */
export function saveFinding(
  state: AppState,
  id: string,
  targetId: string,
  draft: FindingDraft,
  note: string,
  now: string,
): AppState {
  if (!state.targets.some((t) => t.id === targetId)) {
    throw new Error(`Unknown target: ${targetId}`);
  }
  const clean: FindingDraft = {
    ...draft,
    title: draft.title.trim(),
    location: draft.location.trim(),
    description: draft.description.trim(),
    evidence: draft.evidence.trim(),
  };
  assertValid(validateFinding(clean), 'finding');
  const existing = state.findings.find((f) => f.id === id);

  let history: HistoryEntry[] = existing ? existing.history : [];
  if (!existing) {
    history = [{ at: now, from: null, to: clean.status, note: 'Created' }];
  } else if (existing.status !== clean.status) {
    history = [...existing.history, { at: now, from: existing.status, to: clean.status, note: note.trim() }];
  }

  const finding: Finding = {
    id,
    targetId,
    title: clean.title,
    category: clean.category,
    severity: clean.severity,
    status: clean.status,
    location: clean.location,
    description: clean.description,
    evidence: clean.evidence,
    tags: clean.tags,
    createdAt: existing ? existing.createdAt : now,
    updatedAt: now,
    history,
  };
  const findings = existing
    ? state.findings.map((f) => (f.id === id ? finding : f))
    : [...state.findings, finding];
  return { ...state, findings };
}

export function deleteFinding(state: AppState, id: string): AppState {
  return { ...state, findings: state.findings.filter((f) => f.id !== id) };
}

export interface Summary {
  total: number;
  active: number;
  byStatus: Record<Status, number>;
  bySeverity: Record<Severity, number>;
  /** Weighted sum of severities over active findings. */
  risk: number;
  /** Share of findings that are fixed or marked as false positives, 0-1. */
  resolvedRatio: number;
}

export function summarize(findings: Finding[]): Summary {
  const byStatus = Object.fromEntries(STATUSES.map((s) => [s, 0])) as Record<Status, number>;
  const bySeverity = Object.fromEntries(SEVERITIES.map((s) => [s, 0])) as Record<Severity, number>;
  let risk = 0;
  let active = 0;
  let resolved = 0;
  for (const f of findings) {
    byStatus[f.status] += 1;
    bySeverity[f.severity] += 1;
    if (isActive(f.status)) {
      active += 1;
      risk += SEVERITY_WEIGHT[f.severity];
    }
    if (isResolved(f.status)) resolved += 1;
  }
  return {
    total: findings.length,
    active,
    byStatus,
    bySeverity,
    risk,
    resolvedRatio: findings.length ? resolved / findings.length : 0,
  };
}

export interface FindingFilter {
  query: string;
  status: Status | 'all';
  severity: Severity | 'all';
  category: Category | 'all';
}

export const DEFAULT_FILTER: FindingFilter = { query: '', status: 'all', severity: 'all', category: 'all' };

export function filterFindings(findings: Finding[], f: FindingFilter): Finding[] {
  const q = f.query.trim().toLowerCase();
  return findings.filter((x) => {
    if (f.status !== 'all' && x.status !== f.status) return false;
    if (f.severity !== 'all' && x.severity !== f.severity) return false;
    if (f.category !== 'all' && x.category !== f.category) return false;
    if (!q) return true;
    return [x.title, x.location, x.description, x.evidence, x.tags.join(' ')]
      .some((field) => field.toLowerCase().includes(q));
  });
}

export type SortKey = 'severity' | 'updated' | 'created' | 'title';

export function sortFindings(findings: Finding[], key: SortKey): Finding[] {
  const copy = [...findings];
  const byDateDesc = (a: string, b: string) => (a < b ? 1 : a > b ? -1 : 0);
  switch (key) {
    case 'severity':
      return copy.sort((a, b) =>
        SEVERITIES.indexOf(a.severity) - SEVERITIES.indexOf(b.severity)
        || byDateDesc(a.updatedAt, b.updatedAt));
    case 'updated':
      return copy.sort((a, b) => byDateDesc(a.updatedAt, b.updatedAt));
    case 'created':
      return copy.sort((a, b) => byDateDesc(a.createdAt, b.createdAt));
    case 'title':
      return copy.sort((a, b) => a.title.localeCompare(b.title));
  }
}

export function exportState(state: AppState, now: string): string {
  return JSON.stringify(
    { format: 'rea-desk-backup', version: 1, exportedAt: now, targets: state.targets, findings: state.findings },
    null,
    2,
  );
}

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => typeof v === 'object' && v !== null && !Array.isArray(v);

function reqStr(o: Obj, k: string, where: string): string {
  const v = o[k];
  if (typeof v !== 'string') throw new Error(`${where}: "${k}" must be text.`);
  return v;
}
function reqNum(o: Obj, k: string, where: string): number {
  const v = o[k];
  if (typeof v !== 'number' || !Number.isFinite(v)) throw new Error(`${where}: "${k}" must be a number.`);
  return v;
}
function reqEnum<T extends string>(o: Obj, k: string, allowed: readonly T[], where: string): T {
  const v = reqStr(o, k, where);
  if (!(allowed as readonly string[]).includes(v)) throw new Error(`${where}: "${k}" has unknown value "${v}".`);
  return v as T;
}
function reqTags(o: Obj, k: string, where: string): string[] {
  const v = o[k];
  if (!Array.isArray(v) || !v.every((x) => typeof x === 'string')) throw new Error(`${where}: "${k}" must be a list of text.`);
  return v as string[];
}

function parseTarget(v: unknown, i: number): Target {
  const where = `Target #${i + 1}`;
  if (!isObj(v)) throw new Error(`${where} must be an object.`);
  return {
    id: reqStr(v, 'id', where),
    name: reqStr(v, 'name', where),
    fileName: reqStr(v, 'fileName', where),
    sha256: reqStr(v, 'sha256', where),
    sizeBytes: reqNum(v, 'sizeBytes', where),
    format: reqStr(v, 'format', where),
    tags: reqTags(v, 'tags', where),
    notes: reqStr(v, 'notes', where),
    createdAt: reqStr(v, 'createdAt', where),
  };
}

function parseHistory(v: unknown, where: string): HistoryEntry[] {
  if (!Array.isArray(v)) throw new Error(`${where}: "history" must be a list.`);
  return v.map((h) => {
    if (!isObj(h)) throw new Error(`${where}: history entries must be objects.`);
    const from = h.from === null ? null : reqEnum(h, 'from', STATUSES, where);
    return { at: reqStr(h, 'at', where), from, to: reqEnum(h, 'to', STATUSES, where), note: reqStr(h, 'note', where) };
  });
}

function parseFinding(v: unknown, i: number): Finding {
  const where = `Finding #${i + 1}`;
  if (!isObj(v)) throw new Error(`${where} must be an object.`);
  return {
    id: reqStr(v, 'id', where),
    targetId: reqStr(v, 'targetId', where),
    title: reqStr(v, 'title', where),
    category: reqEnum(v, 'category', CATEGORIES, where),
    severity: reqEnum(v, 'severity', SEVERITIES, where),
    status: reqEnum(v, 'status', STATUSES, where),
    location: reqStr(v, 'location', where),
    description: reqStr(v, 'description', where),
    evidence: reqStr(v, 'evidence', where),
    tags: reqTags(v, 'tags', where),
    createdAt: reqStr(v, 'createdAt', where),
    updatedAt: reqStr(v, 'updatedAt', where),
    history: parseHistory(v.history, where),
  };
}

/** Parse and validate a backup file. Throws an Error with a readable message on bad input. */
export function parseState(text: string): AppState {
  let data: unknown;
  try {
    data = JSON.parse(text);
  } catch {
    throw new Error('The file is not valid JSON.');
  }
  if (!isObj(data)) throw new Error('The backup must be a JSON object.');
  if (!Array.isArray(data.targets) || !Array.isArray(data.findings)) {
    throw new Error('The backup needs "targets" and "findings" lists.');
  }
  const targets = data.targets.map(parseTarget);
  const targetIds = new Set<string>();
  for (const t of targets) {
    if (targetIds.has(t.id)) throw new Error(`Duplicate target id: ${t.id}`);
    targetIds.add(t.id);
  }
  const findings = data.findings.map(parseFinding);
  const findingIds = new Set<string>();
  for (const f of findings) {
    if (findingIds.has(f.id)) throw new Error(`Duplicate finding id: ${f.id}`);
    findingIds.add(f.id);
    if (!targetIds.has(f.targetId)) throw new Error(`Finding "${f.title}" points to an unknown target.`);
  }
  return { targets, findings };
}

export function buildMarkdownReport(target: Target, findings: Finding[], now: string): string {
  const s = summarize(findings);
  const sorted = sortFindings(findings, 'severity');
  const lines: string[] = [
    `# Investigation report: ${target.name}`,
    '',
    `- **File:** ${target.fileName || '—'}`,
    `- **Format:** ${target.format}`,
    `- **Size:** ${formatBytes(target.sizeBytes)}`,
    `- **SHA-256:** ${target.sha256 ? `\`${target.sha256}\`` : '—'}`,
    `- **Generated:** ${now}`,
    '',
    '## Summary',
    '',
    `- Findings: ${s.total} (${s.active} active)`,
    `- Risk score: ${s.risk}`,
    `- Resolved: ${Math.round(s.resolvedRatio * 100)}%`,
    '',
    '| Severity | Count |',
    '| --- | --- |',
    ...SEVERITIES.map((sev) => `| ${LABELS.severity[sev]} | ${s.bySeverity[sev]} |`),
    '',
  ];
  if (target.notes) lines.push('## Notes', '', target.notes, '');
  lines.push('## Findings', '');
  if (sorted.length === 0) lines.push('_No findings recorded._', '');
  for (const f of sorted) {
    lines.push(`### [${LABELS.severity[f.severity]}] ${f.title}`, '');
    lines.push(`- **Status:** ${LABELS.status[f.status]}`);
    lines.push(`- **Category:** ${LABELS.category[f.category]}`);
    lines.push(`- **Location:** ${f.location || '—'}`);
    if (f.tags.length) lines.push(`- **Tags:** ${f.tags.join(', ')}`);
    lines.push('', f.description || '_No description._', '');
    if (f.evidence) lines.push('**Evidence**', '', '```', f.evidence, '```', '');
    if (f.history.length) {
      lines.push('**History**', '');
      for (const h of f.history) {
        const from = h.from ? `${LABELS.status[h.from]} → ` : '';
        lines.push(`- ${h.at}: ${from}${LABELS.status[h.to]}${h.note ? ` (${h.note})` : ''}`);
      }
      lines.push('');
    }
  }
  return lines.join('\n');
}
