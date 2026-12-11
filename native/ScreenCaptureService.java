package qa.fitx.xapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import com.getcapacitor.JSObject;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/** Captures the screen (after Android's own "start sharing?" prompt) and hands small JPEG pictures to the call. */
public class ScreenCaptureService extends Service {
    static volatile boolean running = false;
    static volatile String peerName = "";
    private static ScreenCaptureService inst;
    private static volatile String lastFrame = null;

    private static final String CH = "xapp_share";
    private static final int ID = 7311;
    private static final int MAX_W = 540;          // picture width sent to the other phone
    private static final long FRAME_MS = 200;      // at most 5 pictures a second
    private static final int QUALITY = 50;

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread thread;
    private Handler handler;
    private Bitmap bmp;
    private long lastAt = 0;
    private int w, h;

    static void stopNow(Context ctx) {
        try { ctx.stopService(new Intent(ctx, ScreenCaptureService.class)); } catch (Exception ignored) {}
    }

    static void resendLast() {
        String f = lastFrame;
        if (f != null && running) { JSObject o = new JSObject(); o.put("d", f); ScreenSharePlugin.emit("frame", o); }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        startInForeground();
        if (intent == null || projection != null) return START_NOT_STICKY;
        try {
            int code = intent.getIntExtra("code", 0);
            Intent data = Build.VERSION.SDK_INT >= 33 ? intent.getParcelableExtra("data", Intent.class) : intent.getParcelableExtra("data");
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            projection = mpm.getMediaProjection(code, data);
            if (projection == null) { stopSelf(); return START_NOT_STICKY; }
            thread = new HandlerThread("xapp-share"); thread.start(); handler = new Handler(thread.getLooper());
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopSelf(); }
            }, handler);
            DisplayMetrics dm = new DisplayMetrics();
            ((WindowManager) getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
            float scale = Math.min(1f, MAX_W / (float) dm.widthPixels);
            w = Math.max(2, Math.round(dm.widthPixels * scale) & ~1);
            h = Math.max(2, Math.round(dm.heightPixels * scale) & ~1);
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(this::onImage, handler);
            display = projection.createVirtualDisplay("xapp-share", w, h, Math.max(120, Math.round(dm.densityDpi * scale)),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, handler);
            running = true; inst = this;
            JSObject o = new JSObject(); o.put("on", true); o.put("w", w); o.put("h", h);
            ScreenSharePlugin.emit("share", o);
            XappControlService.sharingChanged();
        } catch (Exception e) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void startInForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null && nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(new NotificationChannel(CH, "Screen sharing", NotificationManager.IMPORTANCE_LOW));
        Intent stop = new Intent(this, ScreenCaptureService.class).setAction("stop");
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String who = peerName == null || peerName.isEmpty() ? "your contact" : peerName;
        Notification n = new NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_share).setColor(0xFFE5484D)
            .setContentTitle("Sharing your screen with " + who).setContentText("Everything on your screen can be seen. Tap Stop to end.")
            .setOngoing(true).setContentIntent(openPi).addAction(0, "Stop", stopPi).build();
        int type = Build.VERSION.SDK_INT >= 29 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION : 0;
        ServiceCompat.startForeground(this, ID, n, type);
    }

    private void onImage(ImageReader r) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null) return;
            long now = System.currentTimeMillis();
            if (now - lastAt < FRAME_MS) return;
            lastAt = now;
            Image.Plane p = img.getPlanes()[0];
            ByteBuffer buf = p.getBuffer();
            int rowW = p.getRowStride() / p.getPixelStride();
            if (bmp == null || bmp.getWidth() != rowW || bmp.getHeight() != h) bmp = Bitmap.createBitmap(rowW, h, Bitmap.Config.ARGB_8888);
            buf.rewind(); bmp.copyPixelsFromBuffer(buf);
            Bitmap out = rowW == w ? bmp : Bitmap.createBitmap(bmp, 0, 0, w, h);
            ByteArrayOutputStream bos = new ByteArrayOutputStream(64 * 1024);
            out.compress(Bitmap.CompressFormat.JPEG, QUALITY, bos);
            if (out != bmp) out.recycle();
            String b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
            lastFrame = b64;
            JSObject o = new JSObject(); o.put("d", b64);
            ScreenSharePlugin.emit("frame", o);
        } catch (Exception ignored) {
        } finally {
            if (img != null) img.close();
        }
    }

    @Override
    public void onDestroy() {
        running = false; inst = null; lastFrame = null;
        try { if (display != null) display.release(); } catch (Exception ignored) {}
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
        try { if (thread != null) thread.quitSafely(); } catch (Exception ignored) {}
        display = null; reader = null; projection = null;
        JSObject o = new JSObject(); o.put("on", false);
        ScreenSharePlugin.emit("share", o);
        XappControlService.endControlStatic();
        XappControlService.sharingChanged();
        super.onDestroy();
    }
}
