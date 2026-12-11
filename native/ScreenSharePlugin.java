package qa.fitx.xapp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.provider.Settings;
import androidx.activity.result.ActivityResult;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * Screen sharing during a call (Android asks the person first, every time), and remote help:
 * the other person may tap/swipe/type on this phone only after "Allow" on this phone's own prompt.
 * Events: "frame" {d: base64 JPEG}, "share" {on}, "control" {state: allowed|denied|ended}.
 */
@CapacitorPlugin(name = "Screen")
public class ScreenSharePlugin extends Plugin {
    static ScreenSharePlugin inst;

    @Override public void load() { inst = this; }

    static void emit(String event, JSObject data) {
        ScreenSharePlugin p = inst;
        if (p != null) p.notifyListeners(event, data);
    }

    @PluginMethod
    public void start(PluginCall call) {
        if (ScreenCaptureService.running) { call.resolve(state()); return; }
        ScreenCaptureService.peerName = call.getString("peer", "");
        MediaProjectionManager mpm = (MediaProjectionManager) getContext().getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(call, mpm.createScreenCaptureIntent(), "onProjection");
    }

    @ActivityCallback
    private void onProjection(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) { call.reject("denied"); return; }
        Intent i = new Intent(getContext(), ScreenCaptureService.class);
        i.putExtra("code", result.getResultCode());
        i.putExtra("data", result.getData());
        try { ContextCompat.startForegroundService(getContext(), i); call.resolve(); }
        catch (Exception e) { call.reject("start failed: " + e.getMessage()); }
    }

    @PluginMethod
    public void stop(PluginCall call) {
        ScreenCaptureService.stopNow(getContext());
        XappControlService.endControlStatic();
        call.resolve();
    }

    /** Send the last picture again (the viewer just opened the screen view). */
    @PluginMethod
    public void refresh(PluginCall call) { ScreenCaptureService.resendLast(); call.resolve(); }

    @PluginMethod
    public void state(PluginCall call) { call.resolve(state()); }

    private JSObject state() {
        JSObject o = new JSObject();
        o.put("sharing", ScreenCaptureService.running);
        o.put("controlReady", XappControlService.inst != null);
        o.put("controlling", XappControlService.controlling);
        return o;
    }

    @PluginMethod
    public void openControlSettings(PluginCall call) {
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception ignored) {}
        call.resolve();
    }

    @PluginMethod
    public void openAppInfo(PluginCall call) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + getContext().getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception ignored) {}
        call.resolve();
    }

    /** The other person asked to control this phone: show the Allow prompt on top of whatever app is open. */
    @PluginMethod
    public void askControl(PluginCall call) {
        JSObject o = new JSObject();
        XappControlService s = XappControlService.inst;
        if (s == null || !ScreenCaptureService.running) { o.put("needSetup", s == null); o.put("shown", false); call.resolve(o); return; }
        s.showPrompt(call.getString("name", "Your contact"));
        o.put("shown", true);
        call.resolve(o);
    }

    @PluginMethod
    public void endControl(PluginCall call) { XappControlService.endControlStatic(); call.resolve(); }

    /** A tap / swipe / key / text from the other person. Ignored unless control was allowed on this phone. */
    @PluginMethod
    public void input(PluginCall call) {
        XappControlService s = XappControlService.inst;
        if (s == null || !XappControlService.controlling) { call.resolve(); return; }
        String a = call.getString("a", "");
        double x = call.getDouble("x", 0.0), y = call.getDouble("y", 0.0);
        switch (a) {
            case "tap": s.tap(x, y, 60); break;
            case "long": s.tap(x, y, 650); break;
            case "swipe": s.swipe(x, y, call.getDouble("x2", x), call.getDouble("y2", y), call.getInt("ms", 300)); break;
            case "key": s.key(call.getString("k", "")); break;
            case "text": s.type(call.getString("s", "")); break;
        }
        call.resolve();
    }
}
