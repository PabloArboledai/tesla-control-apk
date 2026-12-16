package mx.inea.teslacontrol

/** Cliente Tesla servido por el telefono: solo canvas JPEG (Drive-safe), toques normalizados. */
object ClientHtml {
    val HTML = """
<!DOCTYPE html><html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>vivo Rappi - Tesla</title>
<style>*{box-sizing:border-box;margin:0}body{background:#0b0e13;color:#fff;font-family:sans-serif;display:flex;height:100vh}
#stage{flex:1;display:flex;align-items:center;justify-content:center}
#phone{height:100vh;aspect-ratio:1080/2400;position:relative}
canvas{width:100%;height:100%;display:block;touch-action:none;background:#000}
#side{width:180px;display:flex;flex-direction:column;gap:10px;padding:12px}
button{font-size:19px;padding:18px 8px;border-radius:12px;border:1px solid #2c4a7a;background:#16233a;color:#fff}
#hud{font-size:15px;line-height:1.5;word-break:break-word}.bad{color:#ff7b7b}</style></head>
<body><div id="stage"><div id="phone"><canvas id="cv" width="540" height="1200"></canvas></div></div>
<div id="side"><div id="hud">conectando</div>
<button id="launch">Abrir Rappi</button>
<button data-key="back">Atras</button><button data-key="home">Inicio</button>
<button data-key="recents">Recientes</button><button id="fs">Pantalla completa</button></div>
<script>
var cv=document.getElementById('cv'),ctx=cv.getContext('2d'),hud=document.getElementById('hud');
var token=new URLSearchParams(location.search).get('t')||'';
var ws=null,frames=0,bytes=0,fps=0,kbps=0,rtt=null,last=performance.now(),backoff=500;
setInterval(function(){var now=performance.now(),dt=(now-last)/1000;
fps=Math.round(frames/dt);kbps=Math.round(bytes*8/dt/1000);frames=0;bytes=0;last=now;
hud.innerHTML=(ws&&ws.readyState===1)?('vivo Rappi<br>'+fps+' fps '+kbps+' kbps<br>RTT '+(rtt==null?'-':rtt+' ms')):'<span class=bad>desconectado</span>';
if(ws&&ws.readyState===1)ws.send(JSON.stringify({type:'ping',t:Date.now()}));},1000);
function connect(){ws=new WebSocket('ws://'+location.host+'/ws?t='+encodeURIComponent(token));
ws.binaryType='arraybuffer';
ws.onopen=function(){backoff=500;ws.send(JSON.stringify({type:'hello',device:'vivo'}));};
ws.onclose=function(){setTimeout(connect,backoff);backoff=Math.min(8000,backoff*2);};
ws.onerror=function(){try{ws.close()}catch(e){}};
ws.onmessage=function(ev){if(typeof ev.data==='string'){var m=JSON.parse(ev.data);
if(m.type==='pong')rtt=Date.now()-m.t;
if(m.type==='launch-error')hud.innerHTML='<span class=bad>'+m.error+'</span>';return;}
var payload=ev.data.slice(16);frames++;bytes+=payload.byteLength;
createImageBitmap(new Blob([payload])).then(function(bmp){ctx.drawImage(bmp,0,0,cv.width,cv.height);bmp.close();}).catch(function(){});};}
function send(o){if(ws&&ws.readyState===1)ws.send(JSON.stringify(o));}
var down=null;
function norm(e){var r=cv.getBoundingClientRect();
return{x:Math.min(1,Math.max(0,(e.clientX-r.left)/r.width)),y:Math.min(1,Math.max(0,(e.clientY-r.top)/r.height))};}
cv.addEventListener('pointerdown',function(e){cv.setPointerCapture(e.pointerId);var p=norm(e);down={x:p.x,y:p.y,t:Date.now()};});
cv.addEventListener('pointerup',function(e){if(!down)return;var p=norm(e),ms=Date.now()-down.t;
var dist=Math.hypot(p.x-down.x,p.y-down.y);
if(dist<0.02&&ms<600)send({type:'tap',x:p.x,y:p.y});
else send({type:'swipe',x1:down.x,y1:down.y,x2:p.x,y2:p.y,ms:Math.max(60,Math.min(1500,ms))});
down=null;});
document.querySelectorAll('[data-key]').forEach(function(b){b.onclick=function(){send({type:'key',key:b.dataset.key});};});
document.getElementById('launch').onclick=function(){send({type:'launch'});};
document.getElementById('fs').onclick=function(){if(document.documentElement.requestFullscreen)document.documentElement.requestFullscreen().catch(function(){});};
connect();
</script></body></html>
""".trimIndent()
}
