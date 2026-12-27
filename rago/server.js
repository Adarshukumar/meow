#!/usr/bin/env node
/**
 * RAGO Browser server (v1.0.0) — zero-dependency Node >= 18.
 * Serves the RAGO web app (web/) and implements the deep-browsing features
 * that need a same-origin helping hand:
 *   GET  /api/health                      -> {ok, version}
 *   GET  /api/proxy?url=..&ua=mobile|desktop&js=0&popups=0&adblock=1
 *                                           streams a page through RAGO:
 *                                           strips framing headers (X-Frame-Options/CSP),
 *                                           rewrites links/assets to stay in-app,
 *                                           optionally removes <script> (per-site JS off),
 *                                           removes known ad hosts (adblock lists),
 *                                           supports Range (media streaming).
 *   GET  /api/fetch?url=..                -> raw text body (sniffing, list downloads)
 *   GET  /api/rss?url=..                  -> parsed RSS/Atom items as JSON
 *   GET  /api/doh?server=..&q=..&type=A   -> DNS-over-HTTPS JSON lookup
 *   POST /api/adblock  {hosts:[...]}      -> set adblock host blocklist (memory)
 *   GET  /api/adblock                     -> current blocklist size
 * SECURITY: personal/demo proxy. Private/loopback/link-local targets are
 * blocked (SSRF guard) unless RAGO_ALLOW_PRIVATE=1. Do not expose publicly
 * without authentication and rate limiting.
 */
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const { URL } = require('node:url');

const VERSION = '1.0.0';
const PORT = Number(process.env.RAGO_PORT || process.env.PORT || 3001);
const HOST = process.env.RAGO_HOST || '0.0.0.0';
const WEB_ROOT = path.join(__dirname, 'web');
const ALLOW_PRIVATE = process.env.RAGO_ALLOW_PRIVATE === '1';

const MIME = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8', '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml', '.png': 'image/png', '.jpg': 'image/jpeg',
  '.ico': 'image/x-icon', '.webmanifest': 'application/manifest+json',
  '.woff2': 'font/woff2', '.txt': 'text/plain; charset=utf-8',
};
const UA = {
  mobile: 'Mozilla/5.0 (Linux; Android 14; SM-S24 Build/PQ3A.190801.002) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36',
  desktop: 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
};
/** Ad hosts (seed list; client can replace/extend via POST /api/adblock). */
let adblockHosts = new Set([
  'doubleclick.net','googlesyndication.com','google-analytics.com','googletagmanager.com',
  'adsbygoogle','amazon-adsystem.com','adnxs.com','rubiconproject.com','pubmatic.com',
  'openx.net','criteo.com','taboola.com','outbrain.com','scorecardresearch.com',
  'facebook.net','connect.facebook.net','analytics.twitter.com','static.ads-twitter.com',
  'ads.yahoo.com','adsafeprotected.com','moatads.com','everesttech.net',
]);

