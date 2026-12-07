package qa.fitx.xapp;

import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;

/** In-app update: download the new Xapp.apk from GitHub and open Android's installer (the user taps Install). */
@CapacitorPlugin(name = "Updater")
public class UpdatePlugin extends Plugin {
    private long dlId = -1;
    private File target;
    private final Handler main = new Handler(Looper.getMainLooper());

    private DownloadManager dm() { return (DownloadManager) getContext().getSystemService(Context.DOWNLOAD_SERVICE); }

    @PluginMethod
    public void info(PluginCall call) {
        JSObject r = new JSObject();
        try {
            PackageInfo pi = getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0);
            r.put("version", pi.versionName);
            r.put("code", Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Exception e) { r.put("version", ""); }
        r.put("canInstall", Build.VERSION.SDK_INT < 26 || getContext().getPackageManager().canRequestPackageInstalls());
        call.resolve(r);
    }

    /** Android's "Install unknown apps → Allow from this source" page for Xapp. */
    @PluginMethod
    public void openInstallSettings(PluginCall call) {
        try {
            Intent i = Build.VERSION.SDK_INT >= 26
                ? new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getContext().getPackageName()))
                : new Intent(Settings.ACTION_SECURITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception ignored) {}
        call.resolve();
    }

    @PluginMethod
    public void download(PluginCall call) {
        String url = call.getString("url");
        if (url == null) { call.reject("no url"); return; }
        try {
            File dir = new File(getContext().getExternalFilesDir(null), "updates");
            dir.mkdirs();
            File[] old = dir.listFiles(); if (old != null) for (File f : old) f.delete();
            target = new File(dir, "Xapp-" + System.currentTimeMillis() + ".apk");
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url))
                .setTitle("Xapp update")
                .setDescription(call.getString("version", ""))
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationUri(Uri.fromFile(target));
            dlId = dm().enqueue(req);
            main.removeCallbacksAndMessages(null);
            main.postDelayed(this::poll, 500);
            call.resolve();
        } catch (Exception e) { call.reject("Download failed: " + e.getMessage()); }
    }

    private void poll() {
        if (dlId < 0) return;
        try (Cursor c = dm().query(new DownloadManager.Query().setFilterById(dlId))) {
            if (c == null || !c.moveToFirst()) { fail("cancelled"); return; }
            int status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            long done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            long total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            JSObject o = new JSObject(); o.put("done", done); o.put("total", total);
            if (status == DownloadManager.STATUS_SUCCESSFUL) { dlId = -1; notifyListeners("finished", o); installFile(); return; }
            if (status == DownloadManager.STATUS_FAILED) { fail("reason " + c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))); return; }
            notifyListeners("progress", o);
        } catch (Exception e) { fail(e.getMessage()); return; }
        main.postDelayed(this::poll, 500);
    }

    private void fail(String why) { dlId = -1; JSObject o = new JSObject(); o.put("error", why); notifyListeners("failed", o); }

    @PluginMethod
    public void cancel(PluginCall call) {
        if (dlId >= 0) { try { dm().remove(dlId); } catch (Exception ignored) {} dlId = -1; }
        main.removeCallbacksAndMessages(null);
        call.resolve();
    }

    /** Open the downloaded APK again (e.g. after allowing "install unknown apps"). */
    @PluginMethod
    public void install(PluginCall call) { if (installFile()) call.resolve(); else call.reject("No downloaded update"); }

    private boolean installFile() {
        if (target == null || !target.exists()) return false;
        try {
            Uri u = FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", target);
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            return true;
        } catch (Exception e) { fail("install: " + e.getMessage()); return false; }
    }
}
