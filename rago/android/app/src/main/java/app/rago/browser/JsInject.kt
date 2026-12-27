package app.rago.browser

/**
 * JavaScript injected into pages — RAGO's equivalents of Soul's libmyutil.js
 * heuristics (sniffing, cleaning) plus reader/translate/autofill helpers.
 * Kept as plain strings (no template literals) so Kotlin interpolation and
 * escaping stay boring and safe. All page→native results go through the
 * `window.rago` bridge (Bridge.kt).
 */
object JsInject {

    /** Hide common ad slots in-DOM (Soul's WebClean role). Idempotent. */
    const val COSMETIC_JS = """
(function(){
  if(document.getElementById('rago-clean'))return;
  var s=document.createElement('style');s.id='rago-clean';
  s.textContent='ins.adsbygoogle,iframe[src*="doubleclick"],iframe[src*="googlesyndication"],[id^="google_ads"],[class*="ad-banner"]{display:none!important}';
  (document.head||document.documentElement).appendChild(s);
})()"""

    /**
     * DOM media scan: videos, audios, media links, images.
     * Result → window.rago.sniffMedia(JSON string).
     */
    const val SNIFF_JS = """
(function(){
  var out=[],seen={};
  function add(u,k){if(!u||u.indexOf('data:')===0||seen[u])return;seen[u]=1;out.push({url:u,kind:k});}
  function kindOf(u){
    var p=u.split('?')[0].toLowerCase();
    if(/\.(mp3|m4a|ogg|wav|opus|aac)$/.test(p))return 'audio';
    if(/\.(png|jpe?g|gif|webp|avif|bmp|svg)$/.test(p))return 'image';
    return 'video';
  }
  document.querySelectorAll('video,audio').forEach(function(el){
    add(el.currentSrc||el.src, el.tagName==='VIDEO'?'video':'audio');
    el.querySelectorAll('source').forEach(function(s){add(s.src, el.tagName==='VIDEO'?'video':'audio');});
  });
  document.querySelectorAll('a[href]').forEach(function(a){
    var h=a.href; if(/\.(mp4|webm|mov|m4v|mp3|m4a|ogg)(\?|$)/i.test(h)) add(h,kindOf(h));
  });
  document.querySelectorAll('img').forEach(function(im){
    var s=im.currentSrc||im.src; if(s)add(s,'image');
  });
  if(window.rago&&rago.sniffMedia)rago.sniffMedia(JSON.stringify(out));
})()"""

    /**
     * Reader extraction (Readability-lite): pick the text-heaviest
     * article/main/section/div, strip junk, return JSON via evaluateJavascript
     * callback (the script's completion value). Never touches the live DOM.
     */
    const val READER_JS = """
(function(){
  function clean(root){
    root.querySelectorAll('script,style,noscript,nav,footer,header,aside,form,button,iframe,svg').forEach(function(x){x.remove();});
    root.querySelectorAll('*').forEach(function(el){
      Array.prototype.slice.call(el.attributes).forEach(function(a){
        if(/^on/i.test(a.name)||a.name==='style')el.removeAttribute(a.name);
      });
    });
    return root;
  }
  var clone=document.body.cloneNode(true);
  clean(clone);
  var best=null,score=-1;
  clone.querySelectorAll('article,main,[role="main"],section,div').forEach(function(c){
    var ps=c.querySelectorAll('p').length;
    var len=(c.textContent||'').trim().length;
    var sc=ps*1000+len-c.querySelectorAll('a').length*40;
    if(len>500&&sc>score){score=sc;best=c;}
  });
  var root=best||clone;
  return JSON.stringify({title:document.title||'',html:root.innerHTML,text:(root.textContent||'').trim()});
})()"""

    /** Collect translatable text nodes (trimmed length > 24), in DOM order. */
    const val COLLECT_TEXT_JS = """
(function(){
  var out=[];
  var w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,{
    acceptNode:function(n){
      var t=n.nodeValue.trim();
      var tag=(n.parentNode&&n.parentNode.tagName)||'';
      return (t.length>24&&!/^(SCRIPT|STYLE)$/.test(tag))?NodeFilter.FILTER_ACCEPT:NodeFilter.FILTER_REJECT;
    }
  });
  while(w.nextNode()&&out.length<60)out.push(w.currentNode.nodeValue.trim());
  return JSON.stringify(out);
})()"""

