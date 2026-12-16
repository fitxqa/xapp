package qa.fitx.xapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

/** Keeps Xapp listening in the background so calls ring with the app closed. Shows a quiet permanent notification. */
public class CallService extends Service {
    static final String CH_SERVICE = "xapp_ready";
    static final String CH_CALL = "xapp_ongoing_call";
    static volatile boolean callHeld = false;
    static final int ID_SERVICE = 8000;
    static volatile boolean running = false;
    static volatile String callPeer = null;
    static volatile long callStartedAt = 0;
    static volatile boolean callVideo = false;

    static void start(Context ctx, boolean inCall) {
        Intent i = new Intent(ctx, CallService.class).putExtra("inCall", inCall);
        try { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i); else ctx.startService(i); } catch (Exception ignored) {}
    }

    static void stop(Context ctx) { try { ctx.stopService(new Intent(ctx, CallService.class)); } catch (Exception ignored) {} }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean inCall = intent != null && intent.getBooleanExtra("inCall", false);
        ensureChannel();
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 20, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, inCall ? CH_CALL : CH_SERVICE)
            .setSmallIcon(android.R.drawable.sym_action_call).setColor(0xFFFF6A13)
            .setOngoing(true).setSilent(true).setContentIntent(pi);
        if (inCall) {
            Intent hang = new Intent(this, HangupReceiver.class).setAction("qa.fitx.xapp.HANGUP");
            PendingIntent hangPi = PendingIntent.getBroadcast(this, 21, hang, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String who = callPeer != null ? callPeer : "Xapp";
            b.setContentTitle(who)
             .setContentText(callHeld ? "On hold · tap to return" : callStartedAt > 0 ? (callVideo ? "Xapp video call · tap to return" : "Xapp call · tap to return") : "Calling…")
             .setCategory(NotificationCompat.CATEGORY_CALL).setPriority(NotificationCompat.PRIORITY_HIGH)
             .setVisibility(NotificationCompat.VISIBILITY_PUBLIC);
            // running timer in the notification and (Android 12+) the green call chip in the status bar
            if (callStartedAt > 0) b.setUsesChronometer(true).setWhen(callStartedAt).setShowWhen(true);
            try {
                androidx.core.app.Person person = new androidx.core.app.Person.Builder().setName(who).setImportant(true).build();
                b.setStyle(NotificationCompat.CallStyle.forOngoingCall(person, hangPi));
            } catch (Exception e) { b.addAction(0, "End call", hangPi); }
        } else {
            b.setContentTitle("Xapp").setContentText(NativeWatcher.signedIn(this) ? "Ready to receive calls" : "Open Xapp to finish setup")
             .setPriority(NotificationCompat.PRIORITY_LOW);
        }
        Notification n = b.build();
        int type = 0;
        if (Build.VERSION.SDK_INT >= 34) { type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE; if (inCall) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE; }
        // Already running a call with mic access: only update the notification. Asking Android again while the screen
        // is off (at the ear) is refused, and the old fallback then dropped the mic access, so the other person couldn't hear.
        if (inCall && micForeground && running) {
            try { ((android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(ID_SERVICE, n); } catch (Exception ignored) {}
        } else {
            try { ServiceCompat.startForeground(this, ID_SERVICE, n, type); micForeground = inCall; }
            catch (Exception e) {
                if (inCall && running) {
                    // couldn't add mic access now (app in background): keep what we have, just refresh the notification
                    try { ((android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(ID_SERVICE, n); } catch (Exception ignored) {}
                } else {
                    try { ServiceCompat.startForeground(this, ID_SERVICE, n, Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0); micForeground = false; }
                    catch (Exception ignored) { stopSelf(); return START_NOT_STICKY; }
                }
            }
        }
        callLocks(inCall);
        if (!inCall && NativeWatcher.pushMode(this) && callPeer == null) {   // Google push mode: no always-on service
            running = false; stopForeground(true); stopSelf(); return START_NOT_STICKY;
        }
        running = true;
        NativeWatcher.start(this);
        watchNetwork();
        WatchdogReceiver.schedule(this, 15 * 60 * 1000L);
        return START_STICKY;
    }

    /** Xapp swiped away from recent apps: some phones then stop the service, so ask Android to bring it back in a few seconds. */
    @Override public void onTaskRemoved(Intent rootIntent) {
        if (NativeWatcher.needService(this)) WatchdogReceiver.schedule(getApplicationContext(), 3000);
        super.onTaskRemoved(rootIntent);
    }

    private android.net.ConnectivityManager.NetworkCallback netCb;
    private long lastNetRefresh = 0;
    /** Wi-Fi ↔ mobile data or the network comes back: reconnect the call listener straight away. */
    private void watchNetwork() {
        if (netCb != null || Build.VERSION.SDK_INT < 24) return;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            netCb = new android.net.ConnectivityManager.NetworkCallback() {
                private boolean first = true;
                @Override public void onAvailable(android.net.Network n) {
                    if (first) { first = false; return; }   // the callback reports the current network once on register
                    long now = System.currentTimeMillis();
                    if (now - lastNetRefresh < 5000) return;
                    lastNetRefresh = now;
                    h.postDelayed(() -> NativeWatcher.refresh(CallService.this), 1500);
                }
            };
            cm.registerDefaultNetworkCallback(netCb);
        } catch (Exception ignored) { netCb = null; }
    }

    // During a call only: keep the processor awake and (where Android still allows it) Wi-Fi at full power.
    // Without these, turning the screen off lets the phone save power and the call sound breaks up or stops.
    /** The service currently runs with microphone access (granted while Xapp was on screen at the start of the call). */
    private static volatile boolean micForeground = false;
    private static android.os.PowerManager.WakeLock callWl;
    private static android.net.wifi.WifiManager.WifiLock callWifi;
    private void callLocks(boolean on) {
        try {
            if (on) {
                if (callWl == null) { callWl = ((android.os.PowerManager) getSystemService(Context.POWER_SERVICE)).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "xapp:call"); callWl.setReferenceCounted(false); }
                if (!callWl.isHeld()) callWl.acquire(4 * 60 * 60 * 1000L);
                if (callWifi == null) {
                    android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                    if (wm != null) { callWifi = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "xapp:call"); callWifi.setReferenceCounted(false); }
                }
                if (callWifi != null && !callWifi.isHeld()) callWifi.acquire();
            } else {
                if (callWl != null && callWl.isHeld()) callWl.release();
                if (callWifi != null && callWifi.isHeld()) callWifi.release();
            }
        } catch (Exception ignored) {}
    }

    @Override public void onDestroy() {
        callLocks(false); micForeground = false;
        running = false;
        try { if (netCb != null) ((android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCb); } catch (Exception ignored) {}
        netCb = null;
        if (NativeWatcher.needService(this)) WatchdogReceiver.schedule(getApplicationContext(), 5000);   // killed, not signed out: come back
        try {
            com.google.firebase.FirebaseApp fa = NativeWatcher.app(this);
            com.google.firebase.auth.FirebaseUser u = fa == null ? null : com.google.firebase.auth.FirebaseAuth.getInstance(fa).getCurrentUser();
            if (u != null) { java.util.Map<String, Object> e = new java.util.HashMap<>(); e.put("stoppedAt", System.currentTimeMillis()); e.put("state", "stopped");
                NativeWatcher.diag(com.google.firebase.firestore.FirebaseFirestore.getInstance(fa), u.getUid(), e); }
        } catch (Exception ignored) {}
        NativeWatcher.stop(); super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CH_CALL) == null) {
            NotificationChannel c2 = new NotificationChannel(CH_CALL, "Ongoing call", NotificationManager.IMPORTANCE_DEFAULT);
            c2.setDescription("Shows the call timer while you use other apps"); c2.setSound(null, null); c2.enableVibration(false); c2.setShowBadge(false);
            nm.createNotificationChannel(c2);
        }
        if (nm != null && nm.getNotificationChannel(CH_SERVICE) == null) {
            NotificationChannel ch = new NotificationChannel(CH_SERVICE, "Ready for calls", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Keeps Xapp running so calls can ring"); ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }
}
