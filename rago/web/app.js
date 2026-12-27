/* ══════════════════════════════════════════════════════════════
   RAGO Browser v1.0.0 — app.js (core)
   Store · IndexedDB · Tabs · Proxy navigation · Home · Panels
   ══════════════════════════════════════════════════════════════ */
'use strict';
const RAGO = window.RAGO = { v: '1.0.0', renderers: {}, features: {} };
const $ = (s, r = document) => r.querySelector(s);
const $$ = (s, r = document) => [...r.querySelectorAll(s)];
RAGO.$ = $; RAGO.$$ = $$;
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const uid = () => Math.random().toString(36).slice(2, 9);
const debounce = (fn, ms = 180) => { let t; return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); }; };
function toast(msg, ms = 2600) {
  const box = $('#toasts'); const t = document.createElement('div');
  t.className = 'toast'; t.textContent = msg; box.appendChild(t);
  setTimeout(() => { t.classList.add('out'); setTimeout(() => t.remove(), 320); }, ms);
}
RAGO.toast = toast; RAGO.esc = esc; RAGO.uid = uid;
const hostOf = u => { try { return new URL(u).hostname; } catch { return ''; } };
const fmtBytes = b => { if (!b && b !== 0) return '—'; const u = ['B', 'KB', 'MB', 'GB']; let i = 0; while (b >= 1024 && i < 3) { b /= 1024; i++; } return b.toFixed(b >= 10 || i === 0 ? 0 : 1) + ' ' + u[i]; };
const ago = ts => { const s = (Date.now() - ts) / 1000; if (s < 60) return 'just now'; if (s < 3600) return Math.floor(s / 60) + 'm ago'; if (s < 86400) return Math.floor(s / 3600) + 'h ago'; return Math.floor(s / 86400) + 'd ago'; };
RAGO.hostOf = hostOf; RAGO.fmtBytes = fmtBytes; RAGO.ago = ago;
RAGO.favicon = url => { const h = hostOf(url); return h ? `https://www.google.com/s2/favicons?domain=${encodeURIComponent(h)}&sz=64` : ''; };

/* ── Settings store ─────────────────────────────────────────── */
const DEFAULTS = {
  engine: 'google', customEngine: 'https://duckduckgo.com/?q=%s', suggestions: true,
  ua: 'mobile', homepage: '', startup: 'home',
  theme: 'auto', accent: 'violet', density: 'cozy', animations: true,
  adblock: true, adblockCosmetic: true, blockPopups: true, blockImages: false, blockThirdPartyCookies: false,
  jsDefault: true, openLinksIn: 'same', confirmCloseTabs: false, restoreTabs: true,
  secretTabs: true, pinTabs: true, tabLayout: 'grid',
  gestures: true, pullRefresh: true, swipeTabs: true, volumeScroll: false,
  shortcuts: true, toolbarBottom: false, showBottomBar: true, bottomBarButtons: 'home,tabs,search,downloads,settings',
  fullscreenUI: false, fontSize: 16, minFont: 0, forceSerif: false, textScale: 100,
  dataSaver: false, readerDefault: false, readerAuto: false, readerSepia: false,
  translateAuto: false, translateTarget: 'en',
  scriptsEnabled: true, scriptsInSecret: false, gmApis: true,
  privacyDNT: false, clearOnExit: false, safeBrowsing: true, mixedContentBlock: true, autofill: true,
  lockEnabled: false, lockOnLeave: false, biometric: false,
  downloadPromptSniff: true, downloadConcurrent: 3, keepAwake: false,
  mediaPiP: true, mediaAutoplayNext: false, playbackSpeed: 1,
  nightMode: false, nightStart: '20:00', nightEnd: '07:00', nightIntensity: 90,
  dohEnabled: false, dohPreset: 'cloudflare', dohCustom: '', dohIps: '',
  torrentEnabled: true, torrentMaxActive: 3,
  castEnabled: true,
  ocrLang: 'eng', ocrAuto: false,
  qrVibrate: true, qrBeep: false, qrAutoOpen: true,
  ttsVoice: '', ttsRate: 1, ttsPitch: 1,
  newsFeed: 'https://feeds.bbci.com/news/world/rss.xml', newsEnabled: true,
  homeGreeting: true, homeWidgets: true, quickAccess: true,
  palmMode: false, handMode: false,
};
let S = { ...DEFAULTS };
try { S = { ...DEFAULTS, ...(JSON.parse(localStorage.getItem('rago.settings.v1') || '{}')) }; } catch {}
RAGO.S = S; RAGO.DEFAULTS = DEFAULTS;
let saveT;
RAGO.saveSettings = () => { clearTimeout(saveT); saveT = setTimeout(() => { try { localStorage.setItem('rago.settings.v1', JSON.stringify(S)); } catch {} }, 120); };
RAGO.set = (k, v) => { S[k] = v; RAGO.saveSettings(); if (RAGO.features.onSettingChanged) RAGO.features.onSettingChanged(k, v); };

