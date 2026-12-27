# Upstream source (vendored copy)

- Source: https://github.com/BareBrowser/bare-browser
- Cloned: 2026-12-27 (shallow), upstream commit `4cf0cd34d67f4e7b4a75a612439c6f3454526015` ("2.3.0", 2026-12-24)
- License: BSD 3-Clause (see LICENSE / NOTICE) — includes modifications to Chromium source code (also BSD-style)
- Form: verbatim working tree (only `.git` removed). This is the patch-series
  base adopted for RAGO: 524 patches against Chromium 159.0.8154.112, applied
  with `git apply --index patches/*.patch` inside the Docker builder
  (see BUILDING.md and docs/build-from-source.md; requires ~32 GB RAM, ~100 GB disk).
- Analysis of this codebase in this repo: `../reports/bare-browser/`