    /** Build the apply-translations script with safely-quoted strings. */
    fun applyTextJs(translations: List<String>): String {
        val arr = org.json.JSONArray(translations).toString()
        return """
(function(){
  var repl=$arr;
  var idx=0;
  var w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,{
    acceptNode:function(n){
      var t=n.nodeValue.trim();
      var tag=(n.parentNode&&n.parentNode.tagName)||'';
      return (t.length>24&&!/^(SCRIPT|STYLE)$/.test(tag))?NodeFilter.FILTER_ACCEPT:NodeFilter.FILTER_REJECT;
    }
  });
  while(w.nextNode()&&idx<repl.length){
    var n=w.currentNode;
    n.nodeValue=n.nodeValue.replace(n.nodeValue.trim(),repl[idx]);
    idx++;
  }
  return idx;
})()""".replace("\$arr", arr)
    }

    /**
     * GM_* userscript shim. Self-contained (Soul injects an equivalent
     * bootstrap before every enabled script). GM_xmlhttpRequest routes back
     * to Kotlin via window.rago.gmXhr and resolves through
     * window.__ragoGmResult(id, status, text, finalUrl).
     */
    const val GM_SHIM_JS = """
(function(){
  function key(k){return 'rago.gm.'+location.hostname+'.'+k;}
  window.GM_getValue=function(k,d){try{var v=localStorage.getItem(key(k));return v===null?d:JSON.parse(v);}catch(e){return d;}};
  window.GM_setValue=function(k,v){try{localStorage.setItem(key(k),JSON.stringify(v));}catch(e){}};
  window.GM_deleteValue=function(k){try{localStorage.removeItem(key(k));}catch(e){}};
  window.GM_listValues=function(){var o=[];try{for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);if(k&&k.indexOf('rago.gm.'+location.hostname+'.')===0)o.push(k.slice(('rago.gm.'+location.hostname+'.').length));}}catch(e){}return o;};
  window.__ragoGmResult=function(id,status,text,finalUrl){
    var h=window.__ragoGmHandlers&&window.__ragoGmHandlers[id];
    if(!h)return;
    delete window.__ragoGmHandlers[id];
    var r={responseText:text||'',status:status||0,finalUrl:finalUrl||'',readyState:4,responseHeaders:''};
    try{h.onreadystatechange&&h.onreadystatechange(r);}catch(e){}
    if(status>=200&&status<400){try{h.onload&&h.onload(r);}catch(e){}}
    else{try{h.onerror&&h.onerror(r);}catch(e){}}
  };
  window.GM_xmlhttpRequest=function(o){
    var id='xhr'+Math.random().toString(36).slice(2);
    window.__ragoGmHandlers=window.__ragoGmHandlers||{};
    window.__ragoGmHandlers[id]=o;
    if(window.rago&&rago.gmXhr){
      rago.gmXhr(id,o.url,o.method||'GET',JSON.stringify(o.headers||{}),o.data||'');
    }
  };
  window.GM_info={scriptHandler:'RAGO',version:'1.0.0'};
  window.GM={info:window.GM_info,getValue:window.GM_getValue,setValue:window.GM_setValue,
             deleteValue:window.GM_deleteValue,xmlHttpRequest:window.GM_xmlhttpRequest};
})();"""

    /** Autofill: fill first credential-ish inputs with safely-quoted values. */
    fun autofillJs(user: String, pass: String): String {
        val u = org.json.JSONObject.quote(user)
        val p = org.json.JSONObject.quote(pass)
        return """
(function(){
  var u=$u,p=$p;
  var pu=document.querySelector('input[type="text"],input[type="email"],input[name*="user" i],input[id*="user" i]');
  var pw=document.querySelector('input[type="password"]');
  function fire(el){el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}
  if(pw){pw.value=p;fire(pw);if(pu&&!pu.value){pu.value=u;fire(pu);}}
})()""".replace("\$u", u).replace("\$p", p)
    }

    /**
     * Password capture (Soul's bridge does this): watch form submits and
     * report user/pass pairs found at submit time via window.rago.capturePassword.
     */
    const val CAPTURE_JS = """
(function(){
  if(window.__ragoCapture)return;window.__ragoCapture=true;
  document.addEventListener('submit',function(e){
    try{
      var f=e.target;
      var pw=f.querySelector('input[type="password"]');
      if(!pw||!pw.value)return;
      var pu=f.querySelector('input[type="text"],input[type="email"],input[name*="user" i],input[id*="user" i]');
      if(window.rago&&rago.capturePassword){
        rago.capturePassword(location.hostname, pu?pu.value:'', pw.value);
      }
    }catch(err){}
  },true);
})()"""
}
