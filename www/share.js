/* Screen sharing and remote help in 1-to-1 calls.
   Pictures and taps travel over two WebRTC data channels inside the call (end-to-end, no server):
     id 11 "xshare": JPEG pictures, unordered, no resend (an old picture is useless)
     id 12 "xctl"  : small JSON messages (share on/off, ask, allow, taps, keys, text)
   The sharing phone only obeys taps after its owner tapped Allow on the phone's own prompt. */
(function(){
const b64bytes=b64=>{ const s=atob(b64), u=new Uint8Array(s.length); for(let i=0;i<s.length;i++) u[i]=s.charCodeAt(i); return u; };
const send=(s,o)=>{ try{ if(s&&s.dcC&&s.dcC.readyState==="open"){ s.dcC.send(JSON.stringify(o)); return true; } }catch(e){} return false; };
const pname=s=>((S.users[s.peer]||{}).name||"Contact").split(" ")[0];
const r4=v=>Math.round(v*10000)/10000;

function setup(sess, pc){
  try{
    sess.dcF=pc.createDataChannel("xshare",{negotiated:true,id:11,ordered:false,maxRetransmits:0}); sess.dcF.binaryType="arraybuffer";
    sess.dcC=pc.createDataChannel("xctl",{negotiated:true,id:12,ordered:true});
    sess.dcF.onmessage=e=>frameIn(sess,e.data);
    sess.dcC.onmessage=e=>{ let m; try{ m=JSON.parse(e.data); }catch(_){ return; } msgIn(sess,m); };
    sess.dcC.onopen=()=>{ sess.log&&sess.log("share channel open"); if(sess.sharing) send(sess,{t:"share",on:true}); };
  }catch(e){ sess.log&&sess.log("share channel failed "+(e&&e.message)); }
}

/* ---------- this phone shares ---------- */
async function toggle(s){
  if(!s) return;
  if(s.peerSharing) return openViewer(s);
  if(s.sharing){ nat("Screen","stop"); return; }
  if(!isNative()) return toast("Screen sharing works from the Xapp Android app");
  if(!s.connected) return toast("Wait until the call is connected");
  if(!s.dcC||s.dcC.readyState!=="open") return toast(pname(s)+" needs the latest Xapp to see your screen");
  try{ await nat("Screen","start",{peer:pname(s)},true); toast("Sharing your screen. Use your phone normally; Stop is in the notification."); }
  catch(e){ /* the person said no on Android's prompt */ }
}
natOn("Screen","share",e=>{ const s=call; if(!s) return; s.sharing=!!(e&&e.on); if(!s.sharing) s.controlled=false; send(s,{t:"share",on:s.sharing}); shareBtn(s); });
natOn("Screen","frame",e=>{ const s=call, ch=s&&s.dcF; if(!s||!s.sharing||!e||!e.d||!ch||ch.readyState!=="open"||ch.bufferedAmount>262144) return;
  const b=b64bytes(e.d); if(b.byteLength>250000) return; try{ ch.send(b); }catch(_){} });
natOn("Screen","control",e=>{ const s=call; if(!s||!e) return; s.controlled=e.state==="allowed"; send(s,{t:"ctrl",state:e.state}); });

async function msgIn(s,m){
  if(m.t==="share"){ s.peerSharing=!!m.on; if(s.peerSharing){ openViewer(s); send(s,{t:"refresh"}); } else closeViewer(s,true); shareBtn(s); }
  else if(m.t==="refresh"){ if(s.sharing) nat("Screen","refresh"); }
  else if(m.t==="ask"){
    if(!s.sharing) return send(s,{t:"ctrl",state:"denied"});
    const r=await nat("Screen","askControl",{name:pname(s)},true).catch(()=>null);
    if(!r||!r.shown){ send(s,{t:"ctrl",state:"setup"}); helpSheet(pname(s)+" asked to control your phone"); } }
  else if(m.t==="ctrl"){ s.ctrl=m.state; viewerState(s); const n=pname(s);
    toast({allowed:"You can now control "+n+"'s phone", denied:n+" didn't allow control", ended:"Control ended",
      setup:n+" needs to switch on Xapp remote help first (one time). They've been shown how."}[m.state]||""); }
  else if(m.t==="in"){ if(s.controlled) nat("Screen","input",m); }
  else if(m.t==="stopctl"){ nat("Screen","endControl"); }
}

/* one-time setup: Android Settings → Accessibility → Xapp remote help */
function helpSheet(why){
  const pop=$("#pop"); if(!pop) return;
  pop.innerHTML=`<div class="popbg" data-x></div><div class="popcard updc" role="dialog" aria-label="Remote help"><div class="grip"></div>
    <b class="updt" style="margin-top:8px">Let a contact help you</b>
    <small class="updv">${why?esc(why)+". ":""}Switch this on once, and then you choose each time.</small>
    <div class="updn" style="line-height:1.7">1. Tap <b style="display:inline;color:inherit;font-size:inherit">Open settings</b><br>2. Find <b style="display:inline;color:inherit;font-size:inherit">Xapp remote help</b> (sometimes under "Installed apps" or "Downloaded apps")<br>3. Switch it <b style="display:inline;color:inherit;font-size:inherit">On</b><br><br>
    Greyed out? Tap <b style="display:inline;color:inherit;font-size:inherit">App info</b> below → ⋮ (top right) → <b style="display:inline;color:inherit;font-size:inherit">Allow restricted settings</b>, then try again.</div>
    <div class="updn">It only works while you share your screen in a call, and only after you tap <b style="display:inline;color:inherit;font-size:inherit">Allow</b>. Stop ends it any time.</div>
    <button class="btn updb" data-set>Open settings</button><button class="btn updb sec" data-info>App info</button><button class="updl" data-x>Close</button></div>`;
  pop.hidden=false; requestAnimationFrame(()=>pop.classList.add("open"));
  pop.onclick=e=>{ if(e.target.closest("[data-set]")) return nat("Screen","openControlSettings"); if(e.target.closest("[data-info]")) return nat("Screen","openAppInfo");
    if(e.target.closest("[data-x]")){ pop.classList.remove("open"); setTimeout(()=>{ pop.hidden=true; pop.innerHTML=""; },180); } };
}

/* ---------- the other phone's screen ---------- */
function openViewer(s){
  let v=$("#shv");
  if(!v){ v=document.createElement("div"); v.id="shv"; v.className="shv";
    v.innerHTML=`<div class="shtop"><button class="ibtn" id="shMin" aria-label="Back to call">${ico("chevdown")}</button><b id="shT"></b><span id="shSt">Waiting for the picture…</span></div>
      <div class="shstage" id="shStage"><img id="shImg" alt="Shared screen" draggable="false"><i class="shdot" id="shDot"></i></div>
      <div class="shkeys" id="shKeys" hidden><button data-k="back" aria-label="Back">${ico("navback")}</button><button data-k="home" aria-label="Home">${ico("navhome")}</button><button data-k="recents" aria-label="Recent apps">${ico("navrecent")}</button><button data-k="kbd" aria-label="Type on their phone">${ico("keyboard")}</button></div>
      <form class="shtype" id="shType" hidden><input id="shTxt" placeholder="Type on their phone" autocomplete="off" enterkeyhint="send"><button type="button" data-k="del" aria-label="Delete last letter">⌫</button><button type="button" data-k="enter" aria-label="Enter">↵</button><button type="submit" aria-label="Send text">${ico("send")}</button></form>
      <div class="shbar"><button class="shask" id="shAsk">${ico("hand")}<span>Ask to control</span></button><button class="shend" id="shEnd" aria-label="End call">${endIco}</button></div>`;
    document.body.appendChild(v); wire(v); }
  v.hidden=false; s.viewerOpen=true; $("#shT").textContent=pname(s)+"'s screen"; viewerState(s);
}
function closeViewer(s, stopped){
  const v=$("#shv"); if(v){ v.remove(); } if(s){ s.viewerOpen=false; s.ctrl=null; if(s.frameUrl){ URL.revokeObjectURL(s.frameUrl); s.frameUrl=null; } }
  if(stopped&&s) toast(pname(s)+" stopped sharing");
}
function viewerState(s){
  const a=$("#shAsk"); if(!a) return; const c=s.ctrl;
  a.classList.toggle("on", c==="allowed"); a.disabled = c==="asking";
  a.querySelector("span").textContent = c==="allowed" ? "Stop control" : c==="asking" ? "Waiting for "+pname(s)+"…" : "Ask to control";
  $("#shKeys").hidden = c!=="allowed"; if(c!=="allowed") $("#shType").hidden=true;
  $("#shStage").classList.toggle("ctl", c==="allowed");
}
function frameIn(s, data){
  if(!s.peerSharing&&!s.viewerOpen) return; const img=$("#shImg"); if(!img) return;
  const url=URL.createObjectURL(new Blob([data],{type:"image/jpeg"})), old=s.frameUrl; s.frameUrl=url;
  img.onload=()=>{ if(old) URL.revokeObjectURL(old); const st=$("#shSt"); if(st) st.textContent=""; }; img.src=url;
}
function norm(e){
  const img=$("#shImg"); if(!img||!img.naturalWidth) return null; const r=img.getBoundingClientRect();
  const sc=Math.min(r.width/img.naturalWidth, r.height/img.naturalHeight), w=img.naturalWidth*sc, h=img.naturalHeight*sc;
  const x=(e.clientX-(r.left+(r.width-w)/2))/w, y=(e.clientY-(r.top+(r.height-h)/2))/h;
  return x<0||x>1||y<0||y>1 ? null : {x:r4(x), y:r4(y)};
}
function dot(e){ const d=$("#shDot"); if(!d) return; d.style.left=e.clientX+"px"; d.style.top=e.clientY+"px"; d.classList.remove("go"); void d.offsetWidth; d.classList.add("go"); }
function wire(v){
  const s=()=>call;
  $("#shMin").onclick=()=>{ v.hidden=true; if(call) call.viewerOpen=false; toast("Tap View in the call to see the screen again"); };
  $("#shEnd").onclick=()=>{ if(call) call.hangup(); };
  $("#shAsk").onclick=()=>{ const c=s(); if(!c) return;
    if(c.ctrl==="allowed"){ send(c,{t:"stopctl"}); c.ctrl="ended"; viewerState(c); return; }
    if(!send(c,{t:"ask"})) return toast("Not connected"); c.ctrl="asking"; viewerState(c);
    setTimeout(()=>{ if(call===c && c.ctrl==="asking"){ c.ctrl=null; viewerState(c); toast(pname(c)+" didn't answer"); } },35000); };
  v.querySelector("#shKeys").onclick=e=>{ const b=e.target.closest("[data-k]"); if(!b) return; const k=b.dataset.k;
    if(k==="kbd"){ const f=$("#shType"); f.hidden=!f.hidden; if(!f.hidden) $("#shTxt").focus(); return; }
    send(s(),{t:"in",a:"key",k}); };
  const f=v.querySelector("#shType");
  f.onclick=e=>{ const b=e.target.closest("[data-k]"); if(b) send(s(),{t:"in",a:"key",k:b.dataset.k}); };
  f.onsubmit=e=>{ e.preventDefault(); const t=$("#shTxt"); if(t.value) send(s(),{t:"in",a:"text",s:t.value.slice(0,500)}); t.value=""; };
  const st=v.querySelector("#shStage"); let p0=null;
  st.addEventListener("pointerdown",e=>{ const c=s(); if(!c||c.ctrl!=="allowed") return; const n=norm(e); if(!n) return; p0={...n, cx:e.clientX, cy:e.clientY, t:Date.now()}; try{ st.setPointerCapture(e.pointerId); }catch(_){} e.preventDefault(); });
  st.addEventListener("pointerup",e=>{ const c=s(); if(!p0||!c) return; const a=p0; p0=null; const n=norm(e)||a, dt=Date.now()-a.t, moved=Math.hypot(e.clientX-a.cx, e.clientY-a.cy);
    if(moved<10){ send(c,{t:"in",a:dt<450?"tap":"long",x:a.x,y:a.y}); dot(e); }
    else send(c,{t:"in",a:"swipe",x:a.x,y:a.y,x2:n.x,y2:n.y,ms:Math.max(80,Math.min(1500,dt))}); });
  st.addEventListener("pointercancel",()=>{ p0=null; });
}

function shareBtn(s){
  const b=$("#kShare"); if(!b||call!==s) return;
  b.classList.toggle("on", !!s.sharing); b.nextElementSibling.textContent = s.peerSharing ? "View" : s.sharing ? "Stop" : "Share";
}
function closed(s){
  if(s.sharing) nat("Screen","stop");
  s.sharing=false; s.peerSharing=false; closeViewer(s,false);
}
window.XS={setup, toggle, closed, shareBtn, helpSheet};
})();
