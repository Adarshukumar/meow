# REA Desk

A local-first workspace for reverse-engineering investigations. Track the binaries
and packages you analyze, log findings with severity, status and evidence, keep an
audit trail of every status change, and export Markdown reports or JSON backups.

It is built to pair with [REA (Reverse Engineer Anything)](https://github.com/morluto/rea):
REA produces the evidence (for example `rea audit-release-exposure`), and REA Desk
keeps the findings, decisions and reports organized.

## Features

- **Overview dashboard**: totals, active findings, a weighted risk score, resolved %,
  severity breakdown, targets ranked by risk, and recent activity.
- **Targets**: name, file, SHA-256, size, format, tags and notes for each artifact.
- **Findings**: severity, status, category, location, description, evidence and tags.
- **Audit trail**: every status change is recorded with a required reason and timestamp.
- **Search and filters**: full-text search plus status, severity and category filters,
  with sorting by severity, recency or title.
- **Reports**: download a Markdown report per target (summary, sorted findings, history).
- **Backups**: export everything to JSON and import it back. Imports are validated
  before anything is replaced.
- **Persistence**: the workspace is saved in `localStorage`, so it survives reloads.
- **Themes**: dark (default) and light, following your choice.
- **Keyboard**: `/` search, `n` new finding, `t` new target, `Esc` close dialogs.
- **Demo data**: three seeded targets based on the APKs in this repository. Their SHA-256
  hashes and sizes are real, and the findings come from `rea audit-release-exposure` runs.
  Checks that REA could not complete are logged as open items, not as passes.

## Run it

Requires Node.js 20 or newer.

```bash
npm install
npm run dev        # http://localhost:5173
npm test           # unit and render tests
npm run build      # typecheck + production build into dist/
npm run preview    # serve the built app on port 4173
```

## Project layout

```
src/
  domain.ts         Pure business logic: validation, summaries, filters, import/export, reports
  domain.test.ts    Unit tests for the domain layer
  store.ts          Reducer that routes every mutation through the domain layer
  storage.ts        localStorage persistence (workspace + theme)
  seed.ts           Demo workspace built from the repository APKs and REA audit output
  types.ts          Shared types
  App.tsx           App shell, modals, keyboard shortcuts, import/export wiring
  components/       Sidebar, Dashboard, TargetView, Editors, shared UI primitives
  components/render.test.tsx  Render smoke tests for the main screens
  styles.css        Theme variables, layout and responsive rules
```

## Using REA with REA Desk

REA is a Node-based CLI (`rea-agents` on npm). It needs Node.js 22.23.4 or newer
(or 24.22.1+, or 26.12.1+). Install it in a folder outside your analysis targets:

```bash
npm install rea-agents@latest
npx rea audit-release-exposure "path/to/app.apk" > audit.yaml
```

Record the result as a finding in REA Desk, paste the relevant lines into the
Evidence field, and export a report when the investigation is complete.

## Data and privacy

Everything stays in your browser. Nothing is sent to a server. Use Export to make
a backup before clearing data or resetting to demo data.
