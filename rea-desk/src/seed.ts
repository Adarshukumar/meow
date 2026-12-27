import type { AppState, Finding, Target } from './types';
import { exportState, parseState } from './domain';

/*
 * Demo data. Hashes and sizes were read from the APK files in the repository,
 * and check results come from `rea audit-release-exposure` runs on each file.
 * Checks that REA could not complete are recorded as open items, not as passes.
 */
const T0 = '2026-12-27T09:00:00.000Z';
const T1 = '2026-12-27T10:30:00.000Z';
const T2 = '2026-12-27T11:15:00.000Z';

const targets: Target[] = [
  {
    id: 'tgt_premium_148',
    name: 'Soul Browser 1.4.86 (Premium)',
    fileName: 'Soul Browser v1.4.86 (Premium).apk',
    sha256: 'c54ed7063d688fb832a444099ce10569328706e8dd96b7ea6954c096f0d70807',
    sizeBytes: 30306661,
    format: 'apk',
    tags: ['android', 'browser', 'premium'],
    notes: 'Release-exposure audit run with rea 7.2.0. Manifest and credential checks still need a deeper pass.',
    createdAt: T0,
  },
  {
    id: 'tgt_modded_145',
    name: 'Soul Browser 1.6.45 (Modded)',
    fileName: 'Soul Browser v1.6.45 Modded by Getmodpc.net.apk',
    sha256: '014a52529e0cb31a19b1206fc6c5269c87bfee60606e90ba06567139e0bac41b',
    sizeBytes: 34487740,
    format: 'apk',
    tags: ['android', 'browser', 'third-party'],
    notes: 'Third-party modified build. Treat as untrusted until its signing certificate is verified.',
    createdAt: T1,
  },
  {
    id: 'tgt_apkmirror_1413',
    name: 'Soul Browser 1.4.13 (APKMirror)',
    fileName: 'com.mycompany.app.soulbrowser_1.4.13-413_minAPI21(arm64-v8a,armeabi-v7a,x86,x86_64)(nodpi)_apkmirror.com.apk',
    sha256: '8e44150e610b70c1143240a56a986acbe0461505e24102646e1681675c6f951f',
    sizeBytes: 37215411,
    format: 'apk',
    tags: ['android', 'browser', 'mirror', 'multi-abi'],
    notes: 'Multi-ABI build (arm64-v8a, armeabi-v7a, x86, x86_64) with minAPI 21.',
    createdAt: T2,
  },
];

const f = (
  id: string,
  targetId: string,
  title: string,
  o: Pick<Finding, 'category' | 'severity' | 'status' | 'location' | 'description' | 'evidence' | 'tags'>,
  at: string,
): Finding => ({
  id,
  targetId,
  title,
  ...o,
  createdAt: at,
  updatedAt: at,
  history: [{ at, from: null, to: o.status, note: 'Created from audit' }],
});

const findings: Finding[] = [
  f('fnd_p1', 'tgt_premium_148', 'Android manifest was not assessed', {
    category: 'security', severity: 'medium', status: 'open',
    location: 'AndroidManifest.xml',
    description: 'Exported components, dangerous permissions and the debuggable flag are unknown. Decode the manifest with decode-android-resources next.',
    evidence: 'android.manifest: not_assessed (rea audit-release-exposure)',
    tags: ['manifest', 'next-step'],
  }, T0),
  f('fnd_p2', 'tgt_premium_148', 'Credential markers were not scanned', {
    category: 'security', severity: 'high', status: 'open',
    location: 'assets/ and lib/',
    description: 'The credential scan reported unknown: 0 members scanned, 3766 skipped. Hard-coded keys could exist unnoticed.',
    evidence: 'text.credential_markers: unknown, scanned_members 0, skipped_members 3766',
    tags: ['secrets'],
  }, T0),
  f('fnd_p3', 'tgt_premium_148', 'JavaScript source maps not assessed', {
    category: 'architecture', severity: 'low', status: 'open',
    location: 'assets/ (JavaScript bundles)',
    description: 'No source maps were evaluated because the bundles were skipped. Shipped sourcesContent would expose app logic.',
    evidence: 'javascript.source_maps: unknown, skipped 3766',
    tags: ['javascript'],
  }, T0),
  f('fnd_p4', 'tgt_premium_148', 'No extractable packaged payload observed', {
    category: 'security', severity: 'info', status: 'confirmed',
    location: 'packaging',
    description: 'The audit did not find an extractable payload inside the package.',
    evidence: 'packaging.extractable_payload: not_observed',
    tags: ['packaging'],
  }, T0),

  f('fnd_m1', 'tgt_modded_145', 'Unofficial build: verify signing certificate', {
    category: 'security', severity: 'high', status: 'open',
    location: 'META-INF/ (signing block)',
    description: 'The file name says it was modified by a third party. Compare its signing certificate with the official publisher before installing.',
    evidence: 'File name: "Modded by Getmodpc.net"',
    tags: ['signing', 'supply-chain'],
  }, T1),
  f('fnd_m2', 'tgt_modded_145', 'Credential markers were not scanned', {
    category: 'security', severity: 'high', status: 'investigating',
    location: 'assets/ and lib/',
    description: 'Same unassessed credential scan as the official build. A modified build should be checked more closely.',
    evidence: 'text.credential_markers: unknown, skipped_members 3766',
    tags: ['secrets'],
  }, T1),
  f('fnd_m3', 'tgt_modded_145', 'Manifest permissions differ from the official build', {
    category: 'privacy', severity: 'medium', status: 'open',
    location: 'AndroidManifest.xml',
    description: 'Compare the permissions requested here with the 1.4.86 manifest once it has been decoded.',
    evidence: 'Pending decode-android-resources',
    tags: ['permissions', 'compare'],
  }, T1),

  f('fnd_a1', 'tgt_apkmirror_1413', 'Older 1.4.13 release: check bundled native libraries', {
    category: 'security', severity: 'medium', status: 'open',
    location: 'lib/ (arm64-v8a, armeabi-v7a, x86, x86_64)',
    description: 'This is an older release with several native ABIs. Check the bundled libraries against known vulnerability reports.',
    evidence: 'Four native ABIs, minAPI 21',
    tags: ['native', 'old-release'],
  }, T2),
  f('fnd_a2', 'tgt_apkmirror_1413', 'Release-exposure audit was not complete', {
    category: 'security', severity: 'low', status: 'open',
    location: 'APK (whole file)',
    description: 'Most checks returned unknown or not assessed. Re-run the audit after the extraction tools are available.',
    evidence: 'rea audit-release-exposure: 3 unknown, 1 not assessed',
    tags: ['audit'],
  }, T2),
];

export function seedState(): AppState {
  // Round-trip through the validator so the seed can never drift out of the schema.
  return parseState(exportState({ targets, findings }, T0));
}
