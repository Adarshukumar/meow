/* ══════════════════════════════════════════════════════════════
   RAGO Browser v1.0.0 — features.js
   Settings UI · Downloads · Torrent · Sniffer · Reader · Translate
   TTS · Userscripts · Scan/OCR · Lock · Cast · Image viewer
   ══════════════════════════════════════════════════════════════ */
'use strict';
const F = RAGO.features;
/* NOTE: $, $$, esc, uid, hostOf, fmtBytes, ago, S, DB are declared in app.js
   and shared through the global lexical scope — do NOT redeclare them here. */

/* ── Dynamic modal helper ───────────────────────────────────── */
function syncScrim() {
  const anyStatic = ['scriptEditor', 'scanModal', 'permModal'].some(id => { const e = document.getElementById(id); return e && !e.hidden; });
  const anyDyn = !!$('.modalSheet.dyn');
  $('#modalScrim').hidden = !(anyStatic || anyDyn);
}
function openDynModal(html, cls = '') {
  closeDynModals();
  const m = document.createElement('div');
  m.className = 'modalSheet dyn ' + cls; m.setAttribute('role', 'dialog'); m.setAttribute('aria-modal', 'true');
  m.innerHTML = html; document.body.appendChild(m); syncScrim(); return m;
}
function closeDynModals() { $$('.modalSheet.dyn').forEach(m => m.remove()); syncScrim(); }
function showStaticModal(id) { const e = $('#' + id); if (e) e.hidden = false; syncScrim(); }
function hideStaticModal(id) { const e = $('#' + id); if (e) e.hidden = true; syncScrim(); }
$('#modalScrim')?.addEventListener('click', () => { closeDynModals(); ['scriptEditor', 'scanModal', 'permModal'].forEach(hideStaticModal); stopCamera(); denyPerm(false); });
let permResolve = null;
function denyPerm(v) { if (permResolve) { const r = permResolve; permResolve = null; r(v); } }
function askPermission({ icon = '🔐', title, text, host, feature }) {
  return new Promise(res => {
    const remembered = host && feature ? RAGO.sites[host]?.perms?.[feature] : undefined;
    if (remembered !== undefined) return res(remembered);
    permResolve = res;
    $('#permIcon').textContent = icon; $('#permTitle').textContent = title; $('#permText').textContent = text;
    $('#permSite').textContent = host || ''; $('#permRemember').checked = false;
    showStaticModal('permModal');
    const done = v => {
      hideStaticModal('permModal');
      if (v && $('#permRemember').checked && host && feature) {
        const cur = RAGO.sites[host] || {}; RAGO.setSite(host, { perms: { ...(cur.perms || {}), [feature]: true } });
      }
      const r = permResolve; permResolve = null; if (r) r(v);
    };
    $('#permAllow').onclick = () => done(true);
    $('#permDeny').onclick = () => done(false);
  });
}
/* close buttons inside static modals (delegated) */
document.addEventListener('click', e => {
  const c = e.target.closest('[data-close-modal]');
  if (c) { const m = c.closest('.modalSheet'); if (m) { if (m.id === 'scanModal') stopCamera(); if (m.id === 'permModal') denyPerm(false); m.hidden = true; syncScrim(); } }
});

/* ── Save helpers ───────────────────────────────────────────── */
function saveBlob(blob, name) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob); a.download = name || 'download';
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 4000);
}
RAGO.saveBlob = saveBlob;
const extOf = name => ((String(name).split('?')[0].match(/\.([a-z0-9]{1,6})$/i) || [])[1] || '').toLowerCase();
function kindOf(nameOrUrl) {
  const e = extOf(nameOrUrl);
  if (['mp4', 'webm', 'mov', 'mkv', 'm4v'].includes(e)) return 'video';
  if (['mp3', 'm4a', 'ogg', 'wav', 'opus', 'aac'].includes(e)) return 'audio';
  if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'avif', 'svg', 'bmp'].includes(e)) return 'image';
  if (e === 'pdf') return 'pdf';
  if (['zip', 'cbz'].includes(e)) return 'zip';
  if (['epub'].includes(e)) return 'epub';
  if (['txt', 'md', 'log', 'html', 'htm', 'json', 'xml', 'csv'].includes(e)) return 'text';
  return 'file';
}
function nameFromUrl(url, fallback = 'download') {
  try { const p = new URL(url).pathname; const n = decodeURIComponent(p.split('/').filter(Boolean).pop() || ''); return n && n.length < 120 ? n : fallback; } catch { return fallback; }
}
RAGO.kindOf = kindOf; RAGO.nameFromUrl = nameFromUrl;

/* ═══ Downloads engine ════════════════════════════════════════ */
const DL = { records: [], active: new Map(), queue: [], running: 0 };
RAGO.DL = DL;
function dlStrip(r) { const { _blob, _ctl, blobUrl, ...rest } = r; return { ...rest, status: r.done ? 'done' : (r.status || 'done'), done: true }; }
function updateDlBadge() {
  const n = DL.active.size + DL.queue.length;
  const b = $('#dlBadge'); if (b) { b.hidden = n === 0; b.textContent = n; }
}
async function pumpDL() {
  while (DL.running < Math.max(1, S.downloadConcurrent || 3) && DL.queue.length) {
    const rec = DL.queue.shift(); DL.running++; runDownload(rec).finally(() => { DL.running--; pumpDL(); });
  }
  updateDlBadge();
}
function addDownload(url, name, via = 'direct') {
  if (!url) return null;
  const rec = { id: uid() + Date.now(), url, name: name || nameFromUrl(url), kind: kindOf(name || url), size: 0, got: 0, done: false, error: '', status: 'queued', ts: Date.now(), via };
  DL.records.unshift(rec);
  DB.put('downloads', { ...rec }).catch(() => {});
  DL.queue.push(rec); renderDownloads(); pumpDL();
  RAGO.toast('Downloading ' + rec.name);
  return rec;
}
RAGO.addDownload = addDownload;
async function runDownload(rec) {
  rec.status = 'downloading'; rec.error = ''; renderDownloads();
  const ctl = { cancel: false }; rec._ctl = ctl; DL.active.set(rec.id, rec);
  const src = /^https?:\/\//i.test(rec.url) ? '/api/proxy?url=' + encodeURIComponent(rec.url) : rec.url;
  try {
    const resp = await fetch(src);
    if (!resp.ok && resp.status !== 206) throw new Error('HTTP ' + resp.status);
    const total = +resp.headers.get('content-length') || 0;
    const reader = resp.body.getReader(); const chunks = []; let got = 0; let last = 0;
    for (;;) {
      const { done, value } = await reader.read(); if (done) break;
      if (ctl.cancel) { reader.cancel().catch(() => {}); throw new Error('cancelled'); }
      chunks.push(value); got += value.length; rec.got = got; if (total) rec.size = total;
      const now = Date.now(); if (now - last > 250) { last = now; renderDownloads(); }
    }
    const blob = new Blob(chunks, { type: resp.headers.get('content-type') || '' });
    rec._blob = blob; rec.blobUrl = URL.createObjectURL(blob);
    rec.done = true; rec.status = 'done'; rec.size = blob.size; rec.got = blob.size; rec.kind = kindOf(rec.name) === 'file' ? kindOf(blob.type || '') : rec.kind;
    await DB.put('downloads', dlStrip(rec)).catch(() => {});
    RAGO.toast('Downloaded ' + rec.name);
  } catch (e) {
    rec.status = e.message === 'cancelled' ? 'cancelled' : 'error'; rec.error = e.message;
    RAGO.toast(e.message === 'cancelled' ? 'Download cancelled' : 'Download failed: ' + rec.name);
  }
  DL.active.delete(rec.id); renderDownloads(); updateDlBadge();
}
function renderDownloads() {
  const box = $('#downloadList'); if (!box) return;
  if (!DL.records.length) { box.innerHTML = '<div class="emptyNote">No downloads yet. Media found on pages and torrent files land here.</div>'; return; }
  const icon = k => ({ video: '🎬', audio: '🎵', image: '🖼', pdf: '📕', zip: '🗜', epub: '📖', text: '📄', file: '📦' }[k] || '📦');
  box.innerHTML = DL.records.map(r => {
    const pct = r.size ? Math.min(100, Math.round(r.got / r.size * 100)) : 0;
    const prog = (r.status === 'downloading' || r.status === 'queued') ? `<div class="progressTrack"><i style="width:${r.status === 'queued' ? 4 : pct}%"></i></div>` : '';
    const meta = r.status === 'done' ? `${fmtBytes(r.size)} · ${ago(r.ts)}`
      : r.status === 'downloading' ? `${fmtBytes(r.got)}${r.size ? ' / ' + fmtBytes(r.size) + ' · ' + pct + '%' : ''}`
      : r.status === 'queued' ? 'Queued…' : r.status === 'cancelled' ? 'Cancelled' : 'Failed: ' + esc(r.error || '');
    const acts = [];
    if (r.status === 'downloading') acts.push(`<button class="btn" data-dlact="cancel" data-id="${r.id}">Cancel</button>`);
    if (r.status === 'error' || r.status === 'cancelled') acts.push(`<button class="btn primary" data-dlact="retry" data-id="${r.id}">Retry</button>`);
    if (r.done) {
      if (['video', 'audio'].includes(r.kind)) acts.push(`<button class="btn primary" data-dlact="play" data-id="${r.id}">Play</button>`);
      if (r.kind === 'image') acts.push(`<button class="btn" data-dlact="view" data-id="${r.id}">View</button>`);
      if (r.kind === 'zip') acts.push(`<button class="btn" data-dlact="read" data-id="${r.id}">Read comic</button>`);
      if (r.kind === 'epub' || r.kind === 'text') acts.push(`<button class="btn" data-dlact="read" data-id="${r.id}">Read</button>`);
      acts.push(`<button class="btn" data-dlact="save" data-id="${r.id}">Save file</button>`);
    }
    return `<div class="listRow" style="cursor:default">
      <span class="lrIcon">${icon(r.kind)}</span>
      <span class="lrMain"><b>${esc(r.name)}</b><small>${meta}</small>${prog}<span style="display:flex;gap:6px;margin-top:7px;flex-wrap:wrap">${acts.join('')}</span></span>
      <button class="lrAct" data-dlact="del" data-id="${r.id}" title="Remove record">✕</button></div>`;
  }).join('');
  $$('[data-dlact]', box).forEach(b => b.onclick = async e => {
    e.stopPropagation();
    const rec = DL.records.find(x => x.id === b.dataset.id); if (!rec) return;
    const act = b.dataset.dlact;
    if (act === 'cancel' && rec._ctl) rec._ctl.cancel = true;
    if (act === 'retry') { rec.status = 'queued'; rec.error = ''; DL.queue.push(rec); renderDownloads(); pumpDL(); }
    if (act === 'del') { DL.records = DL.records.filter(x => x.id !== rec.id); await DB.del('downloads', rec.id).catch(() => {}); renderDownloads(); }
    if (act === 'save') { if (rec._blob) saveBlob(rec._blob, rec.name); else addDownload(rec.url, rec.name); }
    if (act === 'play') openPlayer(rec.blobUrl || rec.url, rec.name, rec.kind);
    if (act === 'view') openImage(rec.blobUrl || rec.url, rec.name);
    if (act === 'read') openReadable(rec);
  });
}
RAGO.renderers.panelDownloads = renderDownloads;
async function loadDownloads() {
  DL.records = (await DB.all('downloads').catch(() => [])).sort((a, b) => b.ts - a.ts)
    .map(r => ({ ...r, done: true, status: 'done', kind: r.kind || kindOf(r.name || r.url) }));
  renderDownloads();
}
async function ensureBlob(rec) {
  if (rec._blob) return rec._blob;
  const src = /^https?:/.test(rec.url) ? '/api/proxy?url=' + encodeURIComponent(rec.url) : rec.url;
  const resp = await fetch(src); if (!resp.ok) throw new Error('HTTP ' + resp.status);
  rec._blob = await resp.blob(); rec.blobUrl = URL.createObjectURL(rec._blob); return rec._blob;
}
async function openReadable(rec) {
  RAGO.toast('Opening ' + rec.name + '…');
  try {
    const blob = await ensureBlob(rec);
    if (rec.kind === 'pdf') { window.open(URL.createObjectURL(blob), '_blank'); return; }
    if (rec.kind === 'zip') return openComic(blob, rec.name);
    if (rec.kind === 'epub') return openEpub(blob, rec.name);
    const text = await blob.text();
    openTextModal(rec.name, text);
  } catch (e) { RAGO.toast('Could not open: ' + e.message); }
}
function openTextModal(title, text) {
  const m = openDynModal(`<div class="modalHead"><h3>${esc(title)}</h3><span class="panelSpacer"></span><button class="iconBtn" data-close-modal>✕</button></div><pre id="txtPre" style="white-space:${S.textWrap === false ? 'pre' : 'pre-wrap'};max-height:62vh;overflow:auto;background:var(--card);border:1px solid var(--line);border-radius:14px;padding:16px;font-size:13.5px;line-height:1.65">${esc(text.slice(0, 400000))}</pre>
  <div class="modalRow"><button class="btn" id="txtTts">Read aloud</button><button class="btn primary" data-close-modal>Close</button></div>`, 'wide');
  m.querySelector('#txtTts').onclick = () => speak(text.slice(0, 6000));
}
async function openComic(blob, name) {
  if (!window.JSZip) return RAGO.toast('Comic reader unavailable (JSzip failed to load)');
  RAGO.toast('Unpacking comic…');
  const zip = await JSZip.loadAsync(blob);
  const files = Object.values(zip.files).filter(f => !f.dir && /\.(png|jpe?g|webp|gif|avif)$/i.test(f.name)).sort((a, b) => a.name.localeCompare(b.name));
  if (!files.length) return RAGO.toast('No image pages found in this archive');
  const urls = [];
  for (const f of files.slice(0, 300)) { const b = await f.async('blob'); urls.push(URL.createObjectURL(b)); }
  const m = openDynModal(`<div class="modalHead"><h3>🗜 ${esc(name)}</h3><span class="panelMeta">${files.length} pages</span><span class="panelSpacer"></span><button class="iconBtn" data-close-modal>✕</button></div>
  <div style="overflow-y:auto;max-height:68vh;display:flex;flex-direction:column;gap:8px;background:#05070c;border-radius:14px;padding:10px">${urls.map(u => `<img src="${u}" style="width:100%;border-radius:8px" alt="Comic page">`).join('')}</div>
  <div class="modalRow"><button class="btn primary" data-close-modal>Close reader</button></div>`, 'wide');
}
async function openEpub(blob, name) {
  if (!window.JSZip) return RAGO.toast('EPUB reader unavailable (JSzip failed to load)');
  const zip = await JSZip.loadAsync(blob);
  const chapters = Object.values(zip.files).filter(f => !f.dir && /\.x?html?$/i.test(f.name)).sort((a, b) => a.name.localeCompare(b.name));
  let text = '';
  for (const f of chapters.slice(0, 12)) {
    const html = await f.async('string');
    const doc = new DOMParser().parseFromString(html, 'text/html');
    doc.querySelectorAll('script,style').forEach(x => x.remove());
    text += '\n\n' + (doc.body?.textContent || '').replace(/\s+/g, ' ').trim();
    if (text.length > 300000) break;
  }
  openTextModal(name, text.trim() || 'No readable text found in this EPUB.');
}

