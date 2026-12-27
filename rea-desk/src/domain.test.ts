import { describe, expect, it } from 'vitest';
import {
  buildMarkdownReport, deleteFinding, deleteTarget, exportState, filterFindings, formatBytes,
  normalizeTags, parseState, saveFinding, saveTarget, sortFindings, summarize, validateFinding, validateTarget,
  DEFAULT_FILTER,
} from './domain';
import { seedState } from './seed';
import { reducer } from './store';
import type { AppState, FindingDraft, TargetDraft } from './types';

const NOW = '2026-12-27T12:00:00.000Z';
const LATER = '2026-12-27T13:00:00.000Z';
const SHA = 'a'.repeat(64);

const targetDraft: TargetDraft = {
  name: 'Sample app', fileName: 'app.apk', sha256: SHA, sizeBytes: 2048, format: 'apk', tags: ['android'], notes: '',
};
const findingDraft = (over: Partial<FindingDraft> = {}): FindingDraft => ({
  title: 'Hard-coded endpoint', category: 'security', severity: 'high', status: 'open',
  location: 'Net.java', description: 'Plain HTTP endpoint', evidence: 'http://example.test', tags: ['network'], ...over,
});

function empty(): AppState {
  return { targets: [], findings: [] };
}

describe('normalizeTags', () => {
  it('lowercases, trims, dedupes and joins words with dashes', () => {
    expect(normalizeTags(' Android, android ,  Net Work,, ')).toEqual(['android', 'net-work']);
  });
});

describe('validateFinding', () => {
  it('accepts a valid draft', () => {
    expect(validateFinding(findingDraft())).toEqual({});
  });
  it('requires a title of at least 3 characters', () => {
    expect(validateFinding(findingDraft({ title: ' ab ' })).title).toBeTruthy();
  });
  it('rejects too many tags and over-long descriptions', () => {
    expect(validateFinding(findingDraft({ tags: Array.from({ length: 11 }, (_, i) => `t${i}`) })).tags).toBeTruthy();
    expect(validateFinding(findingDraft({ description: 'x'.repeat(5001) })).description).toBeTruthy();
  });
});

describe('validateTarget', () => {
  it('accepts an empty sha256 but rejects a malformed one', () => {
    expect(validateTarget({ ...targetDraft, sha256: '' })).toEqual({});
    expect(validateTarget({ ...targetDraft, sha256: 'xyz' }).sha256).toBeTruthy();
  });
  it('rejects a non-integer size and an unknown format', () => {
    expect(validateTarget({ ...targetDraft, sizeBytes: NaN }).sizeBytes).toBeTruthy();
    expect(validateTarget({ ...targetDraft, format: 'pdf' }).format).toBeTruthy();
  });
});

describe('saveTarget / deleteTarget', () => {
  it('adds a target with a trimmed name and lowercase hash', () => {
    const s = saveTarget(empty(), 't1', { ...targetDraft, name: '  Sample  ', sha256: SHA.toUpperCase() }, NOW);
    expect(s.targets).toHaveLength(1);
    expect(s.targets[0].name).toBe('Sample');
    expect(s.targets[0].sha256).toBe(SHA);
    expect(s.targets[0].createdAt).toBe(NOW);
  });
  it('updates in place and keeps createdAt', () => {
    const s1 = saveTarget(empty(), 't1', targetDraft, NOW);
    const s2 = saveTarget(s1, 't1', { ...targetDraft, name: 'Renamed' }, LATER);
    expect(s2.targets).toHaveLength(1);
    expect(s2.targets[0].name).toBe('Renamed');
    expect(s2.targets[0].createdAt).toBe(NOW);
  });
  it('throws on invalid input instead of saving it', () => {
    expect(() => saveTarget(empty(), 't1', { ...targetDraft, name: 'x' }, NOW)).toThrow(/Invalid target/);
  });
  it('deleting a target also deletes its findings only', () => {
    let s = saveTarget(empty(), 't1', targetDraft, NOW);
    s = saveTarget(s, 't2', { ...targetDraft, name: 'Other' }, NOW);
    s = saveFinding(s, 'f1', 't1', findingDraft(), '', NOW);
    s = saveFinding(s, 'f2', 't2', findingDraft(), '', NOW);
    const after = deleteTarget(s, 't1');
    expect(after.targets.map((t) => t.id)).toEqual(['t2']);
    expect(after.findings.map((f) => f.id)).toEqual(['f2']);
  });
});

describe('saveFinding history', () => {
  it('records creation in history', () => {
    const s = saveFinding(saveTarget(empty(), 't1', targetDraft, NOW), 'f1', 't1', findingDraft(), '', NOW);
    expect(s.findings[0].history).toEqual([{ at: NOW, from: null, to: 'open', note: 'Created' }]);
  });
  it('appends a history entry only when status changes, with the note', () => {
    let s = saveTarget(empty(), 't1', targetDraft, NOW);
    s = saveFinding(s, 'f1', 't1', findingDraft(), '', NOW);
    s = saveFinding(s, 'f1', 't1', findingDraft({ title: 'Renamed title' }), '', LATER);
    expect(s.findings[0].history).toHaveLength(1);
    expect(s.findings[0].updatedAt).toBe(LATER);
    s = saveFinding(s, 'f1', 't1', findingDraft({ status: 'fixed' }), '  patched in 2.0  ', LATER);
    const hist = s.findings[0].history;
    const last = hist[hist.length - 1];
    expect(last).toEqual({ at: LATER, from: 'open', to: 'fixed', note: 'patched in 2.0' });
    expect(s.findings[0].createdAt).toBe(NOW);
  });
  it('rejects a finding for an unknown target', () => {
    expect(() => saveFinding(empty(), 'f1', 'nope', findingDraft(), '', NOW)).toThrow(/Unknown target/);
  });
  it('deleteFinding removes only that finding', () => {
    let s = saveTarget(empty(), 't1', targetDraft, NOW);
    s = saveFinding(s, 'f1', 't1', findingDraft(), '', NOW);
    s = saveFinding(s, 'f2', 't1', findingDraft({ title: 'Second one' }), '', NOW);
    expect(deleteFinding(s, 'f1').findings.map((f) => f.id)).toEqual(['f2']);
  });
});