/* ── Per-site settings ──────────────────────────────────────── */
let sites = {};
try { sites = JSON.parse(localStorage.getItem('rago.sites.v1') || '{}'); } catch {}
RAGO.sites = sites;
RAGO.siteFor = host => sites[host] || {};
RAGO.setSite = (host, patch) => { sites[host] = { ...(sites[host] || {}), ...patch }; try { localStorage.setItem('rago.sites.v1', JSON.stringify(sites)); } catch {} };

/* ── IndexedDB (DbBook*-style stores, transactional) ────────── */
const DB = {
  db: null,
  open() {
    return new Promise((res, rej) => {
      const req = indexedDB.open('ragoDB', 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        for (const [store, key] of [['bookmarks', 'id'], ['folders', 'id'], ['history', 'id'], ['passwords', 'id'], ['scripts', 'id'], ['downloads', 'id'], ['closedTabs', 'id']]) {
          if (!db.objectStoreNames.contains(store)) db.createObjectStore(store, { keyPath: key });
        }
      };
      req.onsuccess = () => { DB.db = req.result; res(); };
      req.onerror = () => rej(req.error);
    });
  },
  tx(store, mode = 'readonly') { return DB.db.transaction(store, mode).objectStore(store); },
  all(store) { return new Promise((res, rej) => { const r = DB.tx(store).getAll(); r.onsuccess = () => res(r.result || []); r.onerror = () => rej(r.error); }); },
  put(store, val) { return new Promise((res, rej) => { const r = DB.tx(store, 'readwrite').put(val); r.onsuccess = () => res(val); r.onerror = () => rej(r.error); }); },
  del(store, key) { return new Promise((res, rej) => { const r = DB.tx(store, 'readwrite').delete(key); r.onsuccess = () => res(); r.onerror = () => rej(r.error); }); },
  clear(store) { return new Promise((res, rej) => { const r = DB.tx(store, 'readwrite').clear(); r.onsuccess = () => res(); r.onerror = () => rej(r.error); }); },
};
RAGO.DB = DB;

/* ── Consent (Soul-style first-run) ─────────────────────────── */
RAGO.consentOK = () => localStorage.getItem('rago.consent.v1') === '1';

/* ── Theme engine ───────────────────────────────────────────── */
function applyTheme() {
  const pref = S.theme;
  const sysDark = matchMedia('(prefers-color-scheme: dark)').matches;
  const nightNow = (() => { if (!S.nightMode) return false; const [h1, m1] = S.nightStart.split(':').map(Number), [h2, m2] = S.nightEnd.split(':').map(Number); const now = new Date(); const cur = now.getHours() * 60 + now.getMinutes(); const a = h1 * 60 + m1, b = h2 * 60 + m2; return a <= b ? (cur >= a && cur < b) : (cur >= a || cur < b); })();
  let t = pref === 'auto' ? (sysDark ? 'dark' : 'light') : pref;
  if (nightNow) t = 'black';
  document.documentElement.dataset.theme = t;
  document.querySelector('meta[name=theme-color]').content = t === 'light' ? '#f4f6fb' : '#0b0f19';
  document.body.classList.toggle('toolbar-bottom', !!S.toolbarBottom);
  document.body.classList.toggle('font-lg', S.fontSize > 17);
  document.body.classList.toggle('hand-mode', !!S.handMode);
  document.documentElement.style.fontSize = Math.round(16 * (S.textScale / 100)) + 'px';
  // night filter on browsing frames
  const f = nightNow || S.nightMode ? `invert(1) hue-rotate(180deg) brightness(${S.nightIntensity}%)` : '';
  $$('#frameHost iframe').forEach(fr => fr.style.filter = f);
  dynStyle(`body.reduce-motion *,body.reduce-motion *::before,body.reduce-motion *::after{transition:none!important;animation:none!important}`);
  document.body.classList.toggle('reduce-motion', !S.animations);
  if (S.keepAwake && navigator.wakeLock) navigator.wakeLock.request('screen').catch(() => {});
}
function dynStyle(css) { let el = $('#ragoDynStyle'); if (!el) { el = document.createElement('style'); el.id = 'ragoDynStyle'; document.head.appendChild(el); } el.textContent = css; }
RAGO.applyTheme = applyTheme;