/* ═══ Media player modal ══════════════════════════════════════ */
function playerSrc(url) { return /^https?:\/\//i.test(url) ? RAGO.proxyUrlFor(url) : url; }
function openPlayer(url, title, kind = 'video') {
  closeDynModals();
  const isAudio = kind === 'audio' || /\.(mp3|m4a|ogg|wav|opus|aac)(\?|$)/i.test(url);
  const m = openDynModal(`<div class="modalHead"><h3>${esc(title || 'Media')}</h3><span class="panelSpacer"></span><button class="iconBtn" data-close-modal>✕</button></div>
    ${isAudio ? '<div style="font-size:52px;text-align:center;padding:14px 0">🎵</div>' : ''}
    <${isAudio ? 'audio' : 'video'} id="dynMedia" controls playsinline style="width:100%;border-radius:14px;background:#000;max-height:62vh"></${isAudio ? 'audio' : 'video'}>
    <div class="modalRow" style="justify-content:flex-start">
      <button class="btn primary" id="plDl">⬇ Download</button>
      ${isAudio ? '' : '<button class="btn" id="plPip">Picture-in-picture</button>'}
      <button class="btn" id="plSpeed">Speed ${S.playbackSpeed || 1}×</button>
      <span class="panelSpacer"></span><button class="btn" data-close-modal>Close</button></div>`, 'wide');
  const media = m.querySelector('#dynMedia');
  media.src = playerSrc(url); media.playbackRate = S.playbackSpeed || 1;
  media.play().catch(() => {});
  const speeds = [1, 1.25, 1.5, 2, 0.75];
  m.querySelector('#plDl').onclick = () => { if (/^(blob:|data:)/.test(url)) { const a = document.createElement('a'); a.href = url; a.download = title || 'media'; a.click(); } else addDownload(url, title); };
  const pipB = m.querySelector('#plPip'); if (pipB) pipB.onclick = async () => { try { if (document.pictureInPictureElement) await document.exitPictureInPicture(); else await media.requestPictureInPicture(); } catch (e) { RAGO.toast('PiP unavailable: ' + e.message); } if (S.mediaPiP === false) RAGO.toast('Tip: enable PiP in Settings → Media player'); };
  m.querySelector('#plSpeed').onclick = e => { const cur = media.playbackRate; const nx = speeds[(speeds.indexOf(cur) + 1) % speeds.length] || 1; media.playbackRate = nx; e.target.textContent = 'Speed ' + nx + '×'; };
  m.addEventListener('click', e => { if (e.target.closest('[data-close-modal]')) { media.pause(); media.removeAttribute('src'); media.load(); } });
  $('#modalScrim').onclick = () => { media.pause(); closeDynModals(); };
  return media;
}
RAGO.openPlayer = openPlayer;

/* ═══ Torrent engine ══════════════════════════════════════════ */
let wt = null; const WTorrents = new Map();
function wtClass() {
  const W = window.RAGO_WEBTORRENT; if (!W) return null;
  return W.default || W.WebTorrent || W;
}
function wtClient() {
  if (wt) return wt;
  const WT = wtClass(); if (!WT) { RAGO.toast('Torrent engine failed to load'); return null; }
  wt = new WT({ maxConns: 55 });
  wt.on('error', e => console.warn('WebTorrent', e));
  return wt;
}
function addMagnet(magnet) {
  if (S.torrentEnabled === false) return RAGO.toast('Torrent is off — enable it in Settings → Torrent');
  const client = wtClient(); if (!client) return;
  const info = String(magnet || '').trim(); if (!info) return;
  const tor = client.add(info, err => { if (err) { RAGO.toast('Torrent error: ' + err.message); setTorrentStatus('Error: ' + err.message); } });
  const entry = { id: uid(), torrent: tor, magnet: info };
  WTorrents.set(tor.infoHash || entry.id, entry);
  tor.on('metadata', () => { WTorrents.set(tor.infoHash, entry); renderTorrent(); RAGO.toast('Torrent metadata ready'); });
  tor.on('done', () => { renderTorrent(); RAGO.toast('Torrent complete: ' + (tor.name || '')); });
  tor.on('error', e => { setTorrentStatus('Error: ' + e.message); renderTorrent(); });
  setTorrentStatus('Fetching metadata & peers from public trackers…');
  renderTorrent();
}
RAGO.features.addMagnet = addMagnet;
function setTorrentStatus(t) { const el = $('#torrentStatus'); if (el) el.textContent = t; }
function addTorrentData(data, name) {
  if (S.torrentEnabled === false) return RAGO.toast('Torrent is off — enable it in Settings → Torrent');
  const client = wtClient(); if (!client) return;
  const tor = client.add(data);
  const entry = { id: uid(), torrent: tor, magnet: name || 'torrent file' };
  WTorrents.set(entry.id, entry);
  tor.on('metadata', () => { WTorrents.set(tor.infoHash, entry); renderTorrent(); });
  tor.on('done', () => renderTorrent());
  setTorrentStatus('Added ' + (name || 'torrent'));
  renderTorrent();
}
setInterval(() => { if (openPanelIdSafe() === 'panelTorrent') renderTorrent(true); }, 1200);
function openPanelIdSafe() { return RAGO.openPanelId ? RAGO.openPanelId() : null; }
function renderTorrent(light) {
  const box = $('#torrentList'); if (!box) return;
  const entries = [...WTorrents.values()];
  if (!entries.length) { box.innerHTML = '<div class="emptyNote">No torrents yet. Paste a magnet link above — streaming starts while it downloads.</div>'; return; }
  box.innerHTML = entries.map(en => {
    const t = en.torrent; const pct = t.progress ? Math.round(t.progress * 100) : 0;
    const meta = t.metadata ? `${fmtBytes(t.downloaded)} / ${fmtBytes(t.length)} · ↓ ${fmtBytes(t.downloadSpeed)}/s · ↑ ${fmtBytes(t.uploadSpeed)}/s · ${t.numPeers} peers` : 'Fetching metadata…';
    const files = (t.files || []).slice(0, 10).map((f, i) => `
      <div class="listRow" style="padding:7px 8px"><span class="lrIcon" style="width:32px;height:32px;font-size:14px">${{ video: '🎬', audio: '🎵', image: '🖼' }[kindOf(f.name)] || '📄'}</span>
      <span class="lrMain"><b style="font-size:12.5px">${esc(f.name)}</b><small>${fmtBytes(f.length)}${f.done ? ' · ready' : ''}</small></span>
      ${kindOf(f.name) === 'video' || kindOf(f.name) === 'audio' ? `<button class="chipBtn" data-tact="stream" data-tid="${en.id}" data-fi="${i}">Stream</button>` : ''}
      <button class="chipBtn" data-tact="get" data-tid="${en.id}" data-fi="${i}">Save</button></div>`).join('');
    return `<div style="background:var(--card);border:1px solid var(--line);border-radius:16px;padding:12px;margin:8px 4px">
      <b style="font-size:13.5px">${esc(t.name || 'Untitled torrent')}</b>
      <div class="progressTrack"><i style="width:${pct}%"></i></div>
      <small style="display:block;margin:6px 0">${meta} · ${pct}%</small>${files}
      <div style="display:flex;gap:7px;margin-top:8px"><button class="btn" data-tact="pause" data-tid="${en.id}">${t.paused ? 'Resume' : 'Pause'}</button>
      <button class="btn danger" data-tact="remove" data-tid="${en.id}">Remove</button></div></div>`;
  }).join('');
  $$('[data-tact]', box).forEach(b => b.onclick = () => {
    const en = [...WTorrents.values()].find(x => x.id === b.dataset.tid); if (!en) return;
    const t = en.torrent; const file = t.files[+b.dataset.fi];
    if (b.dataset.tact === 'pause') { t.paused ? t.resume() : t.pause(); renderTorrent(); }
    if (b.dataset.tact === 'remove') { WTorrents.delete(t.infoHash); WTorrents.delete(en.id); t.destroy().catch(() => {}); renderTorrent(); }
    if (b.dataset.tact === 'get' && file) file.getBlob().then(blob => saveBlob(blob, file.name)).catch(e => RAGO.toast('Save failed: ' + e.message));
    if (b.dataset.tact === 'stream' && file) streamTorrentFile(en, file);
  });
}
RAGO.renderers.panelTorrent = () => renderTorrent();
async function streamTorrentFile(en, file) {
  closeDynModals();
  const m = openDynModal(`<div class="modalHead"><h3>🎬 ${esc(file.name)}</h3><span class="panelSpacer"></span><button class="iconBtn" data-close-modal>✕</button></div>
    <video id="torVideo" controls playsinline autoplay style="width:100%;border-radius:14px;background:#000;max-height:62vh"></video>
    <p class="finePrint" id="torNote">Streaming while downloading…</p>
    <div class="modalRow"><button class="btn" id="torSave">Save file</button><button class="btn primary" data-close-modal>Close</button></div>`, 'wide');
  const video = m.querySelector('#torVideo'); const note = m.querySelector('#torNote');
  m.querySelector('#torSave').onclick = () => file.getBlob().then(b => saveBlob(b, file.name)).catch(e => RAGO.toast('Save failed: ' + e.message));
  const isWebm = /\.webm$/i.test(file.name);
  const mime = isWebm ? 'video/webm; codecs="vp8, opus"' : 'video/mp4; codecs="avc1.640028, mp4a.40.2"';
  const fallback = async () => {
    note.textContent = 'Buffering file… (ready first, then play)';
    const b = await file.getBlob().catch(() => null);
    if (b) { video.src = URL.createObjectURL(b); video.play().catch(() => {}); note.textContent = 'Playing buffered file.'; }
    else note.textContent = 'Could not buffer this file.';
  };
  try {
    if (!window.MediaSource || !MediaSource.isTypeSupported(mime)) return fallback();
    const ms = new MediaSource(); video.src = URL.createObjectURL(ms);
    ms.addEventListener('sourceopen', async () => {
      try {
        const sb = ms.addSourceBuffer(mime);
        const reader = file.stream().getReader();
        const waitEnd = () => new Promise(r => sb.addEventListener('updateend', r, { once: true }));
        video.play().catch(() => {});
        for (;;) {
          const { done, value } = await reader.read(); if (done) break;
          if (sb.updating) await waitEnd();
          sb.appendBuffer(value); await waitEnd();
        }
        try { if (!sb.updating) ms.endOfStream(); } catch {}
        note.textContent = 'Streaming.';
      } catch (e) { console.warn('MSE stream failed, falling back', e); fallback(); }
    }, { once: true });
  } catch { fallback(); }
}

/* ═══ Media sniffer ═══════════════════════════════════════════ */
function scanTabMedia(tab) {
  if (!tab?.iframe) return [];
  let doc; try { doc = tab.iframe.contentDocument; } catch { return tab.media || []; }
  if (!doc) return tab.media || [];
  const found = new Map();
  const add = (src, kind, label) => { if (!src || /^data:/i.test(src)) return; const u = src; if (!found.has(u)) found.set(u, { url: u, kind, name: label || nameFromUrl(u, kind + ' file') }); };
  doc.querySelectorAll('video, audio').forEach(el => {
    const s = el.currentSrc || el.src; add(s, el.tagName === 'VIDEO' ? 'video' : 'audio');
    el.querySelectorAll('source').forEach(src => add(src.src, el.tagName === 'VIDEO' ? 'video' : 'audio', src.src.split('/').pop()));
  });
  doc.querySelectorAll('a[href]').forEach(a => { const h = a.href; const k = kindOf(h); if (['video', 'audio'].includes(k)) add(h, k, (a.textContent || '').trim().slice(0, 60) || undefined); });
  doc.querySelectorAll('img[src],img[currentSrc],source[srcset]').forEach(el => {
    const s = el.currentSrc || el.src; if (s && kindOf(s) === 'image') add(s, 'image');
  });
  tab.media = [...found.values()].sort((a, b) => ({ video: 0, audio: 1, image: 2 }[a.kind] - { video: 0, audio: 1, image: 2 }[b.kind]));
  tab.sniffCount = tab.media.filter(m => m.kind !== 'image').length;
  syncSniffUI(tab);
  return tab.media;
}
RAGO.scanTabMedia = scanTabMedia;
function syncSniffUI(tab) {
  const t = tab || RAGO.activeTab();
  $('#sniffCount').textContent = t?.sniffCount || 0;
  const fab = $('#sniffFab');
  if (fab) { fab.hidden = !(t && t.sniffCount > 0 && RAGO.currentScreen === 'browser'); $('#sniffFabCount').textContent = t?.sniffCount || 0; }
  if (S.downloadPromptSniff && t && t.sniffCount > 0 && !t._sniffPrompted) {
    t._sniffPrompted = true;
    RAGO.toast(t.sniffCount + ' media file(s) found — tap “Videos” to grab them');
  }
}
RAGO.syncSniffUI = syncSniffUI;
RAGO.renderers.panelSniff = function () {
  const tab = RAGO.activeTab(); const media = tab ? scanTabMedia(tab) : [];
  $('#sniffMeta').textContent = (tab?.host || '') + ' · DOM scan';
  const box = $('#sniffList');
  if (!media.length) { box.innerHTML = '<div class="emptyNote">No playable media detected by the DOM scan. Try pressing play on the page, then reopen this.</div>'; return; }
  const icon = k => ({ video: '🎬', audio: '🎵', image: '🖼' }[k]);
  box.innerHTML = media.map((m, i) => `
    <div class="listRow" data-sniff="${i}" role="button" tabindex="0" style="cursor:pointer">
      <span class="lrIcon">${icon(m.kind)}</span>
      <span class="lrMain"><b>${esc(m.name)}</b><small>${esc(m.url.slice(0, 110))}</small></span>
      <span style="display:flex;gap:5px">${m.kind === 'image' ? `<button class="chipBtn" data-sact="view" data-i="${i}">View</button>` : `<button class="chipBtn" data-sact="play" data-i="${i}">Play</button>`}<button class="chipBtn" data-sact="dl" data-i="${i}">⬇</button></span>
    </div>`).join('');
  $$('[data-sniff]', box).forEach(row => row.onclick = e => {
    if (e.target.closest('[data-sact]')) return;
    const m = media[+row.dataset.sniff];
    if (m.kind === 'image') openImage(m.url, m.name); else openPlayer(m.url, m.name, m.kind);
  });
  $$('[data-sact]', box).forEach(b => b.onclick = e => {
    e.stopPropagation(); const m = media[+b.dataset.i]; const act = b.dataset.sact;
    if (act === 'dl') addDownload(m.url, m.name);
    if (act === 'play') openPlayer(m.url, m.name, m.kind);
    if (act === 'view') openImage(m.url, m.name);
  });
};
setInterval(() => { const t = RAGO.activeTab(); if (t?.loaded && RAGO.currentScreen === 'browser') scanTabMedia(t); }, 6000);

/* ═══ Reader mode ═════════════════════════════════════════════ */
function extractArticle(doc) {
  if (!doc) return null;
  const clone = doc.cloneNode(true);
  clone.querySelectorAll('script,style,noscript,nav,footer,header,aside,form,button,iframe,svg').forEach(x => x.remove());
  const candidates = clone.querySelectorAll('article, main, [role="main"], section, div');
  let best = null, bestScore = -1;
  candidates.forEach(c => {
    const ps = c.querySelectorAll('p').length;
    const len = (c.textContent || '').trim().length;
    const score = ps * 1000 + len - (c.querySelectorAll('a').length * 40);
    if (len > 500 && score > bestScore) { bestScore = score; best = c; }
  });
  const root = best || clone.body || clone.documentElement;
  if (!root) return null;
  root.querySelectorAll('*').forEach(el => {
    [...el.attributes].forEach(a => { if (/^on/i.test(a.name) || a.name === 'style') el.removeAttribute(a.name); });
    if (el.tagName === 'A') { const h = el.getAttribute('href') || ''; if (/^javascript:/i.test(h)) el.removeAttribute('href'); }
  });
  return { title: doc.title || '', html: root.innerHTML, text: (root.textContent || '').trim() };
}
RAGO.extractArticle = extractArticle;
function openReader(tab) {
  tab = tab || RAGO.activeTab();
  let art = null;
  try { art = extractArticle(tab.iframe.contentDocument); } catch {}
  if (!art || art.text.length < 200) return RAGO.toast('Reader could not find article text on this page');
  $('#readerBody').innerHTML = `<h1>${esc(art.title || tab.host)}</h1>` + art.html;
  $('#readerBody').style.maxWidth = S.readingWidth === 'wide' ? '980px' : S.readingWidth === 'narrow' ? '600px' : '760px';
  $('#readerBody').style.fontFamily = S.forceSerif ? 'Georgia,"Times New Roman",serif' : '';
  $('#readerBody').style.background = S.readerSepia ? '#f6ecd7' : '';
  $('#readerBody').style.color = S.readerSepia ? '#433422' : '';
  RAGO.readerText = art.text;
  $('#readerView').hidden = false;
}
RAGO.openReader = openReader;

/* ═══ Translate + TTS ═════════════════════════════════════════ */
async function translateText(text, from, to) {
  const q = String(text).slice(0, 480);
  const url = 'https://api.mymemory.translated.net/get?q=' + encodeURIComponent(q) + '&langpair=' + encodeURIComponent((from || 'auto') + '|' + to);
  const r = await fetch('/api/fetch?url=' + encodeURIComponent(url));
  const j = await r.json();
  return j?.responseData?.translatedText || '';
}
async function translatePage(tab, to) {
  tab = tab || RAGO.activeTab(); to = to || S.translateTarget || 'en';
  let doc; try { doc = tab.iframe.contentDocument; } catch { return RAGO.toast('Page translation needs a proxied (same-origin) page'); }
  if (!doc) return RAGO.toast('Page translation needs a proxied (same-origin) page');
  const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT, { acceptNode(n) { const t = n.nodeValue.trim(); return t.length > 24 && !/^(script|style)$/i.test(n.parentNode?.tagName || '') ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_REJECT; } });
  const nodes = []; while (walker.nextNode()) nodes.push(walker.currentNode);
  if (!nodes.length) return RAGO.toast('No translatable text found');
  RAGO.toast('Translating ' + Math.min(nodes.length, 60) + ' blocks…');
  const from = (doc.documentElement.lang || 'auto').slice(0, 5) || 'auto';
  let done = 0;
  for (const n of nodes.slice(0, 60)) {
    try { const t = await translateText(n.nodeValue.trim(), from, to); if (t) { n.nodeValue = n.nodeValue.replace(n.nodeValue.trim(), t); done++; } } catch {}
  }
  RAGO.toast('Translation done (' + done + ' blocks)');
}
RAGO.translatePage = translatePage;
function speak(text) {
  if (!('speechSynthesis' in window)) return RAGO.toast('Text-to-speech is not available in this browser');
  const clean = String(text || '').replace(/\s+/g, ' ').trim(); if (!clean) return RAGO.toast('Nothing to read');
  speechSynthesis.cancel();
  const u = new SpeechSynthesisUtterance(clean.slice(0, 4000));
  u.rate = S.ttsRate || 1; u.pitch = S.ttsPitch || 1;
  const voices = speechSynthesis.getVoices();
  const v = voices.find(x => x.name === S.ttsVoice) || voices[0]; if (v) u.voice = v;
  u.onend = () => F._speaking = false;
  F._speaking = true;
  speechSynthesis.speak(u);
  RAGO.toast('Reading aloud… tap Listen again to stop');
}
function stopSpeak() { if ('speechSynthesis' in window) speechSynthesis.cancel(); F._speaking = false; }
RAGO.speak = speak; RAGO.stopSpeak = stopSpeak;
function pageText(tab) {
  try { return tab.iframe.contentDocument.body.innerText || ''; }
  catch { return tab?.title || ''; }
}
RAGO.pageText = pageText;

