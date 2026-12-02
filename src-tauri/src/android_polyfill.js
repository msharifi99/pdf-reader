// Android System WebView updates independently of the OS; older ones lack these (pdf.js 6 needs them).
if(!Promise.try)Promise.try=function(f,...a){return new Promise(r=>r(f(...a)))};
if(!URL.parse)URL.parse=function(u,b){try{return new URL(u,b)}catch(e){return null}};
if(!Map.prototype.getOrInsertComputed)for(const C of[Map,WeakMap]){C.prototype.getOrInsert=function(k,v){if(!this.has(k))this.set(k,v);return this.get(k)};C.prototype.getOrInsertComputed=function(k,f){if(!this.has(k))this.set(k,f(k));return this.get(k)}}
if(!Uint8Array.prototype.toHex){Uint8Array.prototype.toHex=function(){let s='';for(const b of this)s+=b.toString(16).padStart(2,'0');return s};
Uint8Array.fromHex=function(h){const a=new Uint8Array(h.length>>1);for(let i=0;i<a.length;i++)a[i]=parseInt(h.substr(i*2,2),16);return a};
Uint8Array.prototype.toBase64=function(){let s='';for(const b of this)s+=String.fromCharCode(b);return btoa(s)};
Uint8Array.fromBase64=function(b){const s=atob(b),a=new Uint8Array(s.length);for(let i=0;i<s.length;i++)a[i]=s.charCodeAt(i);return a}}
