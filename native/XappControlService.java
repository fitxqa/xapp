package qa.fitx.xapp;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.getcapacitor.JSObject;

/**
 * "Xapp remote help". Switched on by the person in Android Settings → Accessibility (once).
 * Does nothing by itself: it only acts while this phone is sharing its screen in a call AND the person
 * tapped "Allow" on the prompt it shows. While controlled it shows an orange frame and a bar with Stop.
 */
public class XappControlService extends AccessibilityService {
    static volatile XappControlService inst;
    static volatile boolean controlling = false;
    private static String controllerName = "";

    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View frame, bar, prompt;
    private final Runnable promptTimeout = () -> answer(false);

    @Override protected void onServiceConnected() { inst = this; wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE); main.post(this::refreshBar); }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }
    @Override public void onDestroy() { controlling = false; removeAll(); inst = null; super.onDestroy(); }

    static void endControlStatic() { XappControlService s = inst; if (s != null) s.main.post(s::endControl); else controlling = false; }
    static void sharingChanged() { XappControlService s = inst; if (s != null) s.main.post(s::refreshBar); }

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }

    private WindowManager.LayoutParams lp(int w, int h, int flags, int gravity) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        p.gravity = gravity;
        return p;
    }

    private void add(View v, WindowManager.LayoutParams p) { try { wm.addView(v, p); } catch (Exception ignored) {} }
    private void remove(View v) { if (v != null) try { wm.removeView(v); } catch (Exception ignored) {} }
    private void removeAll() { remove(frame); remove(bar); remove(prompt); frame = bar = prompt = null; }

    private TextView pill(String text, int bg, int fg) {
        TextView t = new TextView(this); t.setText(text); t.setTextColor(fg); t.setTextSize(14); t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        GradientDrawable d = new GradientDrawable(); d.setColor(bg); d.setCornerRadius(dp(18)); t.setBackground(d);
        return t;
    }

    /** Top bar: red while sharing, orange while controlled. Stop ends control (and sharing if not controlled). */
    private void refreshBar() {
        remove(bar); bar = null;
        if (!ScreenCaptureService.running && !controlling) { remove(frame); frame = null; return; }
        boolean ctl = controlling;
        int bg = ctl ? 0xFFFF6A13 : 0xFFE5484D, fg = ctl ? 0xFF1A0800 : Color.WHITE;
        String who = ctl ? controllerName : ScreenCaptureService.peerName;
        if (who == null || who.isEmpty()) who = "your contact";
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), statusBar() + dp(6), dp(10), dp(6)); row.setBackgroundColor(bg);
        TextView label = new TextView(this); label.setText(ctl ? who + " is controlling your phone" : "Sharing your screen with " + who);
        label.setTextColor(fg); label.setTextSize(13.5f);
        row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView stop = pill("Stop", ctl ? 0xFF1A0800 : Color.WHITE, ctl ? Color.WHITE : 0xFFA01D22);
        stop.setOnClickListener(v -> { if (controlling) endControl(); else ScreenCaptureService.stopNow(this); });
        row.addView(stop);
        bar = row;
        add(bar, lp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, Gravity.TOP));
        if (ctl && frame == null) {
            FrameLayout f = new FrameLayout(this);
            GradientDrawable d = new GradientDrawable(); d.setColor(Color.TRANSPARENT); d.setStroke(dp(4), 0xFFFF6A13); f.setBackground(d);
            frame = f;
            add(frame, lp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, Gravity.TOP));
        } else if (!ctl) { remove(frame); frame = null; }
    }

    private int statusBar() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    /** "Let <name> control your phone?" on top of any app. No answer in 30 s counts as Don't allow. */
    void showPrompt(String name) {
        main.post(() -> {
            remove(prompt); prompt = null;
            controllerName = name;
            LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(20), dp(18), dp(20), dp(16));
            GradientDrawable d = new GradientDrawable(); d.setColor(Color.WHITE); d.setCornerRadius(dp(20)); d.setStroke(dp(2), 0xFFFF6A13); card.setBackground(d);
            TextView title = new TextView(this); title.setText("Let " + name + " control your phone?"); title.setTextColor(0xFF111111); title.setTextSize(17);
            title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
            TextView body = new TextView(this); body.setText(name + " will be able to tap, swipe and type on your phone until you tap Stop or the call ends.");
            body.setTextColor(0xFF555555); body.setTextSize(14); body.setPadding(0, dp(8), 0, dp(14));
            LinearLayout btns = new LinearLayout(this); btns.setOrientation(LinearLayout.HORIZONTAL);
            TextView no = pill("Don't allow", 0xFFEFEFEF, 0xFF111111), yes = pill("Allow", 0xFFFF6A13, 0xFF1A0800);
            LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(44), 1f); half.setMargins(dp(4), 0, dp(4), 0);
            btns.addView(no, half); btns.addView(yes, new LinearLayout.LayoutParams(half));
            no.setOnClickListener(v -> answer(false)); yes.setOnClickListener(v -> answer(true));
            card.addView(title); card.addView(body); card.addView(btns);
            FrameLayout wrap = new FrameLayout(this); wrap.setPadding(dp(18), 0, dp(18), 0); wrap.setBackgroundColor(0x66000000);
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            wrap.addView(card, cp);
            prompt = wrap;
            add(prompt, lp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, Gravity.CENTER));
            main.removeCallbacks(promptTimeout); main.postDelayed(promptTimeout, 30000);
        });
    }

    private void answer(boolean allow) {
        main.removeCallbacks(promptTimeout);
        if (prompt == null) return;
        remove(prompt); prompt = null;
        controlling = allow && ScreenCaptureService.running;
        refreshBar();
        JSObject o = new JSObject(); o.put("state", controlling ? "allowed" : "denied");
        ScreenSharePlugin.emit("control", o);
    }

    void endControl() {
        main.removeCallbacks(promptTimeout);
        remove(prompt); prompt = null;
        boolean was = controlling; controlling = false;
        refreshBar();
        if (was) { JSObject o = new JSObject(); o.put("state", "ended"); ScreenSharePlugin.emit("control", o); }
    }

    // ---- input from the other person (coordinates are 0..1 of the screen) ----
    private DisplayMetrics screen() { DisplayMetrics dm = new DisplayMetrics(); wm.getDefaultDisplay().getRealMetrics(dm); return dm; }
    private static float clamp(double v) { return (float) Math.max(0.0, Math.min(1.0, v)); }

    void tap(double x, double y, int ms) {
        if (!controlling) return;
        DisplayMetrics dm = screen();
        Path p = new Path(); p.moveTo(clamp(x) * (dm.widthPixels - 1), clamp(y) * (dm.heightPixels - 1));
        gesture(p, Math.max(1, ms));
    }

    void swipe(double x1, double y1, double x2, double y2, int ms) {
        if (!controlling) return;
        DisplayMetrics dm = screen();
        Path p = new Path(); p.moveTo(clamp(x1) * (dm.widthPixels - 1), clamp(y1) * (dm.heightPixels - 1));
        p.lineTo(clamp(x2) * (dm.widthPixels - 1), clamp(y2) * (dm.heightPixels - 1));
        gesture(p, Math.max(60, Math.min(2000, ms)));
    }

    private void gesture(Path p, int ms) {
        main.post(() -> {
            try { dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null); }
            catch (Exception ignored) {}
        });
    }

    void key(String k) {
        if (!controlling) return;
        int a = "back".equals(k) ? GLOBAL_ACTION_BACK : "home".equals(k) ? GLOBAL_ACTION_HOME : "recents".equals(k) ? GLOBAL_ACTION_RECENTS : -1;
        if (a >= 0) { main.post(() -> performGlobalAction(a)); return; }
        if ("del".equals(k) || "enter".equals(k)) main.post(() -> editFocused(null, k));
    }

    void type(String s) { if (controlling && s != null && !s.isEmpty()) main.post(() -> editFocused(s, null)); }

    private void editFocused(String add, String key) {
        try {
            AccessibilityNodeInfo n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (n == null || !n.isEditable()) return;
            if ("enter".equals(key)) {
                if (Build.VERSION.SDK_INT >= 30) n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
                return;
            }
            CharSequence cur = n.getText();
            if (cur == null || (Build.VERSION.SDK_INT >= 26 && n.isShowingHintText())) cur = "";
            String text = cur.toString();
            if (add != null) text += add;
            else if ("del".equals(key) && text.length() > 0) text = text.substring(0, text.length() - 1);
            Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        } catch (Exception ignored) {}
    }
}