/* ═══ Userscripts ═════════════════════════════════════════════ */
function parseUserscript(code) {
  const meta = { name: 'Untitled script', match: [], include: [], runAt: 'document-end' };
  const block = (String(code).match(/\/\/ ==UserScript==([\s\S]*?)\/\/ ==\/UserScript==/) || [])[1] || '';
  block.split('\n').forEach(line => {
    const m = line.match(/@(\S+)\s+(.+)/); if (!m) return;
    const [, k, v] = m; const val = v.trim();
    if (k === 'name') meta.name = val;
    if (k === 'match') meta.match.push(val);
    if (k === 'include') meta.include.push(val);
    if (k === 'run-at') meta.runAt = val;
  });
  return meta;
}
RAGO.parseUserscript = parseUserscript;
function matchGlob(pat, url) {
  if (!pat) return false;
  const rx = new RegExp('^' + pat.replace(/[.+^${}()|[\]\\]/g, '\\$&').replace(/\*/g, '.*') + '$', 'i');
  return rx.test(url);
}
function scriptMatches(meta, url) {
  const pats = [...(meta.match || []), ...(meta.include || [])];
  if (!pats.length) return true;
  return pats.some(p => matchGlob(p, url));
}
RAGO.scriptMatches = scriptMatches;
/* self-contained GM shim (stringified into frames — no closure refs!) */
function __gmShim() {
  window.GM_getValue = function (k, d) { try { var v = localStorage.getItem('rago.gm.' + location.hostname + '.' + k); return v === null ? d : JSON.parse(v); } catch (e) { return d; } };
  window.GM_setValue = function (k, v) { try { localStorage.setItem('rago.gm.' + location.hostname + '.' + k, JSON.stringify(v)); } catch (e) {} };
  window.GM_deleteValue = function (k) { try { localStorage.removeItem('rago.gm.' + location.hostname + '.' + k); } catch (e) {} };
  window.GM_listValues = function () { var out = []; try { for (var i = 0; i < localStorage.length; i++) { var k = localStorage.key(i); if (k && k.indexOf('rago.gm.' + location.hostname + '.') === 0) out.push(k.slice(('rago.gm.' + location.hostname + '.').length)); } } catch (e) {} return out; };
  window.GM_xmlhttpRequest = function (o) {
    var id = 'xhr' + Math.random().toString(36).slice(2);
    var h = function (e) {
      if (e.data && e.data.type === 'rago-gm-xhr-result' && e.data.id === id) {
        window.removeEventListener('message', h);
        var r = { responseText: e.data.responseText || '', status: e.data.status || 0, finalUrl: e.data.finalUrl || '', readyState: 4, responseHeaders: '' };
        try { o.onreadystatechange && o.onreadystatechange(r); } catch (x) {}
        if (e.data.status >= 200 && e.data.status < 400) { try { o.onload && o.onload(r); } catch (x) {} }
        else { try { o.onerror && o.onerror(r); } catch (x) {} }
      }
    };
    window.addEventListener('message', h);
    window.parent.postMessage({ type: 'rago-gm-xhr', id: id, url: o.url, method: o.method || 'GET', headers: o.headers || {}, data: o.data || null }, '*');
  };
  window.GM_info = { scriptHandler: 'RAGO', version: '1.0.0' };
  window.GM = { info: window.GM_info, getValue: window.GM_getValue, setValue: window.GM_setValue, deleteValue: window.GM_deleteValue, xmlHttpRequest: window.GM_xmlhttpRequest };
}
async function handleGmXhr(d, sourceWin) {
  let status = 0, text = '', finalUrl = d.url;
  try {
    const r = await fetch(d.url, { method: d.method || 'GET', headers: d.headers || {}, body: d.data && d.method !== 'GET' ? d.data : undefined });
    status = r.status; finalUrl = r.url; text = (await r.text()).slice(0, 200000);
  } catch (e) {
    if ((d.method || 'GET') === 'GET') {
      try { const r2 = await fetch('/api/fetch?url=' + encodeURIComponent(d.url)); status = r2.status; text = (await r2.text()).slice(0, 200000); }
      catch { status = 0; }
    }
  }
  try { sourceWin?.postMessage({ type: 'rago-gm-xhr-result', id: d.id, status, responseText: text, finalUrl }, location.origin); } catch {}
}
async function injectUserscripts(tab) {
  if (S.scriptsEnabled === false) return;
  if (tab.secret && !S.scriptsInSecret) return;
  let doc; try { doc = tab.iframe.contentDocument; } catch { return; }
  if (!doc?.documentElement) return;
  const all = await DB.all('scripts').catch(() => []);
  for (const sc of all) {
    if (sc.enabled === false) continue;
    const meta = sc.meta || parseUserscript(sc.code);
    if (!scriptMatches(meta, tab.url)) continue;
    try {
      const el = doc.createElement('script');
      el.textContent = (S.gmApis === false ? '' : '(' + __gmShim.toString() + ')();\n') + sc.code;
      (doc.head || doc.documentElement).appendChild(el);
    } catch (e) { console.warn('userscript inject failed', sc.name, e); }
  }
}
RAGO.injectUserscripts = injectUserscripts;
let editingScriptId = null;
function openScriptEditor(script) {
  editingScriptId = script?.id || null;
  $('#scriptEditorTitle').textContent = script ? 'Edit: ' + (script.meta?.name || script.name || 'userscript') : 'New userscript';
  if (script) $('#scriptCode').value = script.code;
  showStaticModal('scriptEditor');
}
RAGO.renderers.panelScripts = async function () {
  const list = (await DB.all('scripts').catch(() => [])).sort((a, b) => (a.meta?.name || '').localeCompare(b.meta?.name || ''));
  const box = $('#scriptList');
  box.innerHTML = list.length ? list.map(s => `
    <div class="listRow" style="cursor:default">
      <span class="lrIcon">🧩</span>
      <span class="lrMain"><b>${esc(s.meta?.name || s.name)}</b><small>${esc((s.meta?.match || []).join(', ') || 'all sites')} · v${esc(s.meta?.version || '1')}</small></span>
      <button class="switch ${s.enabled !== false ? 'on' : ''}" data-sctoggle="${s.id}" aria-label="Toggle script"></button>
      <button class="lrAct" data-scedit="${s.id}" title="Edit" style="color:var(--mut)">✎</button>
      <button class="lrAct" data-scdel="${s.id}" title="Delete">✕</button>
    </div>`).join('') : '<div class="emptyNote">No userscripts yet. Tap “＋ New script” — the editor explains the format.</div>';
  $$('[data-sctoggle]', box).forEach(b => b.onclick = async () => {
    const pr = DB.tx('scripts').get(b.dataset.sctoggle); pr.onsuccess = () => { const v = pr.result; if (v) { v.enabled = v.enabled === false ? true : false; DB.put('scripts', v).then(() => RAGO.renderers.panelScripts()); } };
  });
  $$('[data-scedit]', box).forEach(b => b.onclick = async () => { const all = await DB.all('scripts'); openScriptEditor(all.find(x => x.id === b.dataset.scedit)); });
  $$('[data-scdel]', box).forEach(b => b.onclick = async () => { await DB.del('scripts', b.dataset.scdel); RAGO.renderers.panelScripts(); RAGO.toast('Script deleted'); });
};

/* ═══ Passwords + autofill ════════════════════════════════════ */
async function getPasswords() { return DB.all('passwords').catch(() => []); }
async function injectAutofill(tab) {
  if (S.autofill === false || tab.secret) return;
  let doc; try { doc = tab.iframe.contentDocument; } catch { return; }
  if (!doc) return;
  const host = tab.host;
  const pw = (await getPasswords()).find(p => p.host === host);
  if (!pw) return;
  try {
    const u = doc.querySelector('input[type="text"],input[type="email"],input[name*="user" i],input[id*="user" i]');
    const p = doc.querySelector('input[type="password"]');
    const fire = el => { el.dispatchEvent(new Event('input', { bubbles: true })); el.dispatchEvent(new Event('change', { bubbles: true })); };
    if (p) { p.value = pw.pass; fire(p); if (u && !u.value) { u.value = pw.user; fire(u); } }
  } catch {}
}
RAGO.injectAutofill = injectAutofill;

/* ═══ Frame-loaded feature hook ═══════════════════════════════ */
const BAD_HOST_WORDS = ['malware', 'phishing', 'free-gift-card', 'verify-your-account', 'secure-paypal-login', 'update-flash-player'];
F.onFrameLoaded = function (tab, iframe) {
  scanTabMedia(tab);
  // light cosmetic ad hiding (in-DOM, same-origin frames)
  if (S.adblock && S.adblockCosmetic !== false) {
    try {
      const doc = iframe.contentDocument; const st = doc.createElement('style');
      st.textContent = 'ins.adsbygoogle,iframe[src*="doubleclick"],iframe[src*="googlesyndication"],[id^="google_ads"],[class*="ad-banner"]{display:none!important}';
      (doc.head || doc.documentElement).appendChild(st);
    } catch {}
  }
  injectUserscripts(tab);
  injectAutofill(tab);
  if (S.safeBrowsing !== false && BAD_HOST_WORDS.some(w => tab.host.includes(w))) {
    RAGO.toast('⚠ RAGO Safe Browsing: this host matches known-bad patterns', 4000);
  }
  if (S.readerAuto) setTimeout(() => { try { const a = extractArticle(iframe.contentDocument); if (a && a.text.length > 1500) openReader(tab); } catch {} }, 500);
  if (S.translateAuto && tab.host) {
    try {
      const lang = (iframe.contentDocument.documentElement.lang || '').toLowerCase();
      if (lang && !lang.startsWith(S.translateTarget || 'en')) setTimeout(() => translatePage(tab, S.translateTarget || 'en'), 900);
    } catch {}
  }
  RAGO.syncToolbar(tab);
};

/* ═══ Settings change side-effects ════════════════════════════ */
F.onSettingChanged = function (k, v) {
  const themeKeys = ['theme', 'toolbarBottom', 'fontSize', 'textScale', 'handMode', 'animations', 'nightMode', 'nightStart', 'nightEnd', 'nightIntensity', 'keepAwake'];
  if (themeKeys.includes(k)) RAGO.applyTheme();
  if (k === 'accent') applyAccent();
  if (k === 'density') applyDensity();
  if (k === 'showBottomBar') { const bn = $('#bottomNav'); if (bn) bn.style.display = v ? '' : 'none'; }
  if (k === 'dataSaver') { S.blockImages = v; RAGO.saveSettings(); }
  if (k === 'adblock' || k === 'adblockCosmetic') syncAdblockToServer();
  if (k === 'toolbarBottom') document.body.classList.toggle('toolbar-bottom', !!v);
  if (k === 'blockPopups') { const t = RAGO.activeTab(); if (t?.url && t.iframe) RAGO.openUrl(t.url); }
  if (k === 'castEnabled' && v) ensureCastSdk();
};
function applyAccent() {
  const map = { violet: ['#7c5cff', '#22d3ee'], cyan: ['#0891b2', '#22d3ee'], rose: ['#e11d48', '#fb923c'], emerald: ['#059669', '#a3e635'], amber: ['#d97706', '#f59e0b'] };
  const [a, b] = map[S.accent] || map.violet;
  document.documentElement.style.setProperty('--acc', a);
  document.documentElement.style.setProperty('--acc2', b);
}
function applyDensity() {
  let el = $('#ragoDensity'); if (!el) { el = document.createElement('style'); el.id = 'ragoDensity'; document.head.appendChild(el); }
  el.textContent = S.density === 'compact' ? '.setRow{padding:10px 14px}.listRow{padding:8px 10px}.panelHead{padding:12px 14px 8px}' : '';
}
RAGO.applyAccent = applyAccent; RAGO.applyDensity = applyDensity;

/* ═══ Adblock subscriptions ═══════════════════════════════════ */
const ADB_SEED = ['doubleclick.net', 'googlesyndication.com', 'google-analytics.com', 'googletagmanager.com', 'amazon-adsystem.com', 'adnxs.com', 'rubiconproject.com', 'pubmatic.com', 'openx.net', 'criteo.com', 'taboola.com', 'outbrain.com', 'scorecardresearch.com', 'connect.facebook.net', 'ads.yahoo.com', 'adsafeprotected.com', 'moatads.com'];
function storedAdHosts() { try { return JSON.parse(localStorage.getItem('rago.adhosts.v1') || '[]'); } catch { return []; } }
function saveAdHosts(h) { try { localStorage.setItem('rago.adhosts.v1', JSON.stringify([...new Set(h)].slice(0, 60000))); } catch {} }
async function syncAdblockToServer() {
  const hosts = [...new Set([...(S.adblock ? ADB_SEED : []), ...storedAdHosts()])];
  try {
    const r = await fetch('/api/adblock', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ hosts }) });
    const j = await r.json();
    const el = $('#adCount'); if (el) el.textContent = j.hosts + ' hosts active on the RAGO proxy';
    return j.hosts;
  } catch { return 0; }
}
RAGO.syncAdblockToServer = syncAdblockToServer;
function parseFilterList(text) {
  const hosts = [];
  for (const line of text.split(/\r?\n/)) {
    const l = line.trim();
    let m = l.match(/^\|\|\s*([a-z0-9.-]+\.[a-z]{2,})/i); if (m) { hosts.push(m[1].toLowerCase()); continue; }
    m = l.match(/^([a-z0-9.-]+\.[a-z]{2,})$/i); if (m) hosts.push(m[1].toLowerCase());
  }
  return hosts;
}
const ADB_PRESETS = {
  easylist: 'https://easylist.to/easylist/easylist.txt',
  easyprivacy: 'https://easylist.to/easylist/easyprivacy.txt',
  ubo: 'https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt',
};
async function fetchSubscription(key) {
  const url = ADB_PRESETS[key]; if (!url) return;
  RAGO.toast('Downloading ' + key + ' filter list…');
  try {
    const r = await fetch('/api/fetch?url=' + encodeURIComponent(url) + '&max=8000000');
    const text = await r.text();
    const hosts = parseFilterList(text);
    saveAdHosts([...storedAdHosts(), ...hosts]);
    const n = await syncAdblockToServer();
    RAGO.toast('Added ' + hosts.length + ' hosts (' + n + ' active)');
  } catch (e) { RAGO.toast('Subscription failed: ' + e.message); }
}
RAGO.fetchSubscription = fetchSubscription;

/* ═══ Image viewer ════════════════════════════════════════════ */
const IMG = { rot: 0, bright: 100, contrast: 100, sepia: false, url: '', title: '' };
function applyImgFilter() {
  const el = $('#imgEl'); if (!el) return;
  el.style.transform = `rotate(${IMG.rot}deg)`;
  el.style.filter = `brightness(${IMG.bright}%) contrast(${IMG.contrast}%)${IMG.sepia ? ' sepia(.45)' : ''}`;
}
function openImage(url, title) {
  IMG.url = url; IMG.title = title || nameFromUrl(url, 'image'); IMG.rot = 0; IMG.bright = 100; IMG.contrast = 100; IMG.sepia = false;
  $('#imgEl').src = /^https?:/.test(url) ? url : url;
  $('#imgTitle').textContent = IMG.title;
  $('#imgBright').value = 100; $('#imgContrast').value = 100;
  applyImgFilter();
  $('#imgViewer').hidden = false;
}
RAGO.openImage = openImage;
async function saveImageProcessed() {
  try {
    const src = IMG.url;
    const resp = await fetch(/^https?:/.test(src) ? '/api/proxy?url=' + encodeURIComponent(src) : src);
    let blob = await resp.blob();
    if (S.compressSave !== false && /^image\//.test(blob.type)) {
      try {
        const bmp = await createImageBitmap(blob);
        const max = 1920; const scale = Math.min(1, max / Math.max(bmp.width, bmp.height));
        const c = document.createElement('canvas'); c.width = Math.round(bmp.width * scale); c.height = Math.round(bmp.height * scale);
        const ctx = c.getContext('2d'); ctx.filter = `brightness(${IMG.bright}%) contrast(${IMG.contrast}%)${IMG.sepia ? ' sepia(.45)' : ''}`;
        if (IMG.rot % 180) { c.width = c.height; c.height = Math.round(bmp.width * scale); ctx.translate(c.width / 2, c.height / 2); ctx.rotate(IMG.rot * Math.PI / 180); ctx.drawImage(bmp, -bmp.width * scale / 2, -bmp.height * scale / 2, bmp.width * scale, bmp.height * scale); }
        else ctx.drawImage(bmp, 0, 0, c.width, c.height);
        blob = await new Promise(r => c.toBlob(r, 'image/jpeg', 0.85));
      } catch {}
    }
    saveBlob(blob, IMG.title.replace(/\.[^.]+$/, '') + '.jpg');
    RAGO.toast('Image saved');
  } catch (e) { RAGO.toast('Save failed: ' + e.message); }
}

