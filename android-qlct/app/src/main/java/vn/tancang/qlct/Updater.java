package vn.tancang.qlct;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Tự kiểm tra và cài bản APK mới (nhánh qlct-apk trên GitHub). */
final class Updater {
    static final String BASE = "https://raw.githubusercontent.com/vietbachktxd-coder/chamcong/qlct-apk/";
    static volatile boolean busy = false;
    static JSONObject pending;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("qlct", Context.MODE_PRIVATE); }

    static HttpURLConnection open(String url) throws Exception {
        String u = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(20000); c.setReadTimeout(60000); c.setUseCaches(false); c.setInstanceFollowRedirects(false);
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) { u = new URL(new URL(u), c.getHeaderField("Location")).toString(); c.disconnect(); continue; }
            if (code >= 400) throw new Exception("HTTP " + code);
            return c;
        }
        throw new Exception("Quá nhiều chuyển hướng");
    }

    static JSONObject fetch() throws Exception {
        HttpURLConnection c = open(BASE + "version.json?t=" + System.currentTimeMillis());
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            return new JSONObject(bo.toString("UTF-8"));
        } finally { c.disconnect(); }
    }

    static boolean newer(JSONObject j) { return j.optInt("versionCode", 0) > BuildConfig.VERSION_CODE; }
    static String apkUrl(JSONObject j) { String a = j.optString("apk", "QuanLyCongTrinh.apk"); return a.startsWith("http") ? a : BASE + a; }
    static boolean canInstall(Context c) { return Build.VERSION.SDK_INT < 26 || c.getPackageManager().canRequestPackageInstalls(); }

    /** Gọi khi mở ứng dụng (manual = người dùng bấm Kiểm tra cập nhật). */
    static void check(Activity a, boolean manual) {
        if (!manual && System.currentTimeMillis() - prefs(a).getLong("chk", 0) < 30 * 60 * 1000L) return;
        new Thread(() -> {
            try {
                JSONObject j = fetch();
                prefs(a).edit().putLong("chk", System.currentTimeMillis()).apply();
                if (!newer(j)) { if (manual) toast(a, "Đang dùng bản mới nhất " + BuildConfig.VERSION_NAME); return; }
                a.runOnUiThread(() -> {
                    if (!manual && Build.VERSION.SDK_INT >= 31 && canInstall(a)) { start(a, j); return; }
                    new AlertDialog.Builder(a)
                        .setTitle("Có phiên bản mới " + j.optString("versionName"))
                        .setMessage(j.optString("notes", "Cập nhật để dùng các tính năng mới nhất."))
                        .setPositiveButton("Cập nhật ngay", (d, w) -> start(a, j))
                        .setNegativeButton("Để sau", null).show();
                });
            } catch (Exception e) { if (manual) toast(a, "Không kiểm tra được bản cập nhật (mất mạng?)"); }
        }).start();
    }

    static void start(Activity a, JSONObject j) {
        if (!canInstall(a)) {
            pending = j;
            Toast.makeText(a, "Bật \"Cho phép từ nguồn này\" cho Quản lý công trình rồi quay lại", Toast.LENGTH_LONG).show();
            try { a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()))); }
            catch (Exception e) { a.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)); }
            return;
        }
        Toast.makeText(a, "Đang tải bản cập nhật " + j.optString("versionName") + "…", Toast.LENGTH_LONG).show();
        final Context ctx = a.getApplicationContext();
        new Thread(() -> { try { install(ctx, apkUrl(j)); } catch (Exception e) { toast(a, "Lỗi tải bản cập nhật: " + e.getMessage()); } }).start();
    }

    /** Quay lại sau khi bật quyền cài đặt. */
    static void resume(Activity a) { if (pending != null && canInstall(a)) { JSONObject j = pending; pending = null; start(a, j); } }

    static void install(Context ctx, String url) throws Exception {
        if (busy) return;
        busy = true;
        try {
            PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            sp.setAppPackageName(ctx.getPackageName());
            if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            int id = pi.createSession(sp);
            PackageInstaller.Session s = pi.openSession(id);
            try {
                HttpURLConnection c = open(url + "?t=" + System.currentTimeMillis());
                long len = c.getContentLengthLong();
                try (InputStream in = c.getInputStream(); OutputStream out = s.openWrite("app.apk", 0, len > 0 ? len : -1)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    s.fsync(out);
                } finally { c.disconnect(); }
                Intent i = new Intent(ctx, InstallReceiver.class);
                int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                s.commit(PendingIntent.getBroadcast(ctx, id, i, fl).getIntentSender());
            } catch (Exception e) { s.abandon(); throw e; }
            finally { s.close(); }
        } finally { busy = false; }
    }

    /** Tác vụ nền định kỳ: có bản mới thì tự cài (Android 12+) hoặc báo. */
    static void background(Context c) {
        try {
            JSONObject j = fetch();
            prefs(c).edit().putLong("chk", System.currentTimeMillis()).apply();
            if (!newer(j)) return;
            if (Build.VERSION.SDK_INT >= 31 && canInstall(c)) install(c, apkUrl(j));
            else notify(c, 9001, "Có bản cập nhật " + j.optString("versionName"), "Chạm để cập nhật ứng dụng Quản lý công trình", true);
        } catch (Exception ignored) { }
    }

    static void schedule(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null || js.getPendingJob(77) != null) return;
            js.schedule(new JobInfo.Builder(77, new ComponentName(c, UpdateJob.class))
                .setPeriodic(6 * 3600 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true).build());
        } catch (Exception ignored) { }
    }

    static void notify(Context c, int id, String title, String text, boolean openUpdate) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel("upd", "Cập nhật ứng dụng", NotificationManager.IMPORTANCE_DEFAULT));
            Intent i = new Intent(c, MainActivity.class).putExtra("update", openUpdate).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new android.app.Notification.Builder(c, "upd") : new android.app.Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(pi);
            nm.notify(id, b.build());
        } catch (Exception ignored) { }
    }

    static void toast(Activity a, String m) { a.runOnUiThread(() -> Toast.makeText(a, m, Toast.LENGTH_LONG).show()); }
}
