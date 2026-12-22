package vn.tancang.qlct;

import android.app.Activity;
import android.content.Context;
import org.json.JSONObject;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Environment;
import android.util.Base64;
import android.webkit.JavascriptInterface;

import androidx.core.content.FileProvider;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/* Cầu nối cho bản offline của Nhật ký giám sát (window.AndroidNK) */
public class NkBridge {
    private final MainActivity act;
    private final boolean bg;

    /* bg = true: WebView ẩn dùng để đồng bộ nền */
    public NkBridge(MainActivity a, boolean isBg) { act = a; bg = isBg; }

    private File dir() {
        File d = new File(act.getFilesDir(), "nk");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private File fileOf(String name) {
        return new File(dir(), name.replaceAll("[^A-Za-z0-9_.-]", "_"));
    }

    private static void write(File f, byte[] b) throws Exception {
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); }
    }

    private static String read(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    /* Gọi máy chủ Apps Script đồng bộ (POST JSON, theo chuyển hướng). Trả về chuỗi JSON. */
    /* Bước hiện tại của lần gọi mạng, dùng để báo đúng chỗ bị treo. */
    private volatile String netStage = "chưa bắt đầu";

    @JavascriptInterface
    public String httpSync(String url, String body) {
        try {
            String cur = url;
            boolean post = body != null;
            for (int hop = 0; hop < 5; hop++) {
                netStage = "mở kết nối tới máy chủ";
                HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(180000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Content-Type", "text/plain;charset=utf-8");
                if (post) {
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    byte[] b = body.getBytes("UTF-8");
                    c.setFixedLengthStreamingMode(b.length);
                    netStage = "gửi dữ liệu";
                    try (OutputStream o = c.getOutputStream()) { o.write(b); }
                }
                netStage = "chờ máy chủ trả lời";
                int code = c.getResponseCode();
                netStage = "nhận dữ liệu";
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) break;
                    cur = new URL(new URL(cur), loc).toString();
                    post = false;
                    continue;
                }
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                String res = in == null ? "" : readAll(in);
                c.disconnect();
                if (code >= 400) return "{\"ok\":false,\"error\":\"HTTP " + code + "\"}";
                return res;
            }
            return "{\"ok\":false,\"error\":\"Chuyển hướng quá nhiều\"}";
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage()).replace("\\", "/").replace("\"", "'");
            return "{\"ok\":false,\"error\":\"" + m + "\"}";
        }
    }

    /* Gọi máy chủ ở luồng nền, không đứng giao diện. Kết quả trả về qua __nkHttpDone(id, text) trong trang. */
    @JavascriptInterface
    public void httpAsync(final String id, final String url, final String body) {
        new Thread(new Runnable() {
            @Override public void run() {
                final String[] out = new String[1];
                Thread worker = new Thread(new Runnable() {
                    @Override public void run() { out[0] = httpSync(url, body); }
                });
                worker.start();
                try { worker.join(60000); } catch (InterruptedException ignored) { }
                final String res = out[0] != null ? out[0]
                        : "{\"ok\":false,\"error\":\"Quá 60 giây ở bước: " + netStage + "\"}";
                act.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (act.web != null) {
                            act.web.evaluateJavascript("__nkHttpDone(" + JSONObject.quote(id) + "," + JSONObject.quote(res) + ")", null);
                        }
                    }
                });
            }
        }).start();
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) != -1) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    @JavascriptInterface
    public String readText(String name) {
        try {
            File f = fileOf(name);
            return f.exists() ? read(f) : "";
        } catch (Exception e) {
            return "";
        }
    }

    @JavascriptInterface
    public boolean writeText(String name, String text) {
        try {
            write(fileOf(name), text.getBytes("UTF-8"));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @JavascriptInterface
    public boolean hasNet() {
        ConnectivityManager cm = (ConnectivityManager) act.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo n = cm == null ? null : cm.getActiveNetworkInfo();
        return n != null && n.isConnected();
    }

    @JavascriptInterface public boolean needLogin() { return !MainActivity.hasSession(); }
    @JavascriptInterface public String lastErr() { return ""; }
    @JavascriptInterface public boolean isBg() { return bg; }
    @JavascriptInterface public String version() { return BuildConfig.VERSION_NAME; }
    @JavascriptInterface public String platform() { return "android"; }

    /* Đồng bộ nền: mở bản online ẩn (có đăng nhập) để gộp dữ liệu chờ đồng bộ, xong gọi nkBgSynced */
    @JavascriptInterface
    public void bgSync() { if (!bg) act.nkBgStart(); }

    @JavascriptInterface
    public String bgDone() { if (bg) act.nkBgDone(); return ""; }

    /* Mở bản online trên màn hình (cần mạng). Trả về OK, NONET */
    @JavascriptInterface
    public String goOnline() {
        if (bg) return "OK";
        if (!hasNet()) return "NONET";
        act.runOnUiThread(act::nkGoOnline);
        return "OK";
    }

    /* Quay lại bản offline chạy độc lập */
    @JavascriptInterface
    public void goOffline() { if (!bg) act.runOnUiThread(act::nkGoOffline); }
    /* Xin quyền thông báo (Android 13 trở lên) */
    @JavascriptInterface
    public boolean notifPerm() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !NkNotify.enabled(act)) {
            act.runOnUiThread(() -> act.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, MainActivity.REQ_NOTIF));
        }
        return NkNotify.enabled(act);
    }

    @JavascriptInterface public boolean notifState() { return NkNotify.enabled(act); }

    /* Cỡ chữ của WebView (%, 80–200) */
    @JavascriptInterface
    public void setTextZoom(int z) {
        if (bg) return;
        final int v = Math.max(80, Math.min(200, z));
        act.runOnUiThread(() -> act.web.getSettings().setTextZoom(v));
    }

    /* Đặt lịch nhắc: json = [{id, at (ms), t, x}] */
    @JavascriptInterface
    public String notifPlan(String json) {
        NkNotify.plan(act, json);
        return "OK";
    }

    @JavascriptInterface
    public void notifNow(String t, String x) {
        NkNotify.show(act, (int) (System.currentTimeMillis() % 100000) + 200000, t, x);
    }

    @JavascriptInterface
    public void openIn(String u) {
        openUrl(u);
    }

    @JavascriptInterface
    public void openUrl(String u) {
        act.runOnUiThread(() -> {
            try {
                act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
            } catch (Exception e) { }
        });
    }

    /* Lưu file. share=true: mở menu chia sẻ (chọn Google Drive). share=false: lưu vào thư mục Download/NhatKyGiamSat */
    @JavascriptInterface
    public String saveFile(String name, String b64, String mime, boolean share) {
        try {
            byte[] data = Base64.decode(b64, Base64.DEFAULT);
            String type = (mime == null || mime.isEmpty()) ? "application/octet-stream" : mime;
            if (share) try {
                File d = new File(act.getCacheDir(), "cam");
                d.mkdirs();
                final File f = new File(d, name.replaceAll("[^\\p{L}\\p{N} ._-]", "_"));
                write(f, data);
                Uri u = FileProvider.getUriForFile(act, "vn.tancang.qlct.files", f);
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType(type);
                i.putExtra(Intent.EXTRA_STREAM, u);
                /* ClipData + quyền đọc: để app Google Drive (và các app khác trong menu) đọc được file */
                i.setClipData(android.content.ClipData.newRawUri(name, u));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Intent chooser = Intent.createChooser(i, "Lưu hoặc gửi file");
                chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                act.runOnUiThread(() -> {
                    try {
                        act.startActivity(chooser);
                    } catch (Exception e) {
                        android.widget.Toast.makeText(act, "Không mở được menu chia sẻ: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                    }
                });
                return "OK";
            } catch (Exception shareErr) {
                /* Không mở được menu chia sẻ: lưu dự phòng vào Tải xuống để không mất dữ liệu */
                return "OK " + saveToDownloads(name, data);
            }
            return "OK " + saveToDownloads(name, data);
        } catch (Exception e) {
            return "ERR " + e.getMessage();
        }
    }

    /* Lưu vào Tải xuống/NhatKyGiamSat (Android 10+ dùng MediaStore, không cần quyền ghi bộ nhớ) */
    private String saveToDownloads(String name, byte[] data) throws Exception {
        /* Ưu tiên thư mục người dùng đã chọn; không ghi được thì lưu vào Tải xuống */
        String tree = act.nkSaveTree();
        if (tree != null && !tree.isEmpty()) {
            try {
                Uri t = Uri.parse(tree);
                Uri parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(t, android.provider.DocumentsContract.getTreeDocumentId(t));
                String n = name.replaceAll("[^\\p{L}\\p{N} ._-]", "_");
                String mime = n.endsWith(".json") ? "application/json" : "application/octet-stream";
                Uri doc = android.provider.DocumentsContract.createDocument(act.getContentResolver(), parent, mime, n);
                if (doc != null) {
                    try (java.io.OutputStream o = act.getContentResolver().openOutputStream(doc)) {
                        if (o != null) { o.write(data); return "Thư mục đã chọn/" + n; }
                    }
                }
            } catch (Exception ignored) { }
        }
        String safe = name.replaceAll("[^\\p{L}\\p{N} ._-]", "_");
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, safe);
            v.put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
            v.put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/NhatKyGiamSat");
            Uri u = act.getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (u == null) throw new Exception("Không tạo được file trong Tải xuống");
            try (java.io.OutputStream o = act.getContentResolver().openOutputStream(u)) {
                if (o == null) throw new Exception("Không ghi được file");
                o.write(data);
            }
            return "Tải xuống/NhatKyGiamSat/" + safe;
        }
        File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "NhatKyGiamSat");
        d.mkdirs();
        File f = new File(d, safe);
        write(f, data);
        return f.getAbsolutePath();
    }

    /* Chọn / bỏ / xem nơi lưu dữ liệu */
    @JavascriptInterface
    public void chooseSaveFolder() { if (!bg) act.runOnUiThread(act::nkPickFolder); }

    @JavascriptInterface
    public void resetSaveFolder() { if (!bg) Updater.prefs(act).edit().remove("saveTree").apply(); }

    @JavascriptInterface
    public String getSaveLocation() {
        String t = act.nkSaveTree();
        if (t == null || t.isEmpty()) return "Tải xuống › NhatKyGiamSat (mặc định)";
        String s = Uri.parse(t).getLastPathSegment();
        return "Thư mục đã chọn: " + (s == null ? t : s.replace(':', '/'));
    }

    @JavascriptInterface
    public String storeFile(String name, String b64, String mime) {
        return saveFile(name, b64, mime, false);
    }
}