/* ═══ Scan: QR / barcode + OCR ════════════════════════════════ */
let scanStream = null, scanRAF = 0, scanCanvas = null;
async function startCamera() {
  const ok = await askPermission({ icon: '📷', title: 'Camera access', text: 'RAGO needs your camera to scan QR codes and barcodes. Video never leaves this device.', host: 'rago.local', feature: 'camera' });
  if (!ok) return RAGO.toast('Camera blocked');
  try {
    scanStream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' }, audio: false });
    const v = $('#scanVideo'); v.srcObject = scanStream; await v.play();
    $('#scanEmpty').hidden = true;
    cancelAnimationFrame(scanRAF);
    const loop = () => {
      if (!scanStream) return;
      try {
        if (v.readyState >= 2 && window.jsQR) {
          scanCanvas = scanCanvas || document.createElement('canvas');
          const sc = Math.min(1, 720 / v.videoWidth);
          scanCanvas.width = v.videoWidth * sc; scanCanvas.height = v.videoHeight * sc;
          scanCanvas.getContext('2d', { willReadFrequently: true }).drawImage(v, 0, 0, scanCanvas.width, scanCanvas.height);
          const img = scanCanvas.getContext('2d', { willReadFrequently: true }).getImageData(0, 0, scanCanvas.width, scanCanvas.height);
          const code = window.jsQR(img.data, img.width, img.height, { inversionAttempts: 'attemptBoth' });
          if (code?.data) handleScanResult(code.data);
        }
      } catch {}
      scanRAF = requestAnimationFrame(loop);
    };
    loop();
  } catch (e) { RAGO.toast('Camera unavailable: ' + e.message); }
}
function stopCamera() {
  cancelAnimationFrame(scanRAF);
  if (scanStream) { scanStream.getTracks().forEach(t => t.stop()); scanStream = null; }
  const v = $('#scanVideo'); if (v) { v.srcObject = null; }
  const e = $('#scanEmpty'); if (e) e.hidden = false;
}
function handleScanResult(text) {
  $('#scanResult').value = text;
  stopCamera();
  if (S.qrVibrate !== false && navigator.vibrate) navigator.vibrate(60);
  if (S.qrBeep) { try { const ctx = new (window.AudioContext || window.webkitAudioContext)(); const o = ctx.createOscillator(), g = ctx.createGain(); o.frequency.value = 880; g.gain.value = 0.08; o.connect(g); g.connect(ctx.destination); o.start(); o.stop(ctx.currentTime + 0.12); } catch {} }
  RAGO.toast('Code scanned');
  if (S.qrAutoOpen !== false && /^https?:\/\/\S+$/i.test(text.trim())) setTimeout(() => { hideStaticModal('scanModal'); RAGO.openUrl(text.trim(), { newTab: true }); }, 450);
}
async function decodeImageFile(file, forOcr) {
  if (forOcr) return runOcr(file);
  try {
    const bmp = await createImageBitmap(file);
    const c = document.createElement('canvas'); const sc = Math.min(1, 900 / bmp.width);
    c.width = bmp.width * sc; c.height = bmp.height * sc;
    const ctx = c.getContext('2d', { willReadFrequently: true }); ctx.drawImage(bmp, 0, 0, c.width, c.height);
    const data = ctx.getImageData(0, 0, c.width, c.height);
    const code = window.jsQR?.(data.data, c.width, c.height, { inversionAttempts: 'attemptBoth' });
    if (code?.data) handleScanResult(code.data);
    else RAGO.toast('No QR/barcode found in that image');
  } catch (e) { RAGO.toast('Could not read image: ' + e.message); }
}
let tesseractLoading = null;
function loadTesseract() {
  if (window.Tesseract) return Promise.resolve();
  if (tesseractLoading) return tesseractLoading;
  tesseractLoading = new Promise((res, rej) => {
    const s = document.createElement('script');
    s.src = 'https://cdn.jsdelivr.net/npm/tesseract.js@5/dist/tesseract.min.js';
    s.onload = res; s.onerror = () => rej(new Error('Tesseract CDN unreachable (needs internet once)'));
    document.head.appendChild(s);
  });
  return tesseractLoading;
}
async function runOcr(file) {
  try {
    await loadTesseract();
    const bar = $('#ocrProgress'); bar.hidden = false; const fill = bar.querySelector('i'); fill.style.width = '4%';
    const { data } = await window.Tesseract.recognize(file, S.ocrLang || 'eng', {
      logger: m => { if (m.status === 'recognizing text') fill.style.width = Math.round(m.progress * 100) + '%'; },
    });
    fill.style.width = '100%';
    setTimeout(() => { bar.hidden = true; }, 600);
    $('#scanResult').value = data.text.trim();
    RAGO.toast('OCR done');
  } catch (e) { RAGO.toast('OCR failed: ' + e.message); }
}

/* ═══ Lock screen ═════════════════════════════════════════════ */
async function hashPin(pin) {
  try {
    const buf = await crypto.subtle.digest('SHA-256', new TextEncoder().encode('rago:' + pin));
    return [...new Uint8Array(buf)].map(b => b.toString(16).padStart(2, '0')).join('');
  } catch { let h = 5381; for (const c of pin) h = ((h << 5) + h + c.charCodeAt(0)) >>> 0; return 'fnv' + h; }
}
const hasPin = () => !!localStorage.getItem('rago.pin.hash');
let lockMode = 'unlock', lockBuf = '', tempPin = '';
function renderPinPad() {
  const pad = $('#pinPad'); if (!pad) return;
  const keys = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '', '0', '⌫'];
  pad.innerHTML = keys.map(k => k === '' ? '<span></span>' : `<button data-pin="${k}" aria-label="Digit ${k}">${k}</button>`).join('');
  $$('#pinPad button').forEach(b => b.onclick = () => pressPin(b.dataset.pin));
  updatePinDots();
}
function updatePinDots() { const dots = $$('#pinDots i'); dots.forEach((d, i) => d.classList.toggle('fill', i < lockBuf.length)); }
async function pressPin(k) {
  if (k === '⌫') { lockBuf = lockBuf.slice(0, -1); updatePinDots(); return; }
  if (lockBuf.length >= 4) return;
  lockBuf += k; updatePinDots();
  if (lockBuf.length < 4) return;
  const pin = lockBuf; lockBuf = '';
  if (lockMode === 'set1') { tempPin = pin; lockMode = 'set2'; $('#lockMsg').textContent = 'Enter the same PIN again to confirm'; updatePinDots(); return; }
  if (lockMode === 'set2') {
    if (pin === tempPin) { localStorage.setItem('rago.pin.hash', await hashPin(pin)); S.lockEnabled = true; RAGO.saveSettings(); unlockNow(); RAGO.toast('PIN set — RAGO will lock on request'); }
    else { lockMode = 'set1'; tempPin = ''; $('#lockMsg').textContent = 'PINs did not match — try again'; shakeLock(); updatePinDots(); }
    return;
  }
  if (await hashPin(pin) === localStorage.getItem('rago.pin.hash')) unlockNow();
  else { shakeLock(); $('#lockMsg').textContent = 'Wrong PIN — try again'; updatePinDots(); }
}
function shakeLock() { const c = $('#lockCard'); c.classList.remove('shake'); void c.offsetWidth; c.classList.add('shake'); }
function lockNow() {
  if (!hasPin()) { RAGO.toast('Set a PIN first: Settings → Security'); openSettings('security'); return; }
  lockMode = 'unlock'; lockBuf = ''; $('#lockMsg').textContent = 'Enter your PIN to continue';
  $('#lockScreen').hidden = false; renderPinPad();
}
function unlockNow() { $('#lockScreen').hidden = true; lockBuf = ''; }
function startSetPin() { lockMode = 'set1'; tempPin = ''; lockBuf = ''; $('#lockMsg').textContent = 'Choose a 4-digit PIN'; $('#lockScreen').hidden = false; renderPinPad(); }
RAGO.lockNow = lockNow; RAGO.startSetPin = startSetPin; RAGO.hasPin = hasPin;

/* ═══ Cast ════════════════════════════════════════════════════ */
let castSdkState = null;
function ensureCastSdk() {
  if (castSdkState) return castSdkState;
  castSdkState = new Promise(res => {
    if (window.chrome?.cast?.isAvailable || window.__onCastApiAvailable) return res(true);
    const s = document.createElement('script');
    s.src = 'https://www.gstatic.com/cv/js/sender/v1/cast_sender.js';
    s.onload = () => res(true); s.onerror = () => res(false);
    document.head.appendChild(s);
    setTimeout(() => res(!!window.chrome?.cast), 6000);
  });
  return castSdkState;
}
async function castNow() {
  const status = $('#castStatus');
  if (S.castEnabled === false) { RAGO.toast('Cast is off — enable it in Settings → Cast'); return; }
  const tab = RAGO.activeTab();
  let mediaUrl = '';
  try { const v = tab?.iframe?.contentDocument?.querySelector('video'); mediaUrl = v?.currentSrc || v?.src || ''; if (!mediaUrl) mediaUrl = tab?.media?.find(m => m.kind === 'video')?.url || ''; } catch {}
  if (!mediaUrl) mediaUrl = tab?.url || '';
  if (status) status.textContent = 'Looking for Google Cast devices…';
  const ok = await ensureCastSdk();
  const cast = window.chrome?.cast;
  if (!ok || !cast) { if (status) status.textContent = 'Google Cast sender is not available in this browser. In Chrome/Edge on desktop it will appear here.'; RAGO.toast('Cast SDK unavailable in this browser'); return; }
  try {
    cast.setOptions({ receiverApplicationId: cast.DEFAULT_MEDIA_RECEIVER_APP_ID });
    const sessionReq = new cast.SessionRequest(cast.DEFAULT_MEDIA_RECEIVER_APP_ID);
    cast.requestSession(
      session => {
        if (status) status.textContent = 'Connected — sending media…';
        const mediaInfo = new cast.media.MediaInfo(mediaUrl, 'video/mp4');
        const req = new cast.media.LoadRequest(mediaInfo);
        const onErr = e => { if (status) status.textContent = 'Cast load failed (' + (e?.code || 'error') + '). The receiver may not support this stream URL.'; };
        session.loadMedia(req, () => { if (status) status.textContent = 'Now playing on your TV.'; }, onErr);
      },
      err => { if (status) status.textContent = 'No device selected or none found (' + (err?.code || 'cancelled') + ').'; },
      cast.AutoJoinPolicy.ORIGIN_SCOPED
    );
  } catch (e) { if (status) status.textContent = 'Cast error: ' + e.message; }
}
RAGO.castNow = castNow;

/* ═══ Context menu ════════════════════════════════════════════ */
function showCtxItems(items, x, y) {
  const menu = $('#ctxMenu'); if (!menu) return;
  menu.innerHTML = items.map((it, i) => it.sep ? '<div class="ctxSep"></div>' : `<button data-ci="${i}">${it.icon ? '<span>' + it.icon + '</span>' : ''}<span>${esc(it.label)}</span></button>`).join('');
  menu.hidden = false;
  const r = menu.getBoundingClientRect();
  menu.style.left = Math.max(8, Math.min(x, innerWidth - r.width - 8)) + 'px';
  menu.style.top = Math.max(8, Math.min(y, innerHeight - r.height - 8)) + 'px';
  $$('#ctxMenu button').forEach(b => b.onclick = () => { hideCtx(); items[+b.dataset.ci]?.fn?.(); });
}
function hideCtx() { const m = $('#ctxMenu'); if (m) m.hidden = true; }
document.addEventListener('pointerdown', e => { if (!e.target.closest('#ctxMenu')) hideCtx(); });
function onPageContext(d, frameWin) {
  const items = [];
  if (d.href) items.push({ icon: '↗', label: 'Open link in new tab', fn: () => RAGO.openUrl(d.href, { newTab: true }) }, { icon: '⧉', label: 'Copy link address', fn: () => { navigator.clipboard?.writeText(d.href); RAGO.toast('Link copied'); } });
  if (d.src && /\.(png|jpe?g|webp|gif|avif)/i.test(d.src.split('?')[0])) items.push(
    { icon: '⬇', label: 'Download image', fn: () => addDownload(d.src) },
    { icon: '⛶', label: 'Open image viewer', fn: () => openImage(d.src, nameFromUrl(d.src, 'image')) });
  if (RAGO.lastSelection) items.push(
    { icon: '⌕', label: 'Search “' + RAGO.lastSelection.slice(0, 28) + '…”', fn: () => RAGO.openUrl(RAGO.lastSelection, { newTab: true }) },
    { icon: '🌐', label: 'Translate selection', fn: () => { openPanel('panelTranslate'); $('#trInput').value = RAGO.lastSelection; } });
  items.push({ sep: true },
    { icon: '‹', label: 'Back', fn: () => safeFrameNav(-1) },
    { icon: '›', label: 'Forward', fn: () => safeFrameNav(1) },
    { icon: '↻', label: 'Reload', fn: () => frameReload() });
  let fx = d.x, fy = d.y;
  try { const fr = [...document.querySelectorAll('#frameHost iframe')].find(f => f.contentWindow === frameWin); if (fr) { const r = fr.getBoundingClientRect(); fx += r.left; fy += r.top; } } catch {}
  showCtxItems(items, fx, fy);
}
function frameReload() { const t = RAGO.activeTab(); try { t.iframe.contentWindow.location.reload(); } catch { if (t?.url) RAGO.openUrl(t.url); } }
function safeFrameNav(d) { try { RAGO.activeTab()?.iframe?.contentWindow?.history?.[d < 0 ? 'back' : 'forward'](); } catch {} }
window.addEventListener('message', e => {
  if (e.origin !== location.origin && e.source !== window) { /* proxy frames are same-origin */ }
  const d = e.data; if (!d || typeof d !== 'object') return;
  if (d.type === 'rago-context') onPageContext(d, e.source);
  if (d.type === 'rago-selection') RAGO.lastSelection = String(d.text || '').slice(0, 500);
  if (d.type === 'rago-gm-xhr') handleGmXhr(d, e.source);
});

/* ═══ Find bar ════════════════════════════════════════════════ */
let findBarEl = null;
function ensureFindBar() {
  if (findBarEl) return findBarEl;
  const bar = document.createElement('div');
  bar.id = 'findBar';
  bar.innerHTML = `<input id="findInput" type="search" placeholder="Find on page…"><span id="findCount"></span><button id="findPrev" title="Previous">↑</button><button id="findNext" title="Next">↓</button><button id="findClose" title="Close find">✕</button>`;
  bar.style.cssText = 'display:flex;gap:7px;align-items:center;padding:8px 12px;background:var(--card);border-bottom:1px solid var(--line);animation:slideDown .2s var(--ease)';
  bar.querySelector('input').style.cssText = 'flex:1;background:var(--bg2);border:1px solid var(--line);border-radius:10px;padding:7px 11px;outline:none';
  $('#toolbar').after(bar);
  findBarEl = bar;
  const input = bar.querySelector('#findInput');
  input.addEventListener('input', () => doFind(false));
  input.addEventListener('keydown', e => { if (e.key === 'Enter') doFind(e.shiftKey ? false : true); if (e.key === 'Escape') closeFind(); });
  bar.querySelector('#findNext').onclick = () => doFind(true);
  bar.querySelector('#findPrev').onclick = () => doFind(false);
  bar.querySelector('#findClose').onclick = closeFind;
  return bar;
}
function frameFind(q, backwards) { const t = RAGO.activeTab(); try { return t.iframe.contentWindow.find(q, false, backwards, true, false, true, false); } catch { return false; } }
function doFind(next) {
  const input = $('#findInput'); const q = input.value.trim(); const cnt = $('#findCount');
  if (!q) { cnt.textContent = ''; return; }
  const ok = frameFind(q, !next);
  cnt.textContent = ok ? 'found' : 'not found';
  cnt.style.color = ok ? 'var(--good)' : 'var(--bad)';
}
function openFind() { const b = ensureFindBar(); b.style.display = 'flex'; const i = b.querySelector('#findInput'); i.focus(); i.select(); }
function closeFind() { if (findBarEl) findBarEl.style.display = 'none'; }
RAGO.openFind = openFind;

/* ═══ Site settings modal (the 🔒 tap) ════════════════════════ */
function openSiteSettings(host) {
  const st = RAGO.siteFor(host);
  const m = openDynModal(`<div class="modalHead"><h3>Site settings</h3><span class="panelSpacer"></span><button class="iconBtn" data-close-modal>✕</button></div>
    <p style="color:var(--mut);margin-top:0">Settings for <b style="color:var(--acc2)">${esc(host)}</b> — applied on the next page load.</p>
    <label class="fld"><span>JAVASCRIPT</span><select id="ssJs" style="width:100%;background:var(--card);border:1px solid var(--line);border-radius:11px;padding:10px">
      <option value="on" ${st.js !== false ? 'selected' : ''}>Allowed</option><option value="off" ${st.js === false ? 'selected' : ''}>Blocked</option></select></label>
    <label class="fld"><span>USER AGENT</span><select id="ssUa" style="width:100%;background:var(--card);border:1px solid var(--line);border-radius:11px;padding:10px">
      <option value="mobile" ${!st.ua || st.ua === 'mobile' ? 'selected' : ''}>Mobile</option><option value="desktop" ${st.ua === 'desktop' ? 'selected' : ''}>Desktop</option></select></label>
    <label class="checkRow" style="justify-content:flex-start"><input type="checkbox" id="ssAdblock" ${st.adblock === false ? '' : 'checked'}> Adblock on this site</label>
    <div class="modalRow"><button class="btn danger" id="ssClear">Clear site settings</button><span class="panelSpacer"></span><button class="btn" data-close-modal>Cancel</button><button class="btn primary" id="ssSave">Save & reload</button></div>`);
  m.querySelector('#ssSave').onclick = () => {
    RAGO.setSite(host, { js: m.querySelector('#ssJs').value === 'on', ua: m.querySelector('#ssUa').value, adblock: m.querySelector('#ssAdblock').checked ? true : false });
    closeDynModals(); RAGO.toast('Saved for ' + host); const t = RAGO.activeTab(); if (t?.url) RAGO.openUrl(t.url);
  };
  m.querySelector('#ssClear').onclick = () => { delete RAGO.sites[host]; try { localStorage.setItem('rago.sites.v1', JSON.stringify(RAGO.sites)); } catch {} closeDynModals(); RAGO.toast('Site settings cleared'); };
}

