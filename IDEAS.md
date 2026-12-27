# Idea: Move APK binaries out of Git history

## Problem
This repository currently stores three Android APK files (about 100 MB combined):

- `Soul Browser v1.4.86 (Premium).apk` (~30 MB)
- `Soul Browser v1.6.45 Modded by Getmodpc.net.apk` (~34 MB)
- `com.mycompany.app.soulbrowser_1.4.13-413_minAPI21(...)_apkmirror.com.apk` (~37 MB)

Every clone downloads all of this, and every new APK version adds permanently to Git history.

## Proposal
1. Publish each APK as a GitHub Release asset (tagged by version) instead of committing it.
2. Add a short `README.md` table listing each version, its source, and its download link.
3. Add `*.apk` to `.gitignore` so future binaries are not committed by accident.
4. Optionally, if the APKs must stay in the repo, track them with Git LFS.

## Why it is worth doing
- Smaller clones and faster checkouts.
- Clear version history through release tags.
- Keeps the repo focused on source and documentation.

## Open questions
- Are these APKs redistributable? The "Premium" and "Modded" builds may have licensing issues, so check before publishing them publicly.
- Should old versions be kept, or only the latest?