function isPrivateHost(hostname) {
  const h = hostname.toLowerCase();
  if (h === 'localhost' || h === '::1' || h.endsWith('.local')) return true;
  const m = h.match(/^(\d+)\.(\d+)\.(\d+)\.(\d+)$/);
  if (!m) return false;
  const [a, b] = [Number(m[1]), Number(m[2])];
  return a === 10 || a === 127 || a === 0 || (a === 192 && b === 168) ||
    (a === 172 && b >= 16 && b <= 31) || (a === 169 && b === 254) || a >= 224;
}
function targetUrl(raw) {
  let u;
  try { u = new URL(raw); } catch { return null; }
  if (!/^https?:$/.test(u.protocol)) return null;
  if (!ALLOW_PRIVATE && isPrivateHost(u.hostname)) return null;
  return u;
}
function sendJSON(res, code, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(code, { 'content-type': 'application/json; charset=utf-8', 'content-length': Buffer.byteLength(body), 'cache-control': 'no-store' });
  res.end(body);
}
function resolveTo(raw, base) {
  if (!raw || /^(#|javascript:|mailto:|tel:|data:|blob:)/i.test(raw.trim())) return raw;
  try { return new URL(raw, base).href; } catch { return raw; }
}
function proxyLink(abs, opts) {
  const q = new URLSearchParams({ url: abs });
  if (opts.ua) q.set('ua', opts.ua);
  if (opts.jsOff) q.set('js', '0');
  if (opts.popupsOff) q.set('popups', '0');
  if (opts.adblock) q.set('adblock', '1');
  return '/api/proxy?' + q.toString();
}
function hostBlocked(src, base) {
  try {
    const h = new URL(src, base).hostname;
    for (const bad of adblockHosts) if (h === bad || h.endsWith('.' + bad)) return true;
  } catch {}
  return false;
}
/** Rewrite an HTML document so every navigation/asset stays inside RAGO. */
function rewriteHtml(html, base, opts) {
  const rw = (attrVal) => proxyLink(resolveTo(attrVal, base), opts);
  // anchors/forms/fixed attrs
  html = html.replace(/\b(href|src|action|poster|formaction|data-src|data-lazy-src|xlink:href)\s*=\s*(["'])(.*?)\2/gi,
    (m, a, q, v) => {
      if (/^(#|javascript:|mailto:|tel:|data:|blob:)/i.test(v.trim())) return m;
      if (a.toLowerCase() === 'href' && !/<link[\s\S]{0,200}$/i.test(m.slice(0, 0))) { /* noop */ }
      if ((a.toLowerCase() === 'src' || a.toLowerCase() === 'href') && hostBlocked(v, base) && opts.adblock) return `${a}="about:blank" data-rago-blocked="1"`;
      return `${a}=${q}${rw(v)}${q}`;
    });
  // srcset candidates
  html = html.replace(/\bsrcset\s*=\s*(["'])(.*?)\1/gi, (m, q, v) =>
    `srcset=${q}` + v.split(',').map(p => {
      const bits = p.trim().split(/\s+/); if (bits.length < 2) return p;
      bits[0] = rw(bits[0]); return bits.join(' ');
    }).join(', ') + q);
  // popup links stay in the same frame when popup-block is on
  if (opts.popupsOff) html = html.replace(/target\s*=\s*(["'])(_blank|_new)\1/gi, 'data-rago-popup="blocked"');
  // JS off: strip script elements (per-site setting)
  if (opts.jsOff) html = html.replace(/<script[\s\S]*?<\/script\s*>/gi, '<!-- RAGO: scripts disabled for this site -->');
  // adblock: drop ad <script>/<iframe> blocks pointing at blocked hosts
  if (opts.adblock) {
    html = html.replace(/<script[^>]*\bsrc\s*=\s*(["'])(.*?)\1[^>]*>([\s\S]*?)<\/script\s*>/gi,
      (m, q, src) => hostBlocked(src, base) ? '<!-- RAGO adblock -->' : m);
    html = html.replace(/<iframe[^>]*\bsrc\s*=\s*(["'])(.*?)\1[^>]*>[\s\S]*?<\/iframe\s*>/gi,
      (m, q, src) => hostBlocked(src, base) ? '<!-- RAGO adblock -->' : m);
  }
  // RAGO in-page helper: lets the shell read selection/scroll/context events
  // from proxied (same-origin) frames.
  const helper = `<script>window.__RAGO__={v:"${VERSION}"};document.addEventListener('contextmenu',function(e){e.preventDefault();try{window.parent.postMessage({type:'rago-context',href:e.target&&e.target.href||'',src:e.target&&(e.target.src||e.target.currentSrc)||'',x:e.clientX,y:e.clientY},'*')}catch(_){}},{capture:true});document.addEventListener('selectionchange',function(){try{var t=window.getSelection?String(window.getSelection()):'';if(t&&t.trim())window.parent.postMessage({type:'rago-selection',text:t.slice(0,500)},'*')}catch(_){}});<\/script>`;
  html = /<\/head>/i.test(html) ? html.replace(/<\/head>/i, helper + '</head>') : helper + html;
  return html;
}

async function upstreamFetch(u, opts, req) {
  const headers = {
    'user-agent': UA[opts.ua] || UA.mobile,
    'accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8',
    'accept-language': 'en-US,en;q=0.9',
  };
  if (req.headers.range) headers.range = req.headers.range;
  if (opts.referer) headers.referer = opts.referer;
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), 25000);
  try { return await fetch(u, { headers, redirect: 'follow', signal: ctrl.signal }); }
  finally { clearTimeout(timer); }
}

async function handleProxy(req, res, url) {
  const target = targetUrl(url.searchParams.get('url') || '');
  if (!target) return sendJSON(res, 400, { error: 'invalid or blocked target URL' });
  const opts = {
    ua: url.searchParams.get('ua'),
    jsOff: url.searchParams.get('js') === '0',
    popupsOff: url.searchParams.get('popups') === '0',
    adblock: url.searchParams.get('adblock') === '1',
    referer: target.origin + '/',
  };
  let up;
  try { up = await upstreamFetch(target, opts, req); }
  catch (e) { return sendJSON(res, 502, { error: 'upstream fetch failed: ' + e.message }); }
  const ctype = up.headers.get('content-type') || 'application/octet-stream';
  const status = up.status;
  const finalUrl = up.url || target.href;
  if (/text\/html|application\/xhtml/i.test(ctype)) {
    let html;
    try { html = await up.text(); } catch { return sendJSON(res, 502, { error: 'read failed' }); }
    html = rewriteHtml(html, finalUrl, opts);
    res.writeHead(status, {
      'content-type': 'text/html; charset=utf-8',
      'content-length': Buffer.byteLength(html),
      'cache-control': 'no-store',
      // deliberate: allow framing inside RAGO (this is a personal browsing proxy)
      'permissions-policy': 'camera=(self), microphone=(self), geolocation=(self)',
    });
    return res.end(html);
  }
  // binary / media / ranges: stream through untouched
  const headers = { 'content-type': ctype, 'cache-control': 'no-store' };
  for (const h of ['content-length', 'content-range', 'accept-ranges', 'last-modified', 'etag']) {
    const v = up.headers.get(h); if (v) headers[h] = v;
  }
  res.writeHead(status, headers);
  if (up.body) {
    const reader = up.body.getReader();
    const pump = async () => {
      for (;;) { const { done, value } = await reader.read(); if (done) break; if (!res.write(value)) await new Promise(r => res.once('drain', r)); }
      res.end();
    };
    pump().catch(() => res.end());
  } else res.end();
}
async function handleFetch(req, res, url) {
  const target = targetUrl(url.searchParams.get('url') || '');
  if (!target) return sendJSON(res, 400, { error: 'invalid or blocked target URL' });
  try {
    const up = await upstreamFetch(target, { ua: url.searchParams.get('ua') }, req);
    let buf = Buffer.from(await up.arrayBuffer());
    const max = Number(url.searchParams.get('max') || 2_000_000);
    if (buf.length > max) buf = buf.subarray(0, max);
    res.writeHead(up.status, {
      'content-type': up.headers.get('content-type') || 'application/octet-stream',
      'access-control-allow-origin': '*', 'cache-control': 'no-store',
    });
    res.end(buf);
  } catch (e) { sendJSON(res, 502, { error: e.message }); }
}
async function handleRss(req, res, url) {
  const target = targetUrl(url.searchParams.get('url') || '');
  if (!target) return sendJSON(res, 400, { error: 'invalid url' });
  try {
    const up = await upstreamFetch(target, {}, req);
    const xml = await up.text();
    const items = [];
    const blocks = xml.match(/<item[\s\S]*?<\/item>|<entry[\s\S]*?<\/entry>/gi) || [];
    const grab = (b, tag) => {
      const m = b.match(new RegExp(`<${tag}[^>]*>([\\s\\S]*?)</${tag}>`, 'i')) || b.match(new RegExp(`<${tag}[^>]*>([^<]*)`, 'i'));
      return m ? m[1].replace(/^<!\[CDATA\[|\]\]>$/g, '').trim() : '';
    };
    for (const b of blocks.slice(0, 30)) {
      const linkM = b.match(/<link[^>]*href=["']([^"']+)["'][^>]*>/) || b.match(/<link>([^<]+)<\/link>/i);
      items.push({
        title: grab(b, 'title').replace(/<[^>]+>/g, ''),
        link: linkM ? linkM[1] : grab(b, 'link'),
        date: grab(b, 'pubDate') || grab(b, 'updated') || grab(b, 'published'),
        desc: grab(b, 'description').replace(/<[^>]+>/g, '').slice(0, 240),
      });
    }
    sendJSON(res, 200, { items, source: target.href });
  } catch (e) { sendJSON(res, 502, { error: e.message, items: [] }); }
}
async function handleDoh(req, res, url) {
  const server = (url.searchParams.get('server') || 'https://dns.google/resolve').trim();
  const q = (url.searchParams.get('q') || 'example.com').replace(/[^a-zA-Z0-9.\-_]/g, '');
  const type = (url.searchParams.get('type') || 'A').toUpperCase();
  let u;
  try { u = new URL(server); u.searchParams.set('name', q); u.searchParams.set('type', type); }
  catch { return sendJSON(res, 400, { error: 'bad DoH server URL' }); }
  if (!/^https?:$/.test(u.protocol) || (!ALLOW_PRIVATE && isPrivateHost(u.hostname))) return sendJSON(res, 400, { error: 'blocked DoH server' });
  try {
    const r = await fetch(u, { headers: { accept: 'application/dns-json' } });
    const text = await r.text();
    res.writeHead(r.status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
    res.end(text.slice(0, 20000));
  } catch (e) { sendJSON(res, 502, { error: e.message }); }
}
function handleStatic(req, res, url) {
  let pathname = decodeURIComponent(url.pathname);
  if (pathname === '/') pathname = '/index.html';
  const file = path.normalize(path.join(WEB_ROOT, pathname));
  if (!file.startsWith(WEB_ROOT) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) {
    return sendJSON(res, 404, { error: 'not found' });
  }
  const ext = path.extname(file);
  res.writeHead(200, {
    'content-type': MIME[ext] || 'application/octet-stream',
    'cache-control': ext === '.html' ? 'no-store' : 'public, max-age=3600',
  });
  fs.createReadStream(file).pipe(res);
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  try {
    if (url.pathname === '/api/health') return sendJSON(res, 200, { ok: true, app: 'RAGO', version: VERSION, adblockHosts: adblockHosts.size });
    if (url.pathname === '/api/proxy') return handleProxy(req, res, url);
    if (url.pathname === '/api/fetch') return handleFetch(req, res, url);
    if (url.pathname === '/api/rss') return handleRss(req, res, url);
    if (url.pathname === '/api/doh') return handleDoh(req, res, url);
    if (url.pathname === '/api/adblock') {
      if (req.method === 'POST') {
        let body = '';
        req.on('data', c => { body += c; if (body.length > 2_000_000) req.destroy(); });
        req.on('end', () => {
          try {
            const j = JSON.parse(body || '{}');
            if (Array.isArray(j.hosts)) {
              adblockHosts = new Set(j.hosts.map(h => String(h).toLowerCase().trim()).filter(Boolean).slice(0, 50000));
            }
            sendJSON(res, 200, { ok: true, hosts: adblockHosts.size });
          } catch { sendJSON(res, 400, { error: 'bad json' }); }
        });
        return;
      }
      return sendJSON(res, 200, { hosts: adblockHosts.size });
    }
    if (url.pathname.startsWith('/api/')) return sendJSON(res, 404, { error: 'unknown api' });
    return handleStatic(req, res, url);
  } catch (e) {
    console.error(e);
    if (!res.headersSent) sendJSON(res, 500, { error: e.message });
  }
});
server.listen(PORT, HOST, () => console.log(`RAGO v${VERSION} listening on http://${HOST}:${PORT} (web: ${WEB_ROOT})`));