/* ═══ Menu panel items ════════════════════════════════════════ */
RAGO.renderers.panelMenu = function () {
  const tab = RAGO.activeTab();
  const item = (icon, label, sub, fn) => ({ icon, label, sub, fn });
  const items = [
    item('＋', 'New tab', '', () => RAGO.newTab()),
    item('🕶', 'New secret tab', '', () => { if (S.secretTabs === false) return RAGO.toast('Secret tabs are off (Settings → Tabs)'); RAGO.newTab({ secret: true }); }),
    item('🔖', 'Bookmarks', '', () => RAGO.openPanel('panelBookmarks')),
    item('🕘', 'History', '', () => RAGO.openPanel('panelHistory')),
    item('⬇', 'Downloads', '', () => RAGO.openPanel('panelDownloads')),
    item('🧲', 'Torrent streaming', '', () => RAGO.openPanel('panelTorrent')),
    item('🧩', 'Userscripts', '', () => RAGO.openPanel('panelScripts')),
    item('▣', 'Scan QR / OCR', '', () => showStaticModal('scanModal')),
    item('📖', 'Reader mode', '', () => RAGO.openReader()),
    item('🌐', 'Translate', '', () => RAGO.openPanel('panelTranslate')),
    item('🔊', 'Listen to page', '', () => speak(pageText(tab))),
    item('🎬', 'Media on this page', tab?.sniffCount ? tab.sniffCount + ' found' : '', () => RAGO.openPanel('panelSniff')),
    item('⧉', 'Copy link', '', async () => { await navigator.clipboard?.writeText(tab?.url || ''); RAGO.toast('Link copied'); }),
    item('💾', 'Save page (HTML)', '', async () => { if (!tab?.url) return; const r = await fetch(RAGO.proxyUrlFor(tab.url)); saveBlob(await r.blob(), (tab.host || 'page') + '.html'); }),
    item('🖨', 'Print page', '', () => { try { tab.iframe.contentWindow.print(); } catch { RAGO.toast('Print unavailable for this frame'); } }),
    item('⌕', 'Find on page', '', () => RAGO.openFind()),
    item('▣', 'Cast media', '', () => RAGO.openPanel('panelCast')),
    { sep: true },
    item('⚙', 'Settings', '', () => openSettings()),
    item('🔒', 'Lock RAGO', '', () => RAGO.lockNow()),
    item('ℹ', 'About RAGO', 'v1.0.0', () => openSettings('about')),
  ];
  $('#menuList').innerHTML = items.map((it, i) => it.sep ? '<div style="height:1px;background:var(--line);margin:8px 4px"></div>'
    : `<button data-mi="${i}"><span class="mIcon">${it.icon}</span><span>${esc(it.label)}</span>${it.sub ? `<small>${esc(it.sub)}</small>` : ''}</button>`).join('');
  $$('#menuList button').forEach(b => b.onclick = () => { RAGO.closePanels(); items[+b.dataset.mi]?.fn?.(); });
};
RAGO.renderers.panelCast = function () {
  const tab = RAGO.activeTab();
  let mediaUrl = '';
  try { const v = tab?.iframe?.contentDocument?.querySelector('video'); mediaUrl = v?.currentSrc || v?.src || ''; } catch {}
  if (!mediaUrl) mediaUrl = tab?.media?.find(m => m.kind === 'video')?.url || (tab?.sniffCount ? 'media found on page' : '');
  $('#castStatus').textContent = mediaUrl
    ? 'Ready to cast: ' + String(mediaUrl).slice(0, 90)
    : 'No video on this page yet. Play a video, then cast it here.';
};

/* ═══ Settings UI ═════════════════════════════════════════════ */
const DOH_PRESETS = {
  cloudflare: 'https://cloudflare-dns.com/dns-query', google: 'https://dns.google/resolve',
  quad9: 'https://dns.quad9.net/dns-query', nextdns: 'https://dns.nextdns.io/dns-query',
  opendns: 'https://doh.opendns.com/dns-query', adguard: 'https://dns.adguard-dns.com/dns-query',
};
const T = (k, label, desc) => ({ k, label, desc, type: 'toggle' });
const SEL = (k, label, desc, opts, extra = {}) => ({ k, label, desc, type: 'select', opts, ...extra });
const TXT = (k, label, desc, extra = {}) => ({ k, label, desc, type: 'text', ...extra });
const RNG = (k, label, desc, min, max, step = 1, fmt) => ({ k, label, desc, type: 'range', min, max, step, fmt });
const BTN = (label, desc, act, danger) => ({ type: 'button', label, desc, act, danger });
const INFO = (label, desc) => ({ type: 'info', label, desc });
const CUST = (label, desc, name) => ({ type: 'custom', label, desc, name });