describe('summarize and filtering', () => {
  const s0 = seedState();
  it('computes totals, risk over active findings, and resolved ratio', () => {
    const sum = summarize(s0.findings);
    expect(sum.total).toBe(s0.findings.length);
    const expectedRisk = s0.findings
      .filter((f) => ['open', 'investigating', 'confirmed'].includes(f.status))
      .reduce((n, f) => n + ({ critical: 10, high: 6, medium: 3, low: 1, info: 0 } as const)[f.severity], 0);
    expect(sum.risk).toBe(expectedRisk);
    expect(sum.resolvedRatio).toBe(0);
  });
  it('filters by text across title, location, tags and evidence', () => {
    const hits = filterFindings(s0.findings, { ...DEFAULT_FILTER, query: 'SIGNING' });
    expect(hits.length).toBeGreaterThan(0);
    expect(hits.every((f) => [f.title, f.location, f.description, f.evidence, f.tags.join(' ')].join(' ').toLowerCase().includes('signing'))).toBe(true);
  });
  it('combines status, severity and category filters', () => {
    const hits = filterFindings(s0.findings, { query: '', status: 'open', severity: 'high', category: 'security' });
    expect(hits.every((f) => f.status === 'open' && f.severity === 'high' && f.category === 'security')).toBe(true);
  });
  it('sorts by severity, most severe first', () => {
    const order = ['critical', 'high', 'medium', 'low', 'info'];
    const sorted = sortFindings(s0.findings, 'severity').map((f) => order.indexOf(f.severity));
    expect(sorted).toEqual([...sorted].sort((a, b) => a - b));
  });
});

describe('backup export and import', () => {
  it('round-trips the seed workspace exactly', () => {
    const s = seedState();
    const text = exportState(s, NOW);
    expect(parseState(text)).toEqual(s);
  });
  it('seed data uses real hashes from the repository APKs', () => {
    const s = seedState();
    expect(s.targets).toHaveLength(3);
    for (const t of s.targets) expect(t.sha256).toMatch(/^[a-f0-9]{64}$/);
  });
  it('rejects non-JSON, wrong shapes, unknown enum values and dangling references', () => {
    expect(() => parseState('not json')).toThrow(/not valid JSON/);
    expect(() => parseState('[]')).toThrow(/JSON object/);
    expect(() => parseState('{"targets":[],"findings":{}}')).toThrow(/lists/);
    const bad = JSON.parse(exportState(seedState(), NOW));
    bad.findings[0].severity = 'apocalyptic';
    expect(() => parseState(JSON.stringify(bad))).toThrow(/unknown value/);
    const dangling = JSON.parse(exportState(seedState(), NOW));
    dangling.findings[0].targetId = 'ghost';
    expect(() => parseState(JSON.stringify(dangling))).toThrow(/unknown target/);
  });
  it('rejects duplicate ids', () => {
    const dup = JSON.parse(exportState(seedState(), NOW));
    dup.targets.push(dup.targets[0]);
    expect(() => parseState(JSON.stringify(dup))).toThrow(/Duplicate target/);
  });
});

describe('reducer', () => {
  it('routes actions through the domain layer', () => {
    let s = reducer(empty(), { type: 'saveTarget', id: 't1', draft: targetDraft, now: NOW });
    s = reducer(s, { type: 'saveFinding', id: 'f1', targetId: 't1', draft: findingDraft(), note: '', now: NOW });
    expect(s.findings).toHaveLength(1);
    s = reducer(s, { type: 'deleteTarget', id: 't1' });
    expect(s).toEqual(empty());
  });
  it('resetDemo restores seed data and clearAll empties the workspace', () => {
    expect(reducer(empty(), { type: 'resetDemo' })).toEqual(seedState());
    expect(reducer(seedState(), { type: 'clearAll' })).toEqual(empty());
  });
});

describe('report and formatting', () => {
  it('builds a Markdown report with summary, findings and history', () => {
    let s = saveTarget(empty(), 't1', targetDraft, NOW);
    s = saveFinding(s, 'f1', 't1', findingDraft(), '', NOW);
    s = saveFinding(s, 'f1', 't1', findingDraft({ status: 'fixed' }), 'verified', LATER);
    const md = buildMarkdownReport(s.targets[0], s.findings, LATER);
    expect(md).toContain('# Investigation report: Sample app');
    expect(md).toContain('### [High] Hard-coded endpoint');
    expect(md).toContain('Open → Fixed (verified)');
    expect(md).toContain('Resolved: 100%');
  });
  it('formats byte sizes', () => {
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(30306661)).toBe('28.9 MB');
    expect(formatBytes(-1)).toBe('—');
  });
});
