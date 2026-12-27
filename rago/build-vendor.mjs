import * as esbuild from 'esbuild';
import fs from 'node:fs';
import path from 'node:path';
const emptyShim = 'class EE{constructor(){this._e={}}on(){return this}once(){return this}emit(){return false}removeListener(){return this}addListener(){return this}} export const EventEmitter=EE; export default {};';
await esbuild.build({
  entryPoints: ['vendor-entry-torrent.js'], bundle: true, minify: true,
  outfile: 'web/vendor/webtorrent.min.js', format: 'iife', globalName: 'RAGO_WEBTORRENT',
  platform: 'browser', target: ['es2020'],
  alias: { events: path.resolve('node_modules/events/events.js') },
  define: { global: 'window', 'process.env.NODE_ENV': '"production"' },
  plugins: [{ name:'empty-node', setup(b){
    b.onResolve({filter:/^(fs|path|os|crypto|net|tls|child_process|worker_threads|readline|tty)$/}, a=>({path:a.path, namespace:'empty'}));
    b.onLoad({filter:/.*/, namespace:'empty'}, ()=>({contents: emptyShim, loader:'js'}));
  }}]
}).catch(e=>{console.error('torrent bundle failed:', e.message?.split('\n')[0]); process.exitCode=2;});
for (const [src,out] of [['node_modules/jszip/dist/jszip.min.js','web/vendor/jszip.min.js'],['node_modules/jsqr/dist/jsQR.js','web/vendor/jsQR.min.js']]) {
  if (fs.existsSync(src)) { fs.copyFileSync(src,out); console.log('copied',out,fs.statSync(out).size); }
}
console.log('vendor build done');