const CATS = [
  { id: 'main', icon: '🏠', title: 'Main', desc: 'Startup, homepage and the basics — the first screen Soul shows you.', groups: [
    ['Startup', [SEL('startup', 'On launch show', 'Home, your homepage, or restore the tabs you left open.', [['home', 'Home page'], ['homepage', 'My homepage'], ['last', 'Last session']]),
      TXT('homepage', 'Homepage URL', 'Opened by the Home button when set (blank = RAGO home).'),
      SEL('openLinksIn', 'Open links from other apps in', 'Where shared links land.', [['same', 'Same tab'], ['new', 'New tab']]),
      SEL('ua', 'Default user-agent', 'Mobile gets app sites; Desktop gets full web versions.', [['mobile', 'Mobile'], ['desktop', 'Desktop']]),
      T('restoreTabs', 'Restore tabs on launch', 'Reopens your normal (non-secret) tabs.'),
      T('confirmCloseTabs', 'Confirm before closing all tabs', 'Guards the “Close all” button.')]]]},
  { id: 'search', icon: '⌕', title: 'Search', desc: 'Search engine, suggestions and address-bar behavior.', groups: [
    ['Engine', [SEL('engine', 'Search engine', 'Used when what you type is not a URL.', [['google', 'Google'], ['bing', 'Bing'], ['duckduckgo', 'DuckDuckGo'], ['yandex', 'Yandex'], ['baidu', 'Baidu'], ['mojeek', 'Mojeek'], ['custom', 'Custom…']]),
      TXT('customEngine', 'Custom engine URL', 'Use %s where the query goes.', { showIf: ['engine', 'custom'] }),
      T('suggestions', 'Show suggestions', 'History, bookmarks and live web suggestions in the address bar.')]]]},
  { id: 'tab', icon: '▦', title: 'Tabs', desc: 'Tab behavior, secret tabs and the tab switcher. Tip: right-click (or long-press) a tab card to pin/close it.', groups: [
    ['Behavior', [SEL('tabLayout', 'Tab switcher layout', 'How the tabs panel arranges cards.', [['grid', 'Two-column grid'], ['list', 'Single list']]),
      T('secretTabs', 'Allow secret tabs', 'Incognito-style tabs that save no history.'),
      T('pinTabs', 'Allow pinning tabs', 'Pin important tabs (right-click a tab card).')]]]},
  { id: 'home', icon: '✦', title: 'Home page', desc: 'Greeting, quick access, widgets and the news rail.', groups: [
    ['Sections', [T('homeGreeting', 'Time-of-day greeting', '“Good morning” header on Home.'),
      T('quickAccess', 'Quick access grid', 'Your shortcut tiles (Edit button toggles remove mode).'),
      T('homeWidgets', 'Home-screen widgets preview', 'Light/dark bookmark + search widgets on Home.')]],
    ['News', [T('newsEnabled', 'Top stories from RSS', 'Live headlines on Home.'),
      TXT('newsFeed', 'News feed URL', 'Any RSS/Atom feed works (default BBC World).')]]]},
  { id: 'bottombar', icon: '▃', title: 'Bottom bar & toolbar', desc: 'Mobile bottom navigation and toolbar placement.', groups: [
    ['Layout', [T('showBottomBar', 'Show bottom navigation', 'Home / Tabs / Search / Files / Settings on phones.'),
      T('toolbarBottom', 'Toolbar at the bottom', 'Moves the address bar to the thumb zone (Soul-style).'),
      T('fullscreenUI', 'Hide UI in fullscreen', 'Fullscreen videos hide RAGO chrome.'),
      TXT('bottomBarButtons', 'Bottom buttons (comma list)', 'e.g. home,tabs,search,downloads,settings — labels shown on the bar.')]]]},
  { id: 'gestures', icon: '☝', title: 'Gestures', desc: 'Touch shortcuts. Page-internal gestures belong to the site; RAGO handles the chrome around it.', groups: [
    ['Touch', [T('gestures', 'Enable gestures', 'Master switch for the gestures below.'),
      T('pullRefresh', 'Pull down on Home to refresh', 'Reloads news, widgets and continue row.'),
      T('swipeTabs', 'Swipe the toolbar to switch tabs', 'Swipe left/right on the address bar.'),
      T('volumeScroll', 'Volume keys scroll the page', 'While browsing (same-origin pages).')]]]},
  { id: 'mousekbd', icon: '⌨', title: 'Mouse & keyboard', desc: 'Desktop shortcuts. Ctrl/⌘+T new tab · Ctrl/⌘+W close tab · Ctrl/⌘+L address bar · Ctrl/⌘+F find · Ctrl/⌘+Shift+T reopen closed tab · Alt+←/→ back/forward.', groups: [
    ['Keys', [T('shortcuts', 'Enable keyboard shortcuts', 'Applies while RAGO is focused.')]]]},
  { id: 'display', icon: '◐', title: 'Display', desc: 'Theme, text size and screen behavior.', groups: [
    ['Appearance', [SEL('theme', 'Theme', 'Auto follows your system; Night schedule can force black.', [['auto', 'Auto'], ['light', 'Light'], ['dark', 'Dark'], ['black', 'True black']]),
      SEL('density', 'Density', 'Compact tightens rows and cards.', [['cozy', 'Cozy'], ['compact', 'Compact']]),
      T('animations', 'Animations & transitions', 'Panel slides, tab springs and splash.')]],
    ['Text & screen', [RNG('fontSize', 'UI font size', 'Overall interface text.', 14, 20, 1, v => v + 'px'),
      RNG('textScale', 'Text scaling', 'Scales UI text independently.', 80, 130, 5, v => v + '%'),
      T('keepAwake', 'Keep screen on', 'Uses the Wake Lock API while RAGO is open.'),
      T('handMode', 'One-hand (phone) mode', 'Narrows the app column like Soul’s palm mode.')]]]},
  { id: 'datasaver', icon: '🍃', title: 'Data saver', desc: 'Lighter pages on slow connections: fewer images, same RAGO proxy.', groups: [
    ['Saver', [T('dataSaver', 'Data saver mode', 'Blocks images on proxied pages (toggle off to restore).'),
      T('blockImages', 'Block images', 'Sheets of text load fast; media needs its own tap.')]]]},
  { id: 'translate', icon: '🌐', title: 'Translate', desc: 'Page and selection translation via MyMemory. Auto-translate watches the page language.', groups: [
    ['Language', [T('translateAuto', 'Auto-translate foreign pages', 'When a page language differs from your target, RAGO translates its text blocks.'),
      SEL('translateTarget', 'Translate into', '', [['en', 'English'], ['ko', 'Korean'], ['ja', 'Japanese'], ['zh-CN', 'Chinese'], ['hi', 'Hindi'], ['es', 'Spanish'], ['fr', 'French'], ['de', 'German'], ['ar', 'Arabic']])]]]},
  { id: 'reading', icon: '📖', title: 'Reading mode', desc: 'Distraction-free articles with your choice of width and paper tone.', groups: [
    ['Reader', [T('readerDefault', 'Reader button emphasis', 'Highlights the Reader chip in the site bar.'),
      T('readerAuto', 'Auto-open Reader on articles', 'Long-form pages open straight into Reader.'),
      T('readerSepia', 'Sepia paper', 'Warm background for night reading.'),
      SEL('readingWidth', 'Reader width', '', [['narrow', 'Narrow'], ['normal', 'Normal'], ['wide', 'Wide']])]]]},
  { id: 'script', icon: '🧩', title: 'Userscripts', desc: 'Tampermonkey-style scripts with @match rules and GM_* APIs. Only run scripts you trust.', groups: [
    ['Engine', [T('scriptsEnabled', 'Enable userscripts', 'Master switch.'),
      T('scriptsInSecret', 'Run scripts in secret tabs', 'Scripts normally stay out of secret tabs.'),
      T('gmApis', 'Provide GM_* APIs', 'GM_getValue / GM_setValue / GM_xmlhttpRequest shim.')]],
    ['Library', [BTN('Export scripts (.json)', 'Backup every script you wrote.', 'exportScripts'),
      BTN('Import scripts…', 'Load a RAGO-style JSON export or a raw .user.js file.', 'importScripts')]]]},
  { id: 'font', icon: 'Aa', title: 'Fonts', desc: 'Reading typography inside Reader and text files.', groups: [
    ['Type', [RNG('fontSize', 'UI font size', 'Shared with Display settings.', 14, 20, 1, v => v + 'px'),
      RNG('minFont', 'Minimum reader text', 'Floor for Reader body text.', 0, 22, 1, v => v ? v + 'px' : 'Auto'),
      T('forceSerif', 'Serif in Reader', 'Georgia by default.'),
      T('textWrap', 'Wrap long lines in text files', 'Off = horizontal scroll for code/logs.')]]]},
  { id: 'privacy', icon: '🕶', title: 'Privacy', desc: 'What RAGO remembers — and what it refuses to. Secret tabs record nothing.', groups: [
    ['Tracking', [T('privacyDNT', 'Send Do Not Track', 'Adds DNT: 1 to proxied requests.'),
      T('blockThirdPartyCookies', 'Block third-party cookies', 'Note for the Android build; in the web release the proxy already isolates sites.'),
      T('clearOnExit', 'Clear history on exit', 'Wipes the history store when RAGO closes.')]]]},
  { id: 'security', icon: '🔐', title: 'Security & lock', desc: 'PIN lock, biometrics, Safe Browsing and autofill.', groups: [
    ['Lock', [T('lockEnabled', 'PIN lock enabled', 'Requires a PIN (button below).'),
      T('lockOnLeave', 'Lock when app is hidden', 'Locks when you switch away or close the tab.'),
      T('biometric', 'Allow biometric unlock', 'Attempts WebAuthn where available; PIN always works.')]],
    ['Browsing', [T('safeBrowsing', 'Safe Browsing warnings', 'Flags known-bad host patterns on load.'),
      T('mixedContentBlock', 'Block mixed content', 'Proxy strips active mixed content on HTTPS pages.'),
      T('autofill', 'Autofill saved passwords', 'Only into frames on the exact saved host.')]],
    ['PIN', [BTN('Set / change PIN', '4-digit PIN, confirmed twice.', 'setPin'),
      BTN('Remove PIN & lock', 'Clears the stored PIN hash.', 'clearPin', true)]]]},
  { id: 'passwords', icon: '🔑', title: 'Password manager', desc: 'Local vault in this browser profile (IndexedDB). For high-value accounts, prefer a dedicated password manager — RAGO stores entries unencrypted on-device.', groups: [
    ['Vault', [CUST('Saved passwords', '', 'passwords')]]]},
  { id: 'adblock', icon: '🛡', title: 'AdBlock', desc: 'Blocklists run on the RAGO proxy (script/iframe hosts) plus gentle cosmetic hiding in pages.', groups: [
    ['Engine', [T('adblock', 'Adblock enabled', 'Applies to proxied pages.'),
      T('adblockCosmetic', 'Cosmetic hiding', 'Hides common ad slots inside pages.')]],
    ['Subscriptions', [BTN('＋ EasyList', 'The classic filter list (hosts extracted).', 'sub-easylist'),
      BTN('＋ EasyPrivacy', 'Privacy-focused filters from the EasyList project.', 'sub-easyprivacy'),
      BTN('＋ uBlock Origin filters', 'uAssets filters.txt main list.', 'sub-ubo'),
      CUST('Custom hosts (one per line)', 'Saved locally and pushed to the proxy.', 'adhosts'),
      INFO('Status', '')]]]},
  { id: 'download', icon: '⬇', title: 'Downloads', desc: 'Concurrent files, sniff prompts and cleanup. Downloads stream through the RAGO proxy with progress.', groups: [
    ['Engine', [RNG('downloadConcurrent', 'Simultaneous downloads', 'Extra downloads queue.', 1, 5, 1, v => v),
      T('downloadPromptSniff', 'Notify when media is found', 'The video sniffer announces itself on pages with media.')]],
    ['Cleanup', [BTN('Clear finished records', 'Removes completed/cancelled entries (files already saved stay).', 'clearDlDone', true)]]]},
  { id: 'media', icon: '▶', title: 'Media player', desc: 'Playback defaults for the built-in player and picture-in-picture.', groups: [
    ['Playback', [T('mediaPiP', 'Picture-in-picture friendly', 'Keeps video floating when you switch tabs (where supported).'),
      RNG('playbackSpeed', 'Default speed', 'Applied when a player opens.', 0.5, 2, 0.25, v => v + '×'),
      T('mediaAutoplayNext', 'Autoplay next episode', 'For series folders in Downloads (queue order).')]]]},
  { id: 'picture', icon: '🖼', title: 'Pictures', desc: 'Image viewing, saving and compression.', groups: [
    ['Images', [T('compressSave', 'Compress when saving', 'Re-encodes saves to JPEG (max 1920px) like Soul’s editor.'),
      INFO('Tips', 'Long-press (or right-click) an image on a page for Download / Viewer. The viewer offers rotate, brightness, contrast and warm filter.')]]]},
  { id: 'music', icon: '🎵', title: 'Music', desc: 'Audio found on pages and in Downloads, with one honest caveat: background playback needs the tab to stay loaded in this web build.', groups: [
    ['Audio', [CUST('Audio downloads', '', 'audiolist')]]]},
  { id: 'book', icon: '📕', title: 'Books & documents', desc: 'EPUB, PDF and text readers.', groups: [
    ['Documents', [SEL('readingWidth', 'Reader width', 'Shared with Reading mode.', [['narrow', 'Narrow'], ['normal', 'Normal'], ['wide', 'Wide']]),
      INFO('Formats', 'PDF opens in your browser’s PDF viewer. EPUB extracts chapters as text. Comic archives (.zip/.cbz) open in the Comics reader.')]]]},
  { id: 'comic', icon: '🗜', title: 'Comics', desc: 'ZIP/CBZ archives become a scrollable page reader.', groups: [
    ['Reader', [INFO('How', 'Download a .zip/.cbz, then tap “Read comic” in Downloads. Pages render full-width in order.')]]]},
  { id: 'textfile', icon: '📄', title: 'Text files', desc: 'Plain-text, logs, HTML and data files.', groups: [
    ['Text', [T('textWrap', 'Wrap long lines', 'Off keeps code and logs unbroken (horizontal scroll).'),
      SEL('textEncoding', 'Decoding', 'Used when a text file has no declared charset.', [['utf-8', 'UTF-8'], ['windows-1252', 'Windows-1252']])]]]},
  { id: 'video', icon: '🎬', title: 'Video', desc: 'Sniffing, streaming and saving video.', groups: [
    ['Video', [T('videoSniff', 'Scan pages for media', 'DOM scan on page load + periodic re-scan.'),
      T('downloadPromptSniff', 'Announce found media', 'Toast + floating button when videos appear.')]]]},
  { id: 'night', icon: '🌙', title: 'Night mode', desc: 'Scheduled true-black theme plus an invert filter on browsing frames (great for bright sites).', groups: [
    ['Schedule', [T('nightMode', 'Scheduled night mode', 'Forces black theme inside the window below.'),
      TXT('nightStart', 'Start (HH:MM)', 'e.g. 20:00'),
      TXT('nightEnd', 'End (HH:MM)', 'e.g. 07:00 — windows past midnight work.'),
      RNG('nightIntensity', 'Frame brightness', 'Scales the inverted frame.', 50, 100, 5, v => v + '%')]]]},
  { id: 'doh', icon: '🛡', title: 'DoH VPN (DNS)', desc: 'Soul’s “VPN” is DNS-over-HTTPS: encrypted DNS through 18 presets or your own server. RAGO queries DoH live and can route page DNS habits through it — it does not hide your IP like a full tunnel VPN.', groups: [
    ['Resolver', [T('dohEnabled', 'Enable DoH resolver', 'Marks proxied lookups to use the resolver below.'),
      SEL('dohPreset', 'Preset resolver', 'Cloudflare, Google, Quad9 and friends.', [['cloudflare', 'Cloudflare'], ['google', 'Google DNS'], ['quad9', 'Quad9'], ['nextdns', 'NextDNS'], ['opendns', 'OpenDNS'], ['adguard', 'AdGuard DNS'], ['custom', 'Custom server…']]),
      TXT('dohCustom', 'Custom DoH URL', 'Full https://…/dns-query endpoint.', { showIf: ['dohPreset', 'custom'] }),
      TXT('dohIps', 'Fallback IPs (note)', 'Free text for your own notes (e.g. 1.1.1.1, 8.8.8.8).'),
      BTN('Test resolver', 'Live query for example.com through the RAGO server.', 'dohTest'),
      CUST('Test result', '', 'dohout')]]]},
  { id: 'torrent', icon: '🧲', title: 'Torrent', desc: 'WebTorrent streaming in the browser: magnet links and .torrent files, playable while downloading.', groups: [
    ['Engine', [T('torrentEnabled', 'Enable torrent engine', 'WebTorrent over WebRTC to public trackers.'),
      RNG('torrentMaxActive', 'Max active torrents (note)', 'Stored preference; the web engine shares one client.', 1, 6, 1, v => v),
      BTN('Open torrent panel', 'Jump to the streaming panel.', 'openTorrent')]]]},
  { id: 'cast', icon: '▣', title: 'Cast', desc: 'Send page videos to a TV with the Google Cast sender SDK (Chrome/Edge).', groups: [
    ['Cast', [T('castEnabled', 'Enable Cast', 'Loads the Cast sender SDK when needed.'),
      BTN('Cast current media…', 'Uses the first video on this page, or the page URL.', 'castNow')]]]},
  { id: 'ocr', icon: 'Aa', title: 'OCR', desc: 'On-device OCR with Tesseract.js (downloads once, then cached). Images never leave the device.', groups: [
    ['Engine', [SEL('ocrLang', 'OCR language', '', [['eng', 'English'], ['hin', 'Hindi'], ['kor', 'Korean'], ['jpn', 'Japanese'], ['chi_sim', 'Chinese (Simplified)'], ['spa', 'Spanish'], ['fra', 'French']]),
      T('ocrAuto', 'OCR scanned images automatically', 'When you pick an image in Scan, run OCR instead of QR decode.')]]]},
  { id: 'qr', icon: '▦', title: 'QR & barcode', desc: 'Camera scanning with jsQR — fully offline.', groups: [
    ['Feedback', [T('qrVibrate', 'Vibrate on scan', 'Short buzz on a successful decode.'),
      T('qrBeep', 'Beep on scan', '880 Hz blip.'),
      T('qrAutoOpen', 'Auto-open links', 'Valid http(s) results open in a new tab.')]]]},
  { id: 'tts', icon: '🔊', title: 'Text-to-speech', desc: 'Listen to pages and reader articles with your system voices.', groups: [
    ['Voice', [CUST('Voice', '', 'ttsvoice'),
      RNG('ttsRate', 'Rate', '', 0.5, 2, 0.1, v => v + '×'),
      RNG('ttsPitch', 'Pitch', '', 0.5, 1.5, 0.1, v => v),
      BTN('Test voice', 'Speaks a sample sentence.', 'ttsTest')]]]},
  { id: 'backup', icon: '💾', title: 'Backup & restore', desc: 'One JSON file with bookmarks, history, passwords, scripts, settings and sites. Google Drive needs your own OAuth client, so RAGO gives you the steps instead of a fake button.', groups: [
    ['Local', [BTN('Export backup (.json)', 'Downloads rago-backup.json.', 'backupExport'),
      BTN('Import backup…', 'Restores a previous export, then reloads.', 'backupImport'),
      BTN('Google Drive…', 'Steps for Drive backup with your own OAuth client.', 'driveInfo')]]]},
  { id: 'theme', icon: '🎨', title: 'Theme', desc: 'Accent colors and motion — the look of RAGO itself.', groups: [
    ['Look', [SEL('accent', 'Accent gradient', '', [['violet', 'Violet → Cyan'], ['cyan', 'Cyan → Sky'], ['rose', 'Rose → Amber'], ['emerald', 'Emerald → Lime'], ['amber', 'Amber → Orange']]),
      SEL('theme', 'Mode', 'Shared with Display.', [['auto', 'Auto'], ['light', 'Light'], ['dark', 'Dark'], ['black', 'True black']]),
      T('animations', 'Transitions & springs', 'Off = instant UI (reduced motion).')]]]},
  { id: 'permission', icon: '🔐', title: 'Permissions', desc: 'Per-site choices RAGO remembers (camera for Scan, etc.) and site overrides.', groups: [
    ['Sites', [CUST('Saved site settings', '', 'sitelist'),
      BTN('Reset all site settings', 'Clears every per-site override.', 'clearSites', true)]]]},
  { id: 'prompt', icon: '💬', title: 'Prompts & popups', desc: 'Dialogs, popups and confirmations.', groups: [
    ['Dialogs', [T('blockPopups', 'Block pop-up windows', 'Popup links stay in the same tab (applies on reload).'),
      T('confirmCloseTabs', 'Confirm closing all tabs', 'Shared with Tabs settings.'),
      T('downloadPromptSniff', 'Ask about found media', 'Shared with Downloads settings.')]]]},
  { id: 'about', icon: 'ℹ', title: 'About RAGO', desc: 'Version, install and credits. RAGO is an original implementation inspired by Soul Browser’s feature set — no Soul code or assets are included.', groups: [
    ['App', [CUST('About RAGO', '', 'about'),
      BTN('Install RAGO (PWA)', 'Add RAGO to your home screen / app list.', 'installPwa'),
      BTN('Check server version', 'Pings /api/health on this RAGO server.', 'healthPing')]]]},
];
/* ═══ Settings renderer ═════════════════════════════════════ */
let curCat = 'main';
function openSettings(cat) {
  $('#settingsView').hidden = false;
  renderCats(); renderCat(cat || S.lastCat || 'main');
}
RAGO.openSettings = openSettings;
function renderCats() {
  $('#settingsCats').innerHTML = CATS.map(c => `<button data-cat="${c.id}" class="${c.id === curCat ? 'active' : ''}"><span class="scIcon">${c.icon}</span>${esc(c.title)}</button>`).join('');
  $$('#settingsCats button').forEach(b => b.onclick = () => renderCat(b.dataset.cat));
}
function rowHtml(row) {
  const showIf = row.showIf ? ` data-showif="${esc(row.showIf[0])}=${esc(row.showIf[1])}"` : '';
  const main = `<span class="sMain"><b>${esc(row.label || '')}</b>${row.desc ? `<small>${esc(row.desc)}</small>` : ''}</span>`;
  if (row.type === 'toggle') return `<div class="setRow"${showIf}>${main}<button class="switch ${S[row.k] ? 'on' : ''}" data-setk="${row.k}" data-type="toggle" role="switch" aria-checked="${!!S[row.k]}" aria-label="${esc(row.label)}"></button></div>`;
  if (row.type === 'select') return `<div class="setRow"${showIf}>${main}<select data-setk="${row.k}" data-type="select" aria-label="${esc(row.label)}">${row.opts.map(([v, l]) => `<option value="${esc(v)}" ${String(S[row.k]) === String(v) ? 'selected' : ''}>${esc(l)}</option>`).join('')}</select></div>`;
  if (row.type === 'text') return `<div class="setRow"${showIf}>${main}<input type="text" data-setk="${row.k}" data-type="text" value="${esc(S[row.k] ?? '')}" aria-label="${esc(row.label)}"></div>`;
  if (row.type === 'range') return `<div class="setRow"${showIf}>${main}<input type="range" min="${row.min}" max="${row.max}" step="${row.step}" value="${S[row.k] ?? row.min}" data-setk="${row.k}" data-type="range" aria-label="${esc(row.label)}"><span class="sVal" data-rangeval="${row.k}">${row.fmt ? row.fmt(S[row.k] ?? row.min) : (S[row.k] ?? row.min)}</span></div>`;
  if (row.type === 'button') return `<button class="setRow" data-act="${row.act}" ${showIf}>${main}<span class="sVal" ${row.danger ? 'style="color:var(--bad)"' : ''}>${row.danger ? 'Clear' : 'Open'} ›</span></button>`;
  if (row.type === 'info') {
    if (row.label === 'Status' && !row.desc) return `<div class="setRow"${showIf}><span class="sMain"><b>${esc(row.label)}</b><small id="adCount">Syncing with the RAGO proxy…</small></span></div>`;
    return `<div class="setRow"${showIf}>${main}</div>`;
  }
  if (row.type === 'custom') return `<div class="setRow" style="display:block"${showIf}>${main}<div data-custom="${row.name}" style="margin-top:10px"></div></div>`;
  return `<div class="setRow"${showIf}>${main}</div>`;
}
function refreshShowIf() {
  $$('#settingsPage [data-showif]').forEach(el => {
    const [k, v] = el.dataset.showif.split('=');
    el.style.display = String(S[k]) === v ? '' : 'none';
  });
}
function renderCat(id) {
  const cat = CATS.find(c => c.id === id) || CATS[0];
  curCat = cat.id; S.lastCat = cat.id; RAGO.saveSettings();
  renderCats();
  let h = `<h3>${esc(cat.title)}</h3><p class="setDesc">${esc(cat.desc)}</p>`;
  for (const [head, rows] of cat.groups) h += `<div class="setHead">${esc(head)}</div><div class="setGroup">${rows.map(rowHtml).join('')}</div>`;
  const page = $('#settingsPage'); page.innerHTML = h; page.scrollTop = 0;
  // wire controls
  $$('#settingsPage [data-setk]').forEach(el => {
    const k = el.dataset.setk, type = el.dataset.type;
    if (type === 'toggle') el.onclick = () => { const v = !S[k]; RAGO.set(k, v); el.classList.toggle('on', v); el.setAttribute('aria-checked', v); refreshShowIf(); };
    else if (type === 'select') el.onchange = () => { RAGO.set(k, el.value); refreshShowIf(); };
    else if (type === 'text') el.onchange = () => RAGO.set(k, el.value);
    else if (type === 'range') el.oninput = () => { const v = parseFloat(el.value); RAGO.set(k, v); const lab = $(`[data-rangeval="${k}"]`); const row = CATS.flatMap(c => c.groups.flatMap(g => g[1])).find(r => r.k === k); if (lab) lab.textContent = row?.fmt ? row.fmt(v) : v; refreshShowIf(); };
  });
  $$('#settingsPage [data-act]').forEach(b => b.onclick = () => ACTIONS[b.dataset.act]?.());
  $$('#settingsPage [data-custom]').forEach(el => CUSTOMS[el.dataset.custom]?.(el));
  refreshShowIf();
  if (cat.id === 'adblock') syncAdblockToServer();
}
RAGO.renderCat = renderCat;

