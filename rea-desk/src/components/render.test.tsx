import { describe, expect, it } from 'vitest';
import { renderToStaticMarkup } from 'react-dom/server';
import { createRef } from 'react';
import { Dashboard } from './Dashboard';
import { TargetView } from './TargetView';
import { Sidebar } from './Sidebar';
import { FindingEditor, TargetEditor } from './Editors';
import { DEFAULT_FILTER } from '../domain';
import { seedState } from '../seed';

const state = seedState();
const target = state.targets[0];
const findings = state.findings.filter((f) => f.targetId === target.id);

describe('component render smoke tests (seed data)', () => {
  it('renders the overview with stats, rankings and recent activity', () => {
    const html = renderToStaticMarkup(
      <Dashboard targets={state.targets} findings={state.findings} onOpenTarget={() => {}} onNewTarget={() => {}} />,
    );
    expect(html).toContain('Overview');
    expect(html).toContain('Risk score');
    expect(html).toContain('Targets by risk');
    expect(html).toContain('Recently updated');
  });

  it('renders the empty overview when there are no targets', () => {
    const html = renderToStaticMarkup(
      <Dashboard targets={[]} findings={[]} onOpenTarget={() => {}} onNewTarget={() => {}} />,
    );
    expect(html).toContain('Start your first investigation');
  });

  it('renders a target workspace with its findings and the hash', () => {
    const html = renderToStaticMarkup(
      <TargetView
        target={target}
        findings={findings}
        filter={DEFAULT_FILTER}
        sort="severity"
        searchRef={createRef<HTMLInputElement>()}
        onFilter={() => {}}
        onSort={() => {}}
        onEditTarget={() => {}}
        onDeleteTarget={() => {}}
        onNewFinding={() => {}}
        onOpenFinding={() => {}}
        onExportReport={() => {}}
      />,
    );
    expect(html).toContain(target.name);
    expect(html).toContain(target.sha256);
    expect(html).toContain(findings[0].title);
    expect(html).toContain('Search findings');
  });

  it('shows the empty state when filters hide everything', () => {
    const html = renderToStaticMarkup(
      <TargetView
        target={target}
        findings={findings}
        filter={{ ...DEFAULT_FILTER, query: 'zzz-no-match-zzz' }}
        sort="severity"
        searchRef={createRef<HTMLInputElement>()}
        onFilter={() => {}}
        onSort={() => {}}
        onEditTarget={() => {}}
        onDeleteTarget={() => {}}
        onNewFinding={() => {}}
        onOpenFinding={() => {}}
        onExportReport={() => {}}
      />,
    );
    expect(html).toContain('No findings match these filters.');
  });

  it('renders the sidebar with every target and the theme toggle', () => {
    const html = renderToStaticMarkup(
      <Sidebar
        targets={state.targets} findings={state.findings} view="dashboard" theme="dark"
        onView={() => {}} onNewTarget={() => {}} onToggleTheme={() => {}} onExport={() => {}}
        onImport={() => {}} onReset={() => {}} onClear={() => {}}
      />,
    );
    for (const t of state.targets) expect(html).toContain(t.name);
    expect(html).toContain('Light theme');
  });

  it('renders the finding and target editors in both create and edit modes', () => {
    const edit = renderToStaticMarkup(
      <FindingEditor finding={findings[0]} onSave={() => {}} onDelete={() => {}} onClose={() => {}} />,
    );
    expect(edit).toContain('Edit finding');
    expect(edit).toContain('History');
    const create = renderToStaticMarkup(<FindingEditor onSave={() => {}} onClose={() => {}} />);
    expect(create).toContain('New finding');
    const targetEdit = renderToStaticMarkup(<TargetEditor target={target} onSave={() => {}} onClose={() => {}} />);
    expect(targetEdit).toContain('Edit target');
  });
});
