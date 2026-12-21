// Adds the relay (TURN) servers and the Cloudflare Worker from GitHub secrets to www/config.js (APK and web builds)
const fs=require("fs"), e=process.env, t=[];
// Own relay (e.g. a server in Russia, where foreign relays are throttled). Secret XAPP_RU_TURN = "IP|user|password"
if(e.RU){ const [h,u,p]=e.RU.trim().split("|"); if(h&&u&&p) t.push({urls:["turn:"+h+":3478","turn:"+h+":3478?transport=tcp","turn:"+h+":443?transport=tcp"],username:u,credential:p}); }
if(e.MU&&e.MP){ const h="global.relay.metered.ca";   // ports 80/443 + TLS: gets through networks that block calling apps
  t.push({urls:["turn:"+h+":80","turn:"+h+":80?transport=tcp","turn:"+h+":443","turns:"+h+":443?transport=tcp"],username:e.MU,credential:e.MP}); }
if(e.TU&&e.TP){ const s="free.expressturn.com:3478";
  t.push({urls:["turn:"+s,"turn:"+s+"?transport=tcp"],username:e.TU,credential:e.TP}); }
if(t.length) fs.appendFileSync("www/config.js","\nwindow.XAPP_CONFIG.turn = "+JSON.stringify(t)+";\n");
if(e.CW) fs.appendFileSync("www/config.js","\nwindow.XAPP_CONFIG.cfWorker = "+JSON.stringify({url:(/^https?:/.test(e.CW.trim())?"":"https://")+e.CW.trim(),key:(e.CK||"").trim()})+";\n");
console.log(e.CW ? "Cloudflare relay (Doha) added" : "::warning::XAPP_CF_WORKER secret missing — Cloudflare relay not used");
console.log("Relay servers added: "+t.length+(e.RU?" (own relay)":"")+(e.MU?" (Metered)":"")+(e.TU?" (ExpressTURN)":""));
if(!t.length) console.log("::warning::No relay secrets — calls on mobile data may not connect.");