/* ── Custom settings sections ───────────────────────────────── */
function fillVoiceSelect(sel) {
  if (!sel) return;
  const vs = ('speechSynthesis' in window ? speechSynthesis.getVoices() : []);
  sel.innerHTML = '<option value="">System default voice</option>' + vs.map(v => `<option ${v.name === S.ttsVoice ? 'selected' : ''}>${esc(v.name)}</option>`).join('');
  sel.onchange = () => RAGO.set('ttsVoice', sel.value);
}
const CUSTOMS = {
  passwords: async function (el) {
    const list = await getPasswords();
    el.innerHTML = `
      <div style="display:flex;flex-direction:column;gap:6px;margin-bottom:12px">
        ${list.length ? list.map(p => `<div style="display:flex;gap:8px;align-items:center;background:var(--card2);border:1px solid var(--line);border-radius:11px;padding:8px 11px">
          <span style="flex:1;min-width:0"><b style="display:block;font-size:13px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${esc(p.host)}</b><small style="color:var(--mut)">${esc(p.user)} · ••••••••</small></span>
          <button class="chipBtn" data-pwdel="${p.id}">Delete</button></div>`).join('') : '<div class="emptyNote">No saved passwords yet.</div>'}
      </div>
      <div style="display:grid;grid-template-columns:1fr 1fr;gap:8px">
        <input id="pwHost" type="text" placeholder="host (shop.example.com)" style="background:var(--card2);border:1px solid var(--line);border-radius:10px;padding:9px 11px">
        <input id="pwUser" type="text" placeholder="username / email" style="background:var(--card2);border:1px solid var(--line);border-radius:10px;padding:9px 11px">
        <input id="pwPass" type="text" placeholder="password" style="background:var(--card2);border:1px solid var(--line);border-radius:10px;padding:9px 11px">
        <button class="btn" id="pwGen">🎲 Generate</button>
      </div>
      <button class="btn primary" id="pwAdd" style="margin-top:10px">Save password</button>`;
    el.querySelector('#pwGen').onclick = () => {
      const chars = 'abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789!@#$%&*?';
      let g = ''; const arr = crypto.getRandomValues(new Uint8Array(18));
      arr.forEach(n => g += chars[n % chars.length]);
      el.querySelector('#pwPass').value = g; RAGO.toast('Strong password generated & filled');
    };
    el.querySelector('#pwAdd').onclick = async () => {
      const host = el.querySelector('#pwHost').value.trim().replace(/^https?:\/\//, '').split('/')[0];
      const user = el.querySelector('#pwUser').value.trim(), pass = el.querySelector('#pwPass').value;
      if (!host || !user || !pass) return RAGO.toast('Host, username and password are all needed');
      await DB.put('passwords', { id: uid(), host: host.toLowerCase(), user, pass, ts: Date.now() });
      RAGO.toast('Password saved for ' + host); CUSTOMS.passwords(el);
    };
    $$('[data-pwdel]', el).forEach(b => b.onclick = async () => { await DB.del('passwords', b.dataset.pwdel); CUSTOMS.passwords(el); });
  },
  adhosts: function (el) {
    el.innerHTML = `<textarea id="adHostsTa" rows="6" style="width:100%;background:var(--card2);border:1px solid var(--line);border-radius:12px;padding:11px;outline:none" placeholder="one host per line, e.g. ads.example.com">${esc(storedAdHosts().join('\n'))}</textarea>
      <div style="display:flex;gap:8px;margin-top:9px"><button class="btn primary" id="adHostsSave">Save & activate</button><button class="btn" id="adHostsClear">Clear custom</button></div>`;
    el.querySelector('#adHostsSave').onclick = async () => {
      const hosts = el.querySelector('#adHostsTa').value.split(/\s+/).map(s => s.trim().toLowerCase()).filter(s => /^[a-z0-9.-]+\.[a-z]{2,}$/.test(s));
      saveAdHosts(hosts); const n = await syncAdblockToServer(); RAGO.toast('Custom blocklist active: ' + n + ' hosts');
    };
    el.querySelector('#adHostsClear').onclick = async () => { saveAdHosts([]); el.querySelector('#adHostsTa').value = ''; await syncAdblockToServer(); RAGO.toast('Custom hosts cleared'); };
  },
  dohout: function (el) { el.innerHTML = '<div class="finePrint" id="dohOutPre">Not tested yet — tap “Test resolver”.</div>'; },
  audiolist: function (el) {
    const audios = DL.records.filter(r => r.kind === 'audio');
    el.innerHTML = audios.length ? audios.map(a => `<div style="display:flex;gap:9px;align-items:center;padding:6px 0"><span>🎵</span><span style="flex:1;min-width:0"><b style="display:block;font-size:13px">${esc(a.name)}</b><small style="color:var(--mut)">${fmtBytes(a.size)}</small></span><button class="chipBtn" data-auplay="${a.id}">Play</button></div>`).join('')
      : '<div class="emptyNote">No audio downloads yet — sniffers and the Downloads panel collect them here.</div>';
    $$('[data-auplay]', el).forEach(b => b.onclick = () => { const r = DL.records.find(x => x.id === b.dataset.auplay); if (r) openPlayer(r.blobUrl || r.url, r.name, 'audio'); });
  },
  ttsvoice: function (el) {
    el.innerHTML = '<select style="width:100%;background:var(--card2);border:1px solid var(--line);border-radius:11px;padding:10px"></select>';
    fillVoiceSelect(el.querySelector('select'));
  },
  sitelist: function (el) {
    const hosts = Object.keys(RAGO.sites);
    el.innerHTML = hosts.length ? hosts.map(h => { const st = RAGO.sites[h]; const bits = []; if (st.js === false) bits.push('JS off'); if (st.ua) bits.push(st.ua); if (st.adblock === false) bits.push('adblock off'); if (st.perms) bits.push(Object.keys(st.perms).length + ' permission(s)');
      return `<div style="display:flex;gap:9px;align-items:center;padding:7px 0"><span style="flex:1;min-width:0"><b style="display:block;font-size:13px">${esc(h)}</b><small style="color:var(--mut)">${esc(bits.join(' · ') || 'custom')}</small></span><button class="chipBtn" data-siteclr="${esc(h)}">Clear</button></div>`; }).join('')
      : '<div class="emptyNote">No per-site settings yet. Tap the 🔒 in the address bar on any page.</div>';
    $$('[data-siteclr]', el).forEach(b => b.onclick = () => { delete RAGO.sites[b.dataset.siteclr]; try { localStorage.setItem('rago.sites.v1', JSON.stringify(RAGO.sites)); } catch {} CUSTOMS.sitelist(el); });
  },
  about: function (el) {
    el.innerHTML = `<div style="display:flex;flex-direction:column;gap:7px;font-size:13.5px">
      <div><b>Version</b> · RAGO Browser 1.0.0 (web release)</div>
      <div><b>Engine</b> · Same-origin reading proxy + your browser’s web engine</div>
      <div><b>Includes</b> · Tabs & secret tabs · Adblock + subscriptions · Userscripts (GM_*) · Downloads · Torrent streaming · Media sniffer · Reader · Translate · TTS · OCR · QR scan · Cast · DoH resolver test · PIN lock · Backup</div>
      <div><b>Credits</b> · Original RAGO implementation inspired by Soul Browser’s feature set. Libraries: WebTorrent, JSZip, jsQR, Tesseract.js. No Soul code or assets included.</div>
      <div><b>Android</b> · A companion native Android source tree lives in <code>rago/android/</code> in the repo (same feature blueprint).</div></div>`;
  },
};

/* ── Settings actions ───────────────────────────────────────── */
function pickFile(accept, cb) {
  const inp = document.createElement('input'); inp.type = 'file'; inp.accept = accept;
  inp.onchange = () => { if (inp.files[0]) cb(inp.files[0]); };
  inp.click();
}
const ACTIONS = {
  exportScripts: async () => {
    const all = await DB.all('scripts').catch(() => []);
    saveBlob(new Blob([JSON.stringify(all, null, 2)], { type: 'application/json' }), 'rago-userscripts.json');
    RAGO.toast('Exported ' + all.length + ' script(s)');
  },
  importScripts: () => pickFile('.json,.js,text/plain', async f => {
    const text = await f.text();
    try {
      const j = JSON.parse(text);
      const arr = Array.isArray(j) ? j : [j];
      for (const s of arr) { if (s && s.code) await DB.put('scripts', { id: s.id || uid(), code: s.code, meta: s.meta || parseUserscript(s.code), name: s.name || 'script', enabled: s.enabled !== false, ts: Date.now() }); }
      RAGO.toast('Imported scripts');
    } catch {
      const meta = parseUserscript(text);
      await DB.put('scripts', { id: uid(), code: text, meta, name: meta.name, enabled: true, ts: Date.now() });
      RAGO.toast('Imported “' + meta.name + '”');
    }
    if (RAGO.renderers.panelScripts) RAGO.renderers.panelScripts();
  }),
  setPin: () => RAGO.startSetPin(),
  clearPin: () => {
    localStorage.removeItem('rago.pin.hash'); S.lockEnabled = false; S.lockOnLeave = false; RAGO.saveSettings();
    RAGO.toast('PIN removed'); renderCat(curCat);
  },
  clearDlDone: async () => {
    const done = DL.records.filter(r => r.done || r.status === 'error' || r.status === 'cancelled');
    for (const r of done) await DB.del('downloads', r.id).catch(() => {});
    DL.records = DL.records.filter(r => !done.includes(r));
    renderDownloads(); RAGO.toast('Cleared ' + done.length + ' finished record(s)');
  },
  'sub-easylist': () => fetchSubscription('easylist'),
  'sub-easyprivacy': () => fetchSubscription('easyprivacy'),
  'sub-ubo': () => fetchSubscription('ubo'),
  dohTest: async () => {
    const out = $('#dohOutPre'); if (out) out.textContent = 'Querying…';
    const server = (S.dohPreset === 'custom' && S.dohCustom) ? S.dohCustom : (DOH_PRESETS[S.dohPreset] || DOH_PRESETS.cloudflare);
    try {
      const r = await fetch('/api/doh?server=' + encodeURIComponent(server) + '&q=example.com&type=A');
      const j = await r.json();
      const answers = (j.Answer || []).map(a => a.data).join(', ') || '(no answer)';
      if (out) out.innerHTML = '<pre style="white-space:pre-wrap;word-break:break-word">' + esc(JSON.stringify(j, null, 2).slice(0, 900)) + '</pre><div style="margin-top:6px">example.com → <b>' + esc(answers) + '</b></div>';
      RAGO.toast('DoH answers: ' + answers);
    } catch (e) { if (out) out.textContent = 'Test failed: ' + e.message; }
  },
  openTorrent: () => { $('#settingsView').hidden = true; RAGO.openPanel('panelTorrent'); },
  castNow: () => { $('#settingsView').hidden = true; RAGO.openPanel('panelCast'); castNow(); },
  ttsTest: () => speak('Hello from RAGO. This is your text to speech voice, reading the page aloud.'),
  backupExport: async () => {
    const data = {
      app: 'RAGO', version: RAGO.v, exportedAt: new Date().toISOString(), settings: S, sites: RAGO.sites,
      bookmarks: await DB.all('bookmarks').catch(() => []), folders: await DB.all('folders').catch(() => []),
      history: await DB.all('history').catch(() => []), passwords: await DB.all('passwords').catch(() => []),
      scripts: await DB.all('scripts').catch(() => []), downloads: (await DB.all('downloads').catch(() => [])).map(dlStrip),
      quick: RAGO.getQuick(), adblockHosts: storedAdHosts(),
    };
    saveBlob(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }), 'rago-backup.json');
    RAGO.toast('Backup downloaded (rago-backup.json)');
  },
  backupImport: () => pickFile('.json,application/json', async f => {
    try {
      const j = JSON.parse(await f.text());
      if (j.app !== 'RAGO') return RAGO.toast('Not a RAGO backup file');
      for (const store of ['bookmarks', 'folders', 'history', 'passwords', 'scripts']) {
        await DB.clear(store).catch(() => {});
        for (const rec of (j[store] || [])) await DB.put(store, rec).catch(() => {});
      }
      await DB.clear('downloads').catch(() => {});
      for (const rec of (j.downloads || [])) await DB.put('downloads', rec).catch(() => {});
      if (j.settings) { Object.assign(S, j.settings); RAGO.saveSettings(); }
      if (j.sites) { try { localStorage.setItem('rago.sites.v1', JSON.stringify(j.sites)); } catch {} }
      if (j.quick) { try { localStorage.setItem('rago.quick.v1', JSON.stringify(j.quick)); } catch {} }
      if (j.adblockHosts) saveAdHosts(j.adblockHosts);
      await syncAdblockToServer();
      RAGO.toast('Backup imported — reloading…');
      setTimeout(() => location.reload(), 700);
    } catch (e) { RAGO.toast('Import failed: ' + e.message); }
  }),
  driveInfo: () => {
    const m = openDynModal(`<div class="modalHead"><h3>Google Drive backup</h3><span class="panelSpacer"></span><button class="iconBtn" data-close-modal>✕</button></div>
      <p style="color:var(--mut)">RAGO’s Drive backup mirrors Soul’s — but browsers require <b>your own Google OAuth client</b> before any file can be written to your Drive. Honest steps:</p>
      <ol style="color:var(--mut);line-height:1.7;padding-left:20px">
        <li>Create an OAuth 2.0 <i>Web application</i> client in Google Cloud Console (Drive API scope).</li>
        <li>Put its Client ID into a local RAGO config and serve RAGO from that origin.</li>
        <li>Export a backup above (Settings → Backup), then upload <b>rago-backup.json</b> to Drive — or wire the Drive API upload from that file.</li>
      </ol>
      <div class="modalRow"><button class="btn" id="drvExport">Export backup now</button><button class="btn primary" id="drvOpen">Open Google Drive</button></div>`);
    m.querySelector('#drvExport').onclick = () => ACTIONS.backupExport();
    m.querySelector('#drvOpen').onclick = () => window.open('https://drive.google.com', '_blank');
  },
  clearSites: () => {
    for (const k of Object.keys(RAGO.sites)) delete RAGO.sites[k];
    try { localStorage.setItem('rago.sites.v1', '{}'); } catch {}
    RAGO.toast('All site settings cleared'); renderCat(curCat);
  },
  installPwa: async () => {
    if (RAGO.deferredInstall) { RAGO.deferredInstall.prompt(); const ch = await RAGO.deferredInstall.userChoice.catch(() => null); RAGO.toast(ch?.outcome === 'accepted' ? 'RAGO installed' : 'Install dismissed'); RAGO.deferredInstall = null; }
    else RAGO.toast('Install: use your browser’s “Install / Add to Home screen”, or open RAGO from a tab then use the menu → Install app.');
  },
  healthPing: async () => {
    try { const r = await fetch('/api/health'); const j = await r.json(); RAGO.toast('Server: RAGO v' + j.version + ' · adblock hosts: ' + j.adblockHosts); }
    catch (e) { RAGO.toast('Server unreachable: ' + e.message); }
  },
};
/* ═══ Wiring + boot ═════════════════════════════════════════ */
const SCRIPT_TEMPLATE = `// ==UserScript==
// @name        My RAGO script
// @namespace   rago.local
// @version     1.0
// @match       https://example.com/*
// @grant       GM_getValue
// @grant       GM_setValue
// ==/UserScript==

(function () {
  'use strict';
  console.log('Hello from RAGO userscript');
})();`;
function navGo(n) {
  switch (n) {
    case 'home': RAGO.closePanels(); RAGO.goHome(); break;
    case 'tabs': RAGO.openPanel('panelTabs'); break;
    case 'bookmarks': RAGO.openPanel('panelBookmarks'); break;
    case 'history': RAGO.openPanel('panelHistory'); break;
    case 'downloads': RAGO.openPanel('panelDownloads'); break;
    case 'torrent': RAGO.openPanel('panelTorrent'); break;
    case 'scripts': RAGO.openPanel('panelScripts'); break;
    case 'qr': showStaticModal('scanModal'); break;
    case 'lock': RAGO.lockNow(); break;
    case 'settings': openSettings(); break;
  }
}
async function biometricAttempt() {
  if (S.biometric !== true) return RAGO.toast('Biometrics are off — enable in Settings → Security');
  if (!window.PublicKeyCredential) return RAGO.toast('This browser has no WebAuthn/passkey support — your PIN works everywhere');
  try {
    await navigator.credentials.get({ publicKey: { challenge: crypto.getRandomValues(new Uint8Array(32)), timeout: 60000, userVerification: 'required' } });
    unlockNow(); RAGO.toast('Biometric unlock accepted');
  } catch { RAGO.toast('No registered passkey here — use your PIN'); }
}
function showWelcome() {
  const m = openDynModal(`
    <div style="text-align:center;padding-top:4px">
      <div class="bootLogo" style="width:64px;height:64px;font-size:34px;margin:0 auto 12px">R</div>
      <h3 style="font-size:21px">Welcome to RAGO Browser</h3>
      <p style="color:var(--mut);margin:8px auto 4px;max-width:460px">A deep browser in one file: tabs & secret tabs, adblock with filter lists, userscripts, downloads, torrent streaming, a media sniffer, reader, translate, listen, OCR + QR, cast, DoH and a PIN lock.</p>
    </div>
    <div id="wcPrivText" hidden style="background:var(--card);border:1px solid var(--line);border-radius:14px;padding:13px 15px;font-size:13px;color:var(--mut);margin:12px 0">
      RAGO’s web release runs a small personal proxy on this server: pages load through it so they can live inside RAGO. Private/loopback addresses are refused by default. Secret tabs save nothing on this device. Don’t expose the proxy publicly without a password in front of it.
    </div>
    <div class="modalRow two" style="margin-top:14px">
      <button class="btn" id="wcPriv">How privacy works</button>
      <button class="btn primary" id="wcStart">Start browsing</button>
    </div>`);
  m.querySelector('#wcPriv').onclick = () => { const t = m.querySelector('#wcPrivText'); t.hidden = !t.hidden; };
  m.querySelector('#wcStart').onclick = () => { try { localStorage.setItem('rago.consent.v1', '1'); } catch {} closeDynModals(); RAGO.toast('Welcome to RAGO — try the ⁞ menu'); };
}
function onKeys(e) {
  // volume-key scrolling (independent of shortcuts toggle)
  if (S.volumeScroll && (e.key === 'AudioVolumeUp' || e.key === 'AudioVolumeDown')) {
    const amt = e.key === 'AudioVolumeUp' ? -350 : 350;
    try { RAGO.activeTab()?.iframe?.contentWindow?.scrollBy(0, amt); } catch {}
  }
  if (e.key === 'Escape') {
    if (findBarEl && findBarEl.style.display !== 'none') return closeFind();
    if (!$('#ctxMenu').hidden) return hideCtx();
    if ($$('.modalSheet.dyn').length) return closeDynModals();
    if (!$('#readerView').hidden) { stopSpeak(); return $('#readerView').hidden = true; }
    if (!$('#imgViewer').hidden) return $('#imgViewer').hidden = true;
    if (!$('#settingsView').hidden) return $('#settingsView').hidden = true;
    return RAGO.closePanels();
  }
  if (S.shortcuts === false) return;
  const mod = e.ctrlKey || e.metaKey;
  if (e.altKey && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')) { e.preventDefault(); safeFrameNav(e.key === 'ArrowLeft' ? -1 : 1); return; }
  if (!mod) return;
  const k = e.key.toLowerCase();
  if (k === 't' && e.shiftKey) { e.preventDefault(); const c = Tabs.closed.pop(); if (c) RAGO.openUrl(c.url, { newTab: true, tab: { secret: c.secret } }); else RAGO.toast('No closed tab to reopen'); }
  else if (k === 't') { e.preventDefault(); RAGO.newTab(); $('#omni').focus(); }
  else if (k === 'w') { e.preventDefault(); const t = RAGO.activeTab(); if (t && Tabs.list.length) RAGO.closeTab(t.id); }
  else if (k === 'l') { e.preventDefault(); const o = $('#omni'); o.focus(); o.select(); }
  else if (k === 'f') { e.preventDefault(); openFind(); }
  else if (k === 'r') { e.preventDefault(); frameReload(); }
}
function bootFeatures() {
  applyAccent(); applyDensity();
  const bn = $('#bottomNav'); if (bn) bn.style.display = S.showBottomBar === false ? 'none' : '';
  if (S.lockEnabled && hasPin()) lockNow();
  /* nav */
  $$('[data-nav]').forEach(b => b.addEventListener('click', () => navGo(b.dataset.nav)));
  $('#bnSearch')?.addEventListener('click', () => { if (RAGO.currentScreen !== 'browser') RAGO.newTab(); setTimeout(() => $('#omni').focus(), 60); });
  /* toolbar */
  $('#backBtn').onclick = () => safeFrameNav(-1);
  $('#fwdBtn').onclick = () => safeFrameNav(1);
  $('#reloadBtn').onclick = () => frameReload();
  const omni = $('#omni');
  omni.addEventListener('focus', () => omni.select());
  omni.addEventListener('input', () => RAGO.fetchSuggest(omni, $('#suggest')));
  omni.addEventListener('keydown', e => {
    const box = $('#suggest');
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      const btns = $$('#suggest button');
      if (!btns.length) return;
      sgIndex = e.key === 'ArrowDown' ? Math.min(btns.length - 1, sgIndex + 1) : Math.max(-1, sgIndex - 1);
      btns.forEach((b, i) => b.classList.toggle('sel', i === sgIndex));
    } else if (e.key === 'Enter') {
      const sel = sgIndex >= 0 ? $$('#suggest button')[sgIndex] : null;
      const text = sel ? (sgItems[sgIndex]?.url || omni.value) : omni.value;
      box.hidden = true; sgIndex = -1;
      if (text.trim()) RAGO.openUrl(text);
    } else if (e.key === 'Escape') { box.hidden = true; omni.blur(); }
  });
  omni.addEventListener('blur', () => setTimeout(() => { $('#suggest').hidden = true; }, 180));
  $('#omniGo').onclick = () => { if (omni.value.trim()) RAGO.openUrl(omni.value); };
  $('#starBtn').onclick = async () => {
    const tab = RAGO.activeTab(); if (!tab?.url) return RAGO.toast('Open a page first');
    const all = await DB.all('bookmarks').catch(() => []);
    const ex = all.find(b => b.url === tab.url);
    if (ex) { await DB.del('bookmarks', ex.id); tab.bookmarked = false; RAGO.toast('Bookmark removed'); }
    else { await DB.put('bookmarks', { id: uid(), name: tab.title || tab.host, url: tab.url, folderId: '', ts: Date.now() }); tab.bookmarked = true; RAGO.toast('Bookmarked'); }
    RAGO.syncToolbar(tab);
    if (RAGO.renderers.panelBookmarks && RAGO.openPanelId() === 'panelBookmarks') RAGO.renderers.panelBookmarks();
    renderWidgets();
  };
  $('#castBtn').onclick = () => RAGO.openPanel('panelCast');
  $('#menuBtn').onclick = () => RAGO.openPanel('panelMenu');
  $('#tabsBtn').onclick = () => RAGO.openPanel('panelTabs');
  $('#lockIcon').onclick = () => { const t = RAGO.activeTab(); if (t?.host) openSiteSettings(t.host); };
  $('#readerBtn').onclick = () => RAGO.openReader();
  $('#transBtn').onclick = () => { RAGO.openPanel('panelTranslate'); if (RAGO.lastSelection) $('#trInput').value = RAGO.lastSelection; };
  $('#ttsBtn').onclick = () => { if (F._speaking) { stopSpeak(); RAGO.toast('Stopped'); } else speak(pageText(RAGO.activeTab())); };
  $('#sniffBtn').onclick = () => RAGO.openPanel('panelSniff');
  $('#sniffFab').onclick = () => RAGO.openPanel('panelSniff');
  $('#floatBtn').onclick = e => {
    const r = e.currentTarget.getBoundingClientRect();
    showCtxItems([
      { icon: '＋', label: 'New tab', fn: () => RAGO.newTab() },
      { icon: '🕶', label: 'New secret tab', fn: () => S.secretTabs === false ? RAGO.toast('Secret tabs are off (Settings → Tabs)') : RAGO.newTab({ secret: true }) },
      { icon: '▦', label: 'Scan QR / OCR', fn: () => showStaticModal('scanModal') },
      { icon: '🌐', label: 'Translate', fn: () => RAGO.openPanel('panelTranslate') },
      { icon: '⬇', label: 'Download page HTML', fn: async () => { const t = RAGO.activeTab(); if (t?.url) { const rr = await fetch(RAGO.proxyUrlFor(t.url)); saveBlob(await rr.blob(), (t.host || 'page') + '.html'); } } },
    ], r.left, Math.max(10, r.top - 270));
  };
  $('#closeSecretBtn').onclick = () => { Tabs.list.filter(t => t.secret).slice().forEach(t => RAGO.closeTab(t.id)); RAGO.toast('Secret tabs closed'); };
  /* panels */
  $$('.closePanel').forEach(b => b.onclick = () => RAGO.closePanels());
  $('#sheetScrim').onclick = () => RAGO.closePanels();
  $('#newTabBtn').onclick = () => { RAGO.newTab(); RAGO.closePanels(); };
  $('#newSecretTabBtn').onclick = () => { if (S.secretTabs === false) return RAGO.toast('Secret tabs are off (Settings → Tabs)'); RAGO.newTab({ secret: true }); RAGO.closePanels(); };
  $('#closeAllTabsBtn').onclick = () => {
    if (S.confirmCloseTabs && !confirm('Close all tabs?')) return;
    [...Tabs.list].forEach(t => RAGO.closeTab(t.id));
    RAGO.newTab(); RAGO.renderers.panelTabs(); RAGO.toast('All tabs closed');
  };
  $('#tabGroupFilter').onchange = () => RAGO.renderers.panelTabs();
  $('#tabGrid').addEventListener('contextmenu', e => {
    const card = e.target.closest('[data-tab]'); if (!card) return;
    e.preventDefault();
    const tab = Tabs.list.find(t => t.id === card.dataset.tab); if (!tab) return;
    showCtxItems([
      { icon: '📌', label: tab.pinned ? 'Unpin tab' : 'Pin tab', fn: () => { tab.pinned = !tab.pinned; RAGO.persistTabs(); RAGO.renderers.panelTabs(); } },
      { icon: '✕', label: 'Close tab', fn: () => { RAGO.closeTab(tab.id); RAGO.renderers.panelTabs(); } },
    ], e.clientX, e.clientY);
  });
  /* bookmarks panel */
  $('#addFolderBtn').onclick = async () => { const name = prompt('Folder name:'); if (!name) return; await DB.put('folders', { id: uid(), name, ts: Date.now() }); RAGO.renderers.panelBookmarks(); };
  $('#addBookmarkBtn').onclick = async () => {
    const url = prompt('Bookmark URL:', RAGO.activeTab()?.url || 'https://'); if (!url) return;
    const name = prompt('Name:', hostOf(url.startsWith('http') ? url : 'https://' + url)) || 'Bookmark';
    await DB.put('bookmarks', { id: uid(), name, url: url.startsWith('http') ? url : 'https://' + url, folderId: '', ts: Date.now() });
    RAGO.renderers.panelBookmarks(); RAGO.toast('Bookmark added');
  };
  $('#bookmarkSearch').addEventListener('input', debounce(() => RAGO.renderers.panelBookmarks(), 200));
  /* history panel */
  $('#clearHistoryBtn').onclick = async () => { if (!confirm('Delete all history?')) return; await DB.clear('history'); RAGO.renderers.panelHistory(); renderContinue(); RAGO.toast('History cleared'); };
  $('#historySearch').addEventListener('input', debounce(() => RAGO.renderers.panelHistory(), 200));
  /* downloads panel */
  $('#addDownloadBtn').onclick = () => { const r = $('#dlAddRow'); r.hidden = !r.hidden; if (!r.hidden) $('#dlUrlInput').focus(); };
  const dlGo = () => { const v = $('#dlUrlInput').value.trim(); if (!v) return; addDownload(v.startsWith('http') ? v : 'https://' + v); $('#dlUrlInput').value = ''; $('#dlAddRow').hidden = true; };
  $('#dlUrlGo').onclick = dlGo;
  $('#dlUrlInput').addEventListener('keydown', e => { if (e.key === 'Enter') dlGo(); });
  /* torrent panel */
  $('#magnetGo').onclick = () => { const v = $('#magnetInput').value.trim(); if (!v) return RAGO.toast('Paste a magnet link first'); addMagnet(v); };
  $('#magnetInput').addEventListener('keydown', e => { if (e.key === 'Enter') $('#magnetGo').click(); });
  $('#torrentFile').addEventListener('change', async e => {
    const f = e.target.files[0]; if (!f) return;
    addTorrentData(await f.arrayBuffer(), f.name); e.target.value = '';
  });
  /* scripts panel + editor */
  $('#newScriptBtn').onclick = () => { editingScriptId = null; $('#scriptEditorTitle').textContent = 'New userscript'; $('#scriptCode').value = SCRIPT_TEMPLATE; $('#scriptUrlInput').value = ''; showStaticModal('scriptEditor'); };
  $('#scriptSaveBtn').onclick = async () => {
    const code = $('#scriptCode').value;
    if (!code.trim()) return RAGO.toast('Script is empty');
    const meta = parseUserscript(code);
    await DB.put('scripts', { id: editingScriptId || uid(), code, meta, name: meta.name, enabled: true, ts: Date.now() });
    hideStaticModal('scriptEditor'); RAGO.renderers.panelScripts();
    RAGO.toast('Saved “' + meta.name + '” — reload a matching page to run it');
  };
  $('#scriptFetchBtn').onclick = async () => {
    const u = $('#scriptUrlInput').value.trim(); if (!u) return RAGO.toast('Paste a .user.js URL first');
    try { const r = await fetch('/api/fetch?url=' + encodeURIComponent(u)); const t = await r.text(); if (!r.ok) throw new Error('HTTP ' + r.status); $('#scriptCode').value = t; RAGO.toast('Script fetched — review, then Save'); }
    catch (e) { RAGO.toast('Fetch failed: ' + e.message); }
  };
  /* translate + cast panels */
  $('#trGo').onclick = async () => {
    const txt = $('#trInput').value.trim(); if (!txt) return;
    $('#trOutput').value = 'Translating…';
    try { $('#trOutput').value = await translateText(txt, $('#trFrom').value, $('#trTo').value); }
    catch (e) { $('#trOutput').value = ''; RAGO.toast('Translate failed: ' + e.message); }
  };
  $('#trPageBtn').onclick = () => { RAGO.closePanels(); translatePage(RAGO.activeTab(), $('#trTo').value); };
  $('#castGoBtn').onclick = () => castNow();
  /* settings view chrome */
  $('#settingsBack').onclick = () => { $('#settingsView').hidden = true; };
  $$('#settingsView .closeFull').forEach(b => b.onclick = () => { $('#settingsView').hidden = true; });
  /* reader */
  const closeReader = () => { stopSpeak(); $('#readerView').hidden = true; };
  $('#readerBack').onclick = closeReader; $('#readerClose').onclick = closeReader;
  $('#readerTtsBtn').onclick = () => { if (F._speaking) { stopSpeak(); RAGO.toast('Stopped'); } else speak(RAGO.readerText || ''); };
  /* image viewer */
  $('#imgClose').onclick = () => { $('#imgViewer').hidden = true; };
  $('#imgBack').onclick = () => { $('#imgViewer').hidden = true; };
  $('#imgRotateBtn').onclick = () => { IMG.rot = (IMG.rot + 90) % 360; applyImgFilter(); };
  $('#imgBright').oninput = e => { IMG.bright = +e.target.value; applyImgFilter(); };
  $('#imgContrast').oninput = e => { IMG.contrast = +e.target.value; applyImgFilter(); };
  $('#imgSepiaBtn').onclick = e => { IMG.sepia = !IMG.sepia; e.currentTarget.textContent = IMG.sepia ? 'Warm filter ✓' : 'Warm filter'; applyImgFilter(); };
  $('#imgResetBtn').onclick = () => { IMG.rot = 0; IMG.bright = 100; IMG.contrast = 100; IMG.sepia = false; $('#imgBright').value = 100; $('#imgContrast').value = 100; $('#imgSepiaBtn').textContent = 'Warm filter'; applyImgFilter(); };
  $('#imgSaveBtn').onclick = () => saveImageProcessed();
  $('#imgWallBtn').onclick = async () => { await saveImageProcessed(); RAGO.toast('Saved — set it as wallpaper from your gallery (browsers can’t set it directly)'); };
  $('#imgStage').addEventListener('dblclick', () => { const el = $('#imgEl'); const z = el.style.transform.includes('scale(1.8)') ? 1 : 1.8; el.style.transform = `rotate(${IMG.rot}deg) scale(${z})`; });
  /* scan modal */
  $('#scanStartBtn').onclick = () => startCamera();
  $('#scanStopBtn').onclick = () => stopCamera();
  $('#scanFile').addEventListener('change', e => { const f = e.target.files[0]; if (f) decodeImageFile(f, S.ocrAuto === true); e.target.value = ''; });
  $('#ocrFile').addEventListener('change', e => { const f = e.target.files[0]; if (f) decodeImageFile(f, true); e.target.value = ''; });
  $('#scanCopyBtn').onclick = () => { navigator.clipboard?.writeText($('#scanResult').value); RAGO.toast('Copied'); };
  $('#scanOpenBtn').onclick = () => { const v = $('#scanResult').value.trim(); if (/^https?:\/\/\S+/i.test(v)) { hideStaticModal('scanModal'); stopCamera(); RAGO.openUrl(v, { newTab: true }); } else RAGO.toast('Result is not a web link'); };
  $('#scanTtsBtn').onclick = () => speak($('#scanResult').value);
  /* lock screen */
  $('#lockBioBtn').onclick = () => biometricAttempt();
  $('#lockForgotBtn').onclick = () => {
    const m = openDynModal(`<div class="modalHead"><h3>Forgot your PIN?</h3><span class="panelSpacer"></span><button class="iconBtn" data-close-modal>✕</button></div>
      <p style="color:var(--mut)">RAGO for web can clear the PIN entirely (this is a convenience lock, not encryption). Your bookmarks, tabs and downloads stay; only the PIN is removed.</p>
      <div class="modalRow"><button class="btn" data-close-modal>Keep my PIN</button><button class="btn danger" id="lkReset">Remove PIN</button></div>`);
    m.querySelector('#lkReset').onclick = () => { localStorage.removeItem('rago.pin.hash'); S.lockEnabled = false; RAGO.saveSettings(); closeDynModals(); unlockNow(); RAGO.toast('PIN removed'); };
  };
  /* home */
  const hs = $('#homeSearch');
  hs.addEventListener('keydown', e => { if (e.key === 'Enter' && hs.value.trim()) { $('#homeSuggest').hidden = true; RAGO.openUrl(hs.value, { newTab: true }); } });
  hs.addEventListener('input', () => RAGO.fetchSuggest(hs, $('#homeSuggest')));
  hs.addEventListener('blur', () => setTimeout(() => { $('#homeSuggest').hidden = true; }, 180));
  $('#editQuickBtn').onclick = e => { const g = $('#quickGrid'); g.classList.toggle('editing'); e.currentTarget.textContent = g.classList.contains('editing') ? 'Done' : 'Edit'; };
  $('#newsRefreshBtn').onclick = () => { newsLoading = false; RAGO.renderNews(); RAGO.toast('Refreshing headlines…'); };
  /* gestures: toolbar swipe tabs + home pull-refresh */
  let tx0 = null;
  $('#toolbar').addEventListener('touchstart', e => { tx0 = e.touches[0].clientX; }, { passive: true });
  $('#toolbar').addEventListener('touchend', e => {
    if (!tx0 || !S.gestures || !S.swipeTabs) return;
    const dx = e.changedTouches[0].clientX - tx0; tx0 = null;
    if (Math.abs(dx) < 70 || Tabs.list.length < 2) return;
    const i = Tabs.list.findIndex(t => t.id === Tabs.activeId);
    const nx = Tabs.list[(i + (dx < 0 ? 1 : -1) + Tabs.list.length) % Tabs.list.length];
    if (nx) { RAGO.activateTab(nx.id); RAGO.toast('Tab: ' + (nx.title || nx.host || 'Home')); }
  }, { passive: true });
  let ty0 = null;
  const homeScroll = $('#homeScroll');
  homeScroll.addEventListener('touchstart', e => { ty0 = e.touches[0].clientY; }, { passive: true });
  homeScroll.addEventListener('touchend', e => {
    if (ty0 == null || !S.gestures || !S.pullRefresh) return;
    const dy = e.changedTouches[0].clientY - ty0; ty0 = null;
    if (dy > 95 && homeScroll.scrollTop === 0) { newsLoading = false; RAGO.renderHomeBits(); RAGO.toast('Refreshed'); }
  }, { passive: true });
  /* keys, lock-on-hide, exit */
  document.addEventListener('keydown', onKeys);
  document.addEventListener('visibilitychange', () => {
    if (document.hidden && S.lockEnabled && S.lockOnLeave && hasPin()) lockNow();
  });
  window.addEventListener('pagehide', () => {
    RAGO.persistTabs();
    if (S.clearOnExit) DB.clear('history').catch(() => {});
  });
  /* tts voices may arrive late */
  if ('speechSynthesis' in window) speechSynthesis.onvoiceschanged = () => {
    const holder = document.querySelector('[data-custom="ttsvoice"]');
    if (holder) CUSTOMS.ttsvoice(holder);
  };
  /* PWA install capture */
  window.addEventListener('beforeinstallprompt', e => { e.preventDefault(); RAGO.deferredInstall = e; });
  /* boot core, then finish loading stateful bits */
  RAGO.bootCore().then(async () => {
    await loadDownloads();
    syncAdblockToServer().catch(() => {});
    if (!RAGO.consentOK()) setTimeout(showWelcome, 800);
  }).catch(e => console.error('RAGO boot failed', e));
}
bootFeatures();
