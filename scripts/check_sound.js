// Approved call sound settings (agreed with Razeem, Xapp 1.0.116). The APK build stops if any of them changes.
// To change one on purpose: test it on real phones first, then update the value here in the same commit.
const fs = require("fs");
const app = fs.readFileSync("www/app.js", "utf8");
const must = {
  "mic settings":            'const MIC={echoCancellation:true,noiseSuppression:true,autoGainControl:true,sampleRate:48000,channelCount:1};',
  "mic boost is a setting, on by default": 'const micOpts=()=>({...MIC, autoGainControl:PREFS.micBoost!==false});',
  "voice data limit 40 kbps": 'p.encodings[0].maxBitrate=40000;',
  "Opus settings":           'want={useinbandfec:"1",usedtx:"0",stereo:"0",maxaveragebitrate:"32000",maxplaybackrate:"48000"}',
  "sound buffer 100 ms":     'r.jitterBufferTarget=100;',
  "redundant audio on":      'if(PREFS.red!==false) preferRed(pc, sess);',
  "playback volume":         'if(el.id==="ra") el.volume=1;',
};
let bad = 0;
for (const [name, text] of Object.entries(must)) {
  if (!app.includes(text)) { console.log("::error::Call sound setting changed: " + name + " — expected: " + text); bad++; }
  else console.log("ok  " + name);
}
if (/getUserMedia\(\{audio:\{/.test(app.replace(/\{audio:\{echoCancellation:true,noiseSuppression:true\}\}/, ""))) { console.log("::error::A mic request does not use the approved MIC settings"); bad++; }
process.exit(bad ? 1 : 0);
