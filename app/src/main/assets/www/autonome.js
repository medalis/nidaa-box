/* Nidaa Écran autonome : tant qu'aucune clé USB n'a été lue, on affiche l'écran d'accueil « Insérez la clé USB ». */
(function(){
 if(!window.NIDAA_CONFIG||!window.NIDAA_CONFIG.offlineOnly)return;
 var css='#nau{position:fixed;inset:0;z-index:99999;background:radial-gradient(900px 600px at 50% 30%,rgba(227,185,104,.14),transparent 70%),linear-gradient(180deg,#070b18,#04060c);color:#f5f2ea;font-family:Outfit,sans-serif;display:flex;align-items:center;justify-content:center;overflow:hidden}'
 +'#nau .w{position:absolute;left:50%;top:50%;width:1920px;height:1080px;transform-origin:center}'
 +'#nau .lg{position:absolute;left:0;right:0;top:78px;text-align:center}#nau .lg i{display:inline-grid;place-items:center;width:96px;height:96px;border-radius:26px;background:linear-gradient(145deg,rgba(227,185,104,.25),rgba(227,185,104,.04));border:1px solid rgba(227,185,104,.3)}'
 +'#nau .t{position:absolute;left:0;right:0;top:250px;text-align:center;font-size:84px;font-weight:300;letter-spacing:-.01em}'
 +'#nau .a{position:absolute;left:0;right:0;top:360px;text-align:center;font-family:Amiri,serif;font-weight:700;font-size:56px;color:#f7dfa8;direction:rtl}'
 +'#nau .k{position:absolute;left:0;right:0;top:206px;text-align:center;font-size:20px;letter-spacing:.4em;color:#e3b968}'
 +'#nau .st{position:absolute;left:210px;right:210px;top:500px;display:grid;grid-template-columns:repeat(3,1fr);gap:30px}'
 +'#nau .s{border-radius:28px;padding:34px 34px;background:linear-gradient(180deg,rgba(255,255,255,.05),rgba(255,255,255,.015));border:1px solid rgba(255,255,255,.09);position:relative}'
 +'#nau .s b{display:inline-grid;place-items:center;width:52px;height:52px;border-radius:50%;background:#e3b968;color:#140e04;font-size:26px;font-weight:600}'
 +'#nau .s h3{font-size:32px;font-weight:500;margin:22px 0 10px}#nau .s p{font-size:23px;line-height:1.45;color:#c9cdd8;font-weight:300;margin:0}'
 +'#nau .s.on{border-color:rgba(227,185,104,.6);background:linear-gradient(180deg,rgba(227,185,104,.16),rgba(227,185,104,.03));box-shadow:0 20px 60px rgba(227,185,104,.15)}'
 +'#nau .usb{position:absolute;right:30px;top:30px;color:#e3b968;animation:nauP 2s ease-in-out infinite}@keyframes nauP{50%{transform:translateY(8px)}}'
 +'#nau .h{position:absolute;left:0;right:0;top:900px;text-align:center;font-size:22px;color:#8e96ab}#nau .h em{font-style:normal;color:#f7dfa8}'
 +'#nau .clk{position:absolute;right:70px;top:60px;font-size:40px;font-weight:300;color:#d3d6df}';
 var LOGO='<svg width="40" height="62" viewBox="0 0 22 34"><path d="M11 0l5 8H6z" fill="#e3b968"/><rect x="6" y="8" width="10" height="26" rx="1" fill="#e3b968"/><rect x="9" y="14" width="4" height="7" rx="2" fill="#0a0d18"/></svg>';
 var USB='<svg class="usb" width="54" height="54" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><rect x="7" y="2" width="10" height="9" rx="1"/><path d="M10 5h1M13 5h1"/><path d="M5 11h14v6a5 5 0 0 1-5 5h-4a5 5 0 0 1-5-5z"/></svg>';
 var el=null;
 function show(){if(el)return;var s=document.createElement('style');s.textContent=css;document.head.appendChild(s);el=document.createElement('div');el.id='nau';
  el.innerHTML='<div class="w"><div class="clk" id="nauC"></div><div class="lg"><i>'+LOGO+'</i></div><div class="k">NIDAA · ÉCRAN AUTONOME</div><div class="t">Insérez la clé USB Nidaa</div><div class="a">أدخل مفتاح USB الخاص بالمسجد</div>'
  +'<div class="st"><div class="s"><b>1</b><h3>Back-office</h3><p>Écrans → <em style="font-style:normal;color:#f7dfa8">Préparer la clé USB</em> : téléchargez le fichier <em style="font-style:normal;color:#f7dfa8">.nidaa</em> de la mosquée.</p></div>'
  +'<div class="s"><b>2</b><h3>Copie sur la clé</h3><p>Copiez ce fichier à la racine d’une clé USB (ou dans un dossier « Nidaa »).</p></div>'
  +'<div class="s on">'+USB+'<b>3</b><h3>Branchez la clé</h3><p>Sur la box : les horaires s’affichent tout seuls. Aucun internet n’est nécessaire.</p></div></div>'
  +'<div class="h">La clé ne se lit pas ? Télécommande : <em>appui long sur OK</em> → <em>Importer depuis une clé USB</em></div></div>';
  document.body.appendChild(el);fit();tick();}
 function fit(){var w=el&&el.querySelector('.w');if(!w)return;var k=Math.min(innerWidth/1920,innerHeight/1080);w.style.transform='translate(-50%,-50%) scale('+k+')'}
 function tick(){var c=document.getElementById('nauC');if(!c)return;var d=new Date();c.textContent=String(d.getHours()).padStart(2,'0')+':'+String(d.getMinutes()).padStart(2,'0')}
 function hide(){if(el){el.remove();el=null}}
 function paired(cb){try{var o=indexedDB.open('nidaa-screen');o.onupgradeneeded=function(){try{o.transaction.abort()}catch(e){}};o.onerror=function(){cb(false)};o.onsuccess=function(){try{var db=o.result;if(!db.objectStoreNames.contains('kv')){db.close();cb(false);return}var r=db.transaction('kv').objectStore('kv').get('mosqueId');r.onsuccess=function(){db.close();cb(!!r.result)};r.onerror=function(){db.close();cb(false)}}catch(e){cb(false)}}}catch(e){cb(false)}}
 function check(){paired(function(p){if(p)hide();else show()})}
 addEventListener('resize',fit);setInterval(function(){check();tick()},3000);
 if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',check);else check();
})();