/* ── Search engines & input classification ──────────────────── */
const ENGINES = {
  google: 'https://www.google.com/search?q=%s', bing: 'https://www.bing.com/search?q=%s',
  duckduckgo: 'https://duckduckgo.com/?q=%s', yandex: 'https://yandex.com/search/?text=%s',
  baidu: 'https://www.baidu.com/s?wd=%s', mojeek: 'https://www.mojeek.com/search?q=%s',
};
RAGO.ENGINES = ENGINES;
function searchUrl(q) { const t = S.engine === 'custom' ? S.customEngine : (ENGINES[S.engine] || ENGINES.google); return t.replace('%s', encodeURIComponent(q)); }
function classify(raw) {
  const text = (raw || '').trim(); if (!text) return null;
  if (/^about:(home|blank)$/i.test(text)) return { type: 'special', url: text };
  if (/^(https?:\/\/|magnet:)/i.test(text)) return { type: /magnet:/i.test(text) ? 'magnet' : 'url', url: text };
  const noSpace = !/\s/.test(text);
  const looksUrl = noSpace && (/^[\w-]+(\.[\w-]+)+([/?#].*)?$/.test(text) || /^(localhost|127\.\d+\.\d+\.\d+)(:\d+)?([/?#].*)?$/.test(text) || /^[\w-]+:\d+([/?#].*)?$/.test(text));
  if (looksUrl) return { type: 'url', url: 'https://' + text };
  return { type: 'search', url: searchUrl(text), query: text };
}
RAGO.classify = classify; RAGO.searchUrl = searchUrl;

/* ── Proxy URL builder (per-site settings applied) ──────────── */
function proxyUrlFor(abs) {
  const st = RAGO.siteFor(hostOf(abs));
  const q = new URLSearchParams({ url: abs });
  q.set('ua', st.ua || S.ua || 'mobile');
  if (st.js === false || (st.js === undefined && !S.jsDefault)) q.set('js', '0');
  if (S.blockPopups || st.popups === false) q.set('popups', '0');
  if (S.adblock) q.set('adblock', '1');
  if (S.blockImages) q.set('images', '0');
  if (S.privacyDNT) q.set('dnt', '1');
  return '/api/proxy?' + q.toString();
}
RAGO.proxyUrlFor = proxyUrlFor;

/* ═══ Tabs ════════════════════════════════════════════════════ */
let tabSeq = 0;
const Tabs = { list: [], activeId: null, closed: [] };
RAGO.Tabs = Tabs;
function makeTab(url, opts = {}) {
  const tab = {
    id: 't' + (++tabSeq) + uid().slice(0, 3), url: url || '', title: 'New tab',
    host: '', secret: !!opts.secret, pinned: !!opts.pinned,
    iframe: null, loaded: false, error: false, media: [], sniffCount: 0,
  };
  Tabs.list.push(tab); return tab;
}
const activeTab = () => Tabs.list.find(t => t.id === Tabs.activeId) || Tabs.list[0];
RAGO.activeTab = activeTab;

function showScreen(name) {
  $$('.screen').forEach(s => s.classList.toggle('active', s.id === 'screen-' + name));
  $$('#rail .railBtn').forEach(b => b.classList.toggle('active', b.dataset.nav === name));
  $$('#bottomNav button').forEach(b => b.classList.toggle('active', b.dataset.nav === name));
  if (name === 'home') { renderHomeBits(); }
  RAGO.currentScreen = name;
}
RAGO.showScreen = showScreen;

function loadTab(tab, absUrl) {
  tab.url = absUrl; tab.host = hostOf(absUrl); tab.loaded = false; tab.error = false; tab.media = [];
  tab.title = tab.host || 'Loading…';
  showScreen('browser');
  $('#frameFallback').hidden = true;
  const host = $('#frameHost');
  // remove other tab frames (keep DOM small; reload on switch is acceptable & honest)
  [...host.children].forEach(c => c.remove());
  const fr = document.createElement('iframe');
  fr.title = 'RAGO browsing frame';
  fr.setAttribute('sandbox', 'allow-scripts allow-same-origin allow-forms allow-downloads allow-modals' + ((S.blockPopups && !(RAGO.siteFor(tab.host).popups)) ? '' : ' allow-popups'));
  fr.setAttribute('allow', 'camera; microphone; geolocation; fullscreen; picture-in-picture');
  fr.addEventListener('load', () => onFrameLoad(tab, fr));
  fr.addEventListener('error', () => { tab.error = true; showFallback(tab); });
  fr.src = proxyUrlFor(absUrl);
  host.appendChild(fr);
  tab.iframe = fr;
  syncToolbar(tab);
  setLoading(true);
  persistTabs();
}
function onFrameLoad(tab, fr) {
  tab.loaded = true; setLoading(false);
  let docTitle = '', isError = false;
  try {
    const doc = fr.contentDocument;
    docTitle = doc?.title || '';
    const bodyText = (doc?.body?.textContent || '').slice(0, 200);
    if (/^\s*\{\s*"error"/.test(bodyText)) isError = true;
  } catch {}
  if (isError) { tab.error = true; showFallback(tab); syncToolbar(tab); return; }
  if (docTitle) tab.title = docTitle;
  if (!tab.title || tab.title === tab.host) tab.title = guessTitle(tab);
  syncToolbar(tab);
  recordHistory(tab);
  if (RAGO.features.onFrameLoaded) RAGO.features.onFrameLoaded(tab, fr);
  persistTabs();
}
function guessTitle(tab) {
  try { const u = new URL(tab.url); const p = u.pathname.replace(/\//g, ' ').trim(); return p ? (tab.host + ' — ' + p.slice(0, 40)) : tab.host; } catch { return tab.url; }
}
function showFallback(tab) {
  $('#frameFallback').hidden = false;
  $('#fbText').textContent = `RAGO's proxy couldn't render ${tab.host || 'this page'}. Try again, open it directly in a new tab, or head home.`;
  $('#fbRetry').onclick = () => loadTab(tab, tab.url);
  $('#fbDirect').onclick = () => window.open(tab.url, '_blank', 'noopener');
  $('#fbHome').onclick = () => goHome();
}
function setLoading(on) { $('#loadBar').classList.toggle('on', !!on); if (!on) setTimeout(() => $('#loadBar').classList.remove('on'), 350); }

function syncToolbar(tab) {
  tab = tab || activeTab(); if (!tab) return;
  const isHome = RAGO.currentScreen === 'home' || /^about:(home|blank)$/i.test(tab.url || '');
  $('#omni').value = isHome ? '' : tab.url;
  $('#omni').placeholder = tab.secret ? 'Secret tab — search privately' : 'Search or type a URL';
  $('#starBtn').textContent = tab.bookmarked ? '★' : '☆';
  $('#starBtn').style.color = tab.bookmarked ? 'var(--warn)' : '';
  $('#tabsCount').textContent = Tabs.list.length;
  $('#tabBadge').textContent = Tabs.list.length;
  const showSite = !!tab.url && !isHome;
  $('#siteBar').hidden = !showSite;
  if (showSite) {
    $('#siteHost').textContent = tab.host;
    const st = RAGO.siteFor(tab.host);
    const badge = $('#siteBadge');
    if (tab.secret) { badge.className = 'chip chipSecret'; badge.textContent = '🕶 SECRET'; }
    else if (S.adblock) { badge.className = 'chip chipAccent'; badge.textContent = 'ADBLOCK ON'; }
    else { badge.className = 'chip'; badge.textContent = 'ADBLOCK OFF'; }
    $('#sniffCount').textContent = tab.sniffCount || 0;
    $('#lockIcon').textContent = /^https:/i.test(tab.url) ? '🔒' : '⚠';
  }
  $('#secretBanner').hidden = !tab.secret;
  try {
    const canBack = tab.iframe?.contentWindow?.history?.length > 1;
    $('#backBtn').disabled = !canBack; $('#fwdBtn').disabled = !canBack;
  } catch { $('#backBtn').disabled = false; $('#fwdBtn').disabled = false; }
  $('#reloadBtn').style.color = tab.loaded ? '' : 'var(--acc2)';
}
RAGO.syncToolbar = syncToolbar;

async function markBookmarked() {
  const tab = activeTab(); if (!tab?.url) return;
  const all = await DB.all('bookmarks').catch(() => []);
  tab.bookmarked = all.some(b => b.url === tab.url);
  syncToolbar(tab);
}

function goHome() {
  const tab = activeTab();
  syncToolbar(tab);
  showScreen('home');
  $('#omni').value = tab?.secret ? '' : (S.homepage || '');
  if (S.homepage && tab) { /* homepage shown in frame only on new-tab creation */ }
}
RAGO.goHome = goHome;

function openUrl(raw, opts = {}) {
  const c = classify(raw); if (!c) return;
  if (c.type === 'special') return goHome();
  if (c.type === 'magnet') { openPanel('panelTorrent'); const inp = $('#magnetInput'); if (inp) inp.value = c.url; if (RAGO.features.addMagnet) RAGO.features.addMagnet(c.url); return; }
  let tab;
  if (opts.newTab || !activeTab() || (S.openLinksIn === 'new' && opts.fromLink)) tab = makeTab('', opts.tab || {});
  else tab = activeTab();
  if (opts.tab) Object.assign(tab, opts.tab);
  Tabs.activeId = tab.id;
  loadTab(tab, c.url);
  if (RAGO.features.refreshTabPanels) RAGO.features.refreshTabPanels();
  markBookmarked();
  return tab;
}
RAGO.openUrl = openUrl;

function newTab(opts = {}) {
  const tab = makeTab(S.homepage || '', opts);
  Tabs.activeId = tab.id;
  if (S.homepage && !opts.secret) { loadTab(tab, S.homepage); }
  else { // blank "about:home" tab — clear frame
    [...$('#frameHost').children].forEach(c => c.remove()); tab.iframe = null; tab.url = '';
    showScreen('home'); syncToolbar(tab);
  }
  $('#tabsCount').textContent = Tabs.list.length; $('#tabBadge').textContent = Tabs.list.length;
  persistTabs();
  return tab;
}
RAGO.newTab = newTab;

function closeTab(id) {
  const i = Tabs.list.findIndex(t => t.id === id); if (i < 0) return;
  const [tab] = Tabs.list.splice(i, 1);
  Tabs.closed.push({ url: tab.url, title: tab.title, secret: tab.secret, ts: Date.now() });
  if (Tabs.closed.length > 20) Tabs.closed.shift();
  if (tab.iframe) tab.iframe.remove();
  if (Tabs.activeId === id) {
    const next = Tabs.list[Math.min(i, Tabs.list.length - 1)];
    if (next) activateTab(next.id); else { Tabs.activeId = null; newTab(); }
  }
  $('#tabsCount').textContent = Tabs.list.length; $('#tabBadge').textContent = Tabs.list.length;
  persistTabs();
}
RAGO.closeTab = closeTab;

function activateTab(id) {
  const tab = Tabs.list.find(t => t.id === id); if (!tab) return;
  Tabs.activeId = id;
  const frameAlive = tab.iframe && document.contains(tab.iframe);
  if (tab.url && !frameAlive) loadTab(tab, tab.url);
  else if (frameAlive) { showScreen('browser'); }
  else showScreen('home');
  syncToolbar(tab); markBookmarked();
  applyTheme();
}
RAGO.activateTab = activateTab;

function persistTabs() {
  if (!S.restoreTabs) return;
  try {
    localStorage.setItem('rago.tabs.v1', JSON.stringify({
      activeId: Tabs.activeId,
      list: Tabs.list.filter(t => !t.secret).map(t => ({ url: t.url, title: t.title, pinned: t.pinned })),
    }));
  } catch {}
}
RAGO.persistTabs = persistTabs;

/* ── History ────────────────────────────────────────────────── */
let lastHist = { url: '', ts: 0 };
async function recordHistory(tab) {
  if (tab.secret || !tab.url || /^about:/i.test(tab.url)) return;
  const now = Date.now();
  if (tab.url === lastHist.url && now - lastHist.ts < 8000) return;
  lastHist = { url: tab.url, ts: now };
  await DB.put('history', { id: uid() + now, url: tab.url, title: tab.title, host: tab.host, ts: now }).catch(() => {});
  if (RAGO.renderers.history) RAGO.renderers.history();
}
RAGO.recordHistory = recordHistory;

/* ═══ Home ════════════════════════════════════════════════════ */
const QUICK_DEFAULTS = [
  ['Wikipedia', 'https://www.wikipedia.org'], ['MDN Web Docs', 'https://developer.mozilla.org'],
  ['GitHub', 'https://github.com'], ['Internet Archive', 'https://archive.org'],
  ['BBC News', 'https://www.bbc.com/news'], ['Example', 'https://example.com'],
  ['DuckDuckGo', 'https://duckduckgo.com'], ['Wikimedia Commons', 'https://commons.wikimedia.org'],
];
function getQuick() {
  try { const q = JSON.parse(localStorage.getItem('rago.quick.v1') || 'null'); if (Array.isArray(q) && q.length) return q; } catch {}
  return QUICK_DEFAULTS.map(([n, u]) => ({ name: n, url: u }));
}
RAGO.getQuick = getQuick;
function setQuick(q) { try { localStorage.setItem('rago.quick.v1', JSON.stringify(q)); } catch {} }

async function renderHomeBits() {
  if (!S.homeGreeting) $('#helloText').textContent = 'RAGO';
  else {
    const h = new Date().getHours();
    $('#helloText').textContent = h < 5 ? 'Still up?' : h < 12 ? 'Good morning' : h < 18 ? 'Good afternoon' : 'Good evening';
  }
  // hero chips
  const chips = [['Trending', 'trending news today'], ['Videos', 'watch videos'], ['How-to', 'how to guides'], ['Images', 'beautiful wallpapers'], ['Music', 'new music releases']];
  $('#heroChips').innerHTML = chips.map(([l, q]) => `<button class="chip" data-chip="${esc(q)}">${esc(l)}</button>`).join('');
  $$('#heroChips .chip').forEach(b => b.onclick = () => openUrl(b.dataset.chip, { newTab: true }));
  renderQuick(); renderWidgets(); renderContinue();
  if (S.newsEnabled) renderNews();
  else $('#newsGrid').innerHTML = '<div class="emptyNote">News is off — enable it in Settings → Home.</div>';
}
function renderQuick() {
  const grid = $('#quickGrid'); if (!grid) return;
  const q = getQuick();
  grid.innerHTML = q.map((it, i) => `
    <button class="quickTile" data-q="${i}" title="${esc(it.name)}">
      <span class="qtIcon" style="background:${tileHue(it.url)}">${RAGO.favicon(it.url) ? `<img src="${esc(RAGO.favicon(it.url))}" alt="" onerror="this.remove()">` : ''}<span aria-hidden="true">${esc((it.name || '?')[0])}</span></span>
      <small>${esc(it.name)}</small><span class="qtDel" data-del="${i}" title="Remove">✕</span>
    </button>`).join('') + `
    <button class="quickTile" id="quickAddTile"><span class="qtIcon" style="background:var(--card2);color:var(--mut)">＋</span><small>Add</small></button>`;
  $$('.quickTile[data-q]', grid).forEach(el => el.onclick = e => {
    const del = e.target.closest('[data-del]');
    const i = +el.dataset.q;
    if (del) { e.stopPropagation(); const qq = getQuick(); qq.splice(i, 1); setQuick(qq); renderQuick(); toast('Removed from quick access'); return; }
    openUrl(getQuick()[i].url, { newTab: true });
  });
  const add = $('#quickAddTile', grid);
  if (add) add.onclick = () => {
    const tab = activeTab();
    const url = prompt('URL to add:', tab?.url && !/^about:/.test(tab.url) ? tab.url : 'https://');
    if (!url) return;
    const name = prompt('Name:', hostOf(url.startsWith('http') ? url : 'https://' + url) || 'Site') || 'Site';
    const qq = getQuick(); qq.push({ name, url: url.startsWith('http') ? url : 'https://' + url }); setQuick(qq); renderQuick();
  };
}
function tileHue(url) {
  let h = 0; const s = hostOf(url); for (const c of s) h = (h * 31 + c.charCodeAt(0)) % 360;
  return `linear-gradient(135deg,hsl(${h} 65% 45%),hsl(${(h + 50) % 360} 70% 38%))`;
}
async function renderWidgets() {
  const show = S.homeWidgets !== false;
  $$('.widgetRow .widget').forEach(w => w.style.display = show ? '' : 'none');
  $('.homeSection .secHint') && null;
  const books = (await DB.all('bookmarks').catch(() => [])).slice(0, 8);
  $$('[data-wbook]').forEach(ul => {
    ul.innerHTML = books.length ? books.map(b => `<li><button data-wurl="${esc(b.url)}"><img src="${esc(RAGO.favicon(b.url))}" alt="" onerror="this.remove()"><span>${esc(b.name || b.title || hostOf(b.url))}</span></button></li>`).join('') : '<li><small>No bookmarks yet — tap ☆ on any page.</small></li>';
    $$('button[data-wurl]', ul).forEach(b => b.onclick = () => openUrl(b.dataset.wurl, { newTab: true }));
  });
  $$('[data-wsearch]').forEach(inp => inp.onkeydown = e => { if (e.key === 'Enter' && inp.value.trim()) openUrl(inp.value, { newTab: true }); });
}
async function renderContinue() {
  const row = $('#continueRow'); if (!row) return;
  const hist = (await DB.all('history').catch(() => [])).sort((a, b) => b.ts - a.ts).slice(0, 10);
  row.innerHTML = hist.length ? hist.map(h => `
    <button class="contCard" data-url="${esc(h.url)}">
      <span class="ccHost"><img src="${esc(RAGO.favicon(h.url))}" alt="" onerror="this.remove()"> ${esc(h.host || hostOf(h.url))}</span>
      <p>${esc(h.title || h.url)}</p><small>${ago(h.ts)}</small>
    </button>`).join('') : '<div class="emptyNote">Pages you visit will appear here.</div>';
  $$('.contCard', row).forEach(c => c.onclick = () => openUrl(c.dataset.url, { newTab: true }));
}
let newsLoading = false;
async function renderNews() {
  const grid = $('#newsGrid'); if (!grid || newsLoading) return; newsLoading = true;
  try {
    const r = await fetch('/api/rss?url=' + encodeURIComponent(S.newsFeed));
    const j = await r.json();
    grid.innerHTML = (j.items || []).slice(0, 9).map(n => `
      <button class="newsCard" data-url="${esc(n.link)}"><b>${esc(n.title)}</b><p>${esc(n.desc)}</p><small>${esc(n.date || '')}</small></button>`).join('')
      || '<div class="emptyNote">No stories right now — hit Refresh.</div>';
    $$('.newsCard', grid).forEach(c => c.onclick = () => openUrl(c.dataset.url, { newTab: true }));
  } catch { grid.innerHTML = '<div class="emptyNote">Could not load the news feed (Settings → Home → News feed URL).</div>'; }
  newsLoading = false;
}
RAGO.renderNews = renderNews; RAGO.renderHomeBits = renderHomeBits;

/* ═══ Panels (generic shell) ══════════════════════════════════ */
let openPanelId = null;
function openPanel(id) {
  closePanels(true);
  openPanelId = id;
  const p = $('#' + id); if (!p) return;
  p.hidden = false; $('#sheetScrim').hidden = false;
  $$('.railBtn').forEach(b => b.classList.toggle('active', b.dataset.nav === id.replace('panel', '').toLowerCase()));
  if (RAGO.renderers[id]) RAGO.renderers[id]();
  // focus first input for speed
  setTimeout(() => p.querySelector('input,textarea')?.focus({ preventScroll: true }), 360);
}
function closePanels(keepScrim) {
  $$('.panel').forEach(p => p.hidden = true);
  if (!keepScrim) $('#sheetScrim').hidden = true;
  openPanelId = null;
  $$('#rail .railBtn').forEach(b => b.classList.toggle('active', b.dataset.nav === RAGO.currentScreen));
}
RAGO.openPanel = openPanel; RAGO.closePanels = closePanels;
RAGO.openPanelId = () => openPanelId;

/* ── Tabs panel ─────────────────────────────────────────────── */
RAGO.renderers.panelTabs = function () {
  const filter = $('#tabGroupFilter').value;
  const grid = $('#tabGrid');
  const list = Tabs.list.filter(t => !filter || (filter === 'secret' ? t.secret : filter === 'pinned' ? t.pinned : !t.secret));
  $('#panelTabsMeta').textContent = `${Tabs.list.length} tab${Tabs.list.length === 1 ? '' : 's'}` + (Tabs.list.some(t => t.secret) ? ` · ${Tabs.list.filter(t => t.secret).length} secret` : '');
  grid.innerHTML = list.map(t => `
    <div class="tabCard ${t.id === Tabs.activeId ? 'active' : ''} ${t.secret ? 'secret' : ''}" data-tab="${t.id}" role="button" tabindex="0" aria-label="Tab ${esc(t.title)}">
      <button class="tcClose" data-close="${t.id}" title="Close tab">✕</button>
      <div class="tcTop"><span class="tcFav">${t.iframe && t.loaded ? `<img src="${esc(RAGO.favicon(t.url))}" alt="" onerror="this.remove()">` : (t.secret ? '🕶' : '🌐')}</span>
      ${t.secret ? '<span class="pillTag pillSecret">SECRET</span>' : ''}${t.pinned ? '<span class="pillTag">PINNED</span>' : ''}</div>
      <b>${esc(t.title || 'New tab')}</b><small>${esc(t.host || 'Home')}</small>
    </div>`).join('') || '<div class="emptyNote">No tabs match.</div>';
  $$('.tabCard', grid).forEach(c => {
    c.onclick = e => { if (e.target.closest('[data-close]')) return; activateTab(c.dataset.tab); closePanels(); };
    c.onkeydown = e => { if (e.key === 'Enter') c.onclick(e); };
  });
  $$('[data-close]', grid).forEach(b => b.onclick = e => { e.stopPropagation(); closeTab(b.dataset.close); RAGO.renderers.panelTabs(); });
};
RAGO.refreshTabPanels = () => { if (openPanelId === 'panelTabs') RAGO.renderers.panelTabs(); };

/* ── Bookmarks panel ────────────────────────────────────────── */
RAGO.renderers.panelBookmarks = async function () {
  const q = ($('#bookmarkSearch').value || '').toLowerCase();
  const folders = (await DB.all('folders').catch(() => [])).sort((a, b) => a.name.localeCompare(b.name));
  let books = (await DB.all('bookmarks').catch(() => [])).sort((a, b) => (a.name || '').localeCompare(b.name || ''));
  if (q) books = books.filter(b => (b.name || '').toLowerCase().includes(q) || b.url.toLowerCase().includes(q));
  const row = b => `
    <div class="listRow" data-open="${esc(b.url)}" role="button" tabindex="0">
      <span class="lrIcon"><img src="${esc(RAGO.favicon(b.url))}" alt="" onerror="this.parentNode.textContent='🔖'"></span>
      <span class="lrMain"><b>${esc(b.name || b.title || hostOf(b.url))}</b><small>${esc(b.url)}</small></span>
      <button class="lrAct" data-delbook="${b.id}" title="Delete bookmark">✕</button>
    </div>`;
  let html = folders.map(f => `
    <div class="treeFolder"><button data-folder="${f.id}">📁 ${esc(f.name)} <small>(${books.filter(b => b.folderId === f.id).length})</small></button>
    <div class="treeKids">${books.filter(b => b.folderId === f.id).map(row).join('') || '<div class="emptyNote">Empty folder</div>'}</div></div>`).join('');
  const root = books.filter(b => !b.folderId);
  if (root.length || !folders.length) html += `<div class="treeFolder"><button>⭐ Favorites</button><div class="treeKids">${root.map(row).join('') || '<div class="emptyNote">No bookmarks yet. Tap ☆ while browsing.</div>'}</div></div>`;
  $('#bookmarkTree').innerHTML = html;
  const tree = $('#bookmarkTree');
  $$('[data-open]', tree).forEach(el => { const go = () => { closePanels(); openUrl(el.dataset.open, { newTab: false }); }; el.onclick = e => { if (e.target.closest('[data-delbook]')) return; go(); }; el.onkeydown = e => { if (e.key === 'Enter') go(); }; });
  $$('[data-delbook]', tree).forEach(b => b.onclick = async e => { e.stopPropagation(); await DB.del('bookmarks', b.dataset.delbook); RAGO.renderers.panelBookmarks(); toast('Bookmark deleted'); });
};

/* ── History panel ──────────────────────────────────────────── */
RAGO.renderers.panelHistory = async function () {
  const q = ($('#historySearch').value || '').toLowerCase();
  let hist = (await DB.all('history').catch(() => [])).sort((a, b) => b.ts - a.ts);
  if (q) hist = hist.filter(h => (h.title || '').toLowerCase().includes(q) || h.url.toLowerCase().includes(q));
  $('#historyMeta').textContent = hist.length ? `${hist.length} pages` : '';
  $('#historyList').innerHTML = hist.slice(0, 200).map(h => `
    <div class="listRow" data-open="${esc(h.url)}" role="button" tabindex="0">
      <span class="lrIcon"><img src="${esc(RAGO.favicon(h.url))}" alt="" onerror="this.parentNode.textContent='🕘'"></span>
      <span class="lrMain"><b>${esc(h.title || h.host || h.url)}</b><small>${esc(h.url)} · ${ago(h.ts)}</small></span>
      <button class="lrAct" data-delhist="${h.id}" title="Remove">✕</button>
    </div>`).join('') || '<div class="emptyNote">Nothing here yet — history from secret tabs is never saved.</div>';
  const box = $('#historyList');
  $$('[data-open]', box).forEach(el => { const go = () => { closePanels(); openUrl(el.dataset.open); }; el.onclick = e => { if (e.target.closest('[data-delhist]')) return; go(); }; el.onkeydown = e => { if (e.key === 'Enter') go(); }; });
  $$('[data-delhist]', box).forEach(b => b.onclick = async e => { e.stopPropagation(); await DB.del('history', b.dataset.delhist); RAGO.renderers.panelHistory(); });
};

/* ═══ Omnibox & suggestions ═══════════════════════════════════ */
let sgIndex = -1, sgItems = [];
function renderSuggest(box, items) {
  if (!items.length) { box.hidden = true; return; }
  box.hidden = false; sgItems = items; sgIndex = -1;
  box.innerHTML = items.map((it, i) => `<button data-i="${i}"><span class="sgIcon">${it.icon}</span><span class="sgText"><b>${esc(it.title)}</b><small>${esc(it.sub)}</small></span></button>`).join('');
  $$('button', box).forEach(b => b.onclick = () => { const it = items[+b.dataset.i]; hideSuggest(box); openUrl(it.url, { newTab: true }); });
}
function hideSuggest(box) { box.hidden = true; sgIndex = -1; }
const fetchSuggest = debounce(async (inputEl, box) => {
  const raw = inputEl.value.trim();
  if (!raw || !S.suggestions) return hideSuggest(box);
  const c = classify(raw);
  const items = [];
  if (c && c.type === 'url') items.push({ icon: '🌐', title: raw, sub: 'Open URL', url: c.url });
  // local history/bookmarks
  try {
    const [hist, books] = await Promise.all([DB.all('history').catch(() => []), DB.all('bookmarks').catch(() => [])]);
    const q = raw.toLowerCase();
    hist.filter(h => h.url.toLowerCase().includes(q) || (h.title || '').toLowerCase().includes(q)).slice(0, 3)
      .forEach(h => items.push({ icon: '🕘', title: h.title || h.url, sub: h.url, url: h.url }));
    books.filter(b => b.url.toLowerCase().includes(q)).slice(0, 2)
      .forEach(b => items.push({ icon: '🔖', title: b.name || b.url, sub: b.url, url: b.url }));
  } catch {}
  // DDG autocomplete through proxy fetch
  try {
    const r = await fetch('/api/fetch?url=' + encodeURIComponent('https://duckduckgo.com/ac/?q=' + encodeURIComponent(raw) + '&type=list'));
    const j = await r.json();
    const arr = Array.isArray(j) ? (j[1] || []) : [];
    arr.slice(0, 5).forEach(t => items.push({ icon: '⌕', title: t, sub: 'Search', url: searchUrl(t) }));
  } catch {}
  if (document.activeElement === inputEl) renderSuggest(box, items.slice(0, 8));
}, 220);
RAGO.fetchSuggest = fetchSuggest;

/* ═══ Boot (part 1 — wired further in features.js) ═══════════ */
async function bootCore() {
  await DB.open().catch(e => console.error('DB open failed', e));
  // seed first-run bookmarks
  const existing = await DB.all('bookmarks').catch(() => []);
  if (!existing.length && !localStorage.getItem('rago.seeded.v1')) {
    for (const [name, url] of [['Wikipedia', 'https://www.wikipedia.org'], ['MDN Web Docs', 'https://developer.mozilla.org'], ['Internet Archive', 'https://archive.org'], ['Example Domain', 'https://example.com']]) {
      await DB.put('bookmarks', { id: uid(), name, url, folderId: '', ts: Date.now() }).catch(() => {});
    }
    localStorage.setItem('rago.seeded.v1', '1');
  }
  applyTheme();
  matchMedia('(prefers-color-scheme: dark)').addEventListener?.('change', () => { if (S.theme === 'auto') applyTheme(); });
  // restore tabs
  let restored = false;
  if (S.restoreTabs) {
    try {
      const saved = JSON.parse(localStorage.getItem('rago.tabs.v1') || 'null');
      if (saved?.list?.length) {
        for (const t of saved.list) { const tab = makeTab(t.url, { pinned: t.pinned }); tab.title = t.title || tab.host; }
        Tabs.activeId = (Tabs.list.find(t => t.url === saved.activeId?.url) || Tabs.list[0])?.id;
        restored = Tabs.list.length > 0;
      }
    } catch {}
  }
  if (!Tabs.list.length) makeTab('', {});
  if (!Tabs.activeId) Tabs.activeId = Tabs.list[0].id;
  const at = activeTab();
  if (restored && at?.url && S.startup !== 'home') loadTab(at, at.url);
  else showScreen('home');
  $('#tabsCount').textContent = Tabs.list.length; $('#tabBadge').textContent = Tabs.list.length;
  renderHomeBits();
  $('#helloText') && null;
  markBookmarked();
  // reveal app with the splash transition
  setTimeout(() => {
    $('#bootSplash').classList.add('done');
    $('#app').hidden = false;
    setTimeout(() => $('#bootSplash').remove(), 600);
  }, 650);
}
RAGO.bootCore = bootCore;
