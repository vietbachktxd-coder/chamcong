package vn.tancang.qlct;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.widget.EditText;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    static final int REQ_PERMS = 11, REQ_CAMERA = 12, REQ_FILE = 21, REQ_NOTIF = 31, REQ_TREE = 41;

    /* Mở trình chọn thư mục để chọn nơi lưu dữ liệu */
    void nkPickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(i, REQ_TREE); }
        catch (Exception e) { Toast.makeText(this, "Máy không mở được trình chọn thư mục", Toast.LENGTH_LONG).show(); }
    }

    /* Thư mục đã chọn (nếu có) */
    String nkSaveTree() { return Updater.prefs(this).getString("saveTree", ""); }
    WebView web;
    ValueCallback<Uri[]> fileCb;
    Uri camUri;
    PermissionRequest pendingPerm;
    LocationManager lm;
    LocationListener ll;
    volatile Location best;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF1E40AF);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setSupportMultipleWindows(false);
        s.setUserAgentString(s.getUserAgentString() + " QLCTApp/" + BuildConfig.VERSION_NAME);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "QLCTNative");
        web.addJavascriptInterface(new NkBridge(this, false), "AndroidNK");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                String h = u.getHost() == null ? "" : u.getHost();
                if (h.endsWith("accounts.google.com") || h.endsWith("appleid.apple.com")) { googleHelp(); return true; }
                if (h.endsWith("claude.ai") || h.endsWith("anthropic.com") || h.endsWith("claudeusercontent.com") || h.endsWith("claude.com")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                CookieManager.getInstance().flush();
                if (url != null && url.contains("/artifact/") && !hasSession() && !loginShown) { loginShown = true; loginHelp(false); }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest req) {
                runOnUiThread(() -> {
                    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) req.grant(req.getResources());
                    else { pendingPerm = req; requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA); }
                });
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
                cb.invoke(origin, true, false);
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try {
                    Intent pick = p.createIntent();
                    Intent cam = null;
                    boolean wantsImage = false;
                    for (String t : p.getAcceptTypes()) if (t != null && t.startsWith("image")) wantsImage = true;
                    if (wantsImage && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        File dir = new File(getCacheDir(), "cam");
                        dir.mkdirs();
                        File f = new File(dir, "IMG_" + System.currentTimeMillis() + ".jpg");
                        camUri = FileProvider.getUriForFile(MainActivity.this, "vn.tancang.qlct.files", f);
                        cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        cam.putExtra(MediaStore.EXTRA_OUTPUT, camUri);
                        cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    }
                    Intent go;
                    if (cam != null && p.isCaptureEnabled()) go = cam;
                    else if (cam != null) { go = Intent.createChooser(pick, "Chọn ảnh"); go.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{cam}); }
                    else go = pick;
                    startActivityForResult(go, REQ_FILE);
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }
        });

        web.setDownloadListener((url, ua, cd, mime, len) -> {
            if (url.startsWith("blob:")) {
                String js = "(function(){fetch('" + url + "').then(r=>r.blob()).then(b=>{var fr=new FileReader();fr.onload=function(){QLCTNative.saveB64(" + q(guessName(cd, mime)) + ",b.type||" + q(mime) + ",String(fr.result).split(',')[1])};fr.readAsDataURL(b)}).catch(function(e){QLCTNative.toast('Không tải được tệp')})})()";
                web.evaluateJavascript(js, null);
            } else {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
            }
        });

        askPermissions();
        if (!handleIntent(getIntent())) web.loadUrl("file:///android_asset/www/index.html");
        Updater.schedule(this);
        /* Mỗi lần mở app: kiểm tra bản mới; có bản mới thì cài (Android 12+ cài tự động nếu được phép) */
        new Thread(() -> {
            Updater.fetchLatest(this);
            runOnUiThread(() -> Updater.check(this, false));
        }).start();
        if (getIntent() != null && getIntent().getBooleanExtra("update", false)) Updater.check(this, true);
    }

    boolean loginShown = false;

    /* Bản offline (Nhật ký) ↔ bản online trên màn hình */
    void nkGoOnline() { web.loadUrl(BuildConfig.APP_URL); }

    void nkGoOffline() { web.loadUrl("file:///android_asset/www/index.html"); }

    WebView nkBg;
    Runnable nkBgTimeout;

    /* Mở WebView ẩn tới bản online để gộp dữ liệu chờ đồng bộ (cần đã đăng nhập) */
    void nkBgStart() {
        runOnUiThread(() -> {
            if (nkBg != null) return;
            WebView b = new WebView(this);
            WebSettings s = b.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setDatabaseEnabled(true);
            s.setUserAgentString(s.getUserAgentString() + " QLCTApp/" + BuildConfig.VERSION_NAME);
            b.addJavascriptInterface(new NkBridge(this, true), "AndroidNK");
            b.setWebViewClient(new WebViewClient());
            ((ViewGroup) getWindow().getDecorView()).addView(b, new ViewGroup.LayoutParams(1, 1));
            nkBg = b;
            nkBgTimeout = () -> nkBgFinish(false);
            web.postDelayed(nkBgTimeout, 170000);
            b.loadUrl(BuildConfig.APP_URL);
        });
    }

    void nkBgDone() { runOnUiThread(() -> nkBgFinish(true)); }

    void nkBgFinish(boolean ok) {
        if (nkBgTimeout != null) { web.removeCallbacks(nkBgTimeout); nkBgTimeout = null; }
        WebView b = nkBg;
        nkBg = null;
        if (b == null) return;
        if (!ok) new NkBridge(this, false).writeText("bgstatus", "nodb");
        ViewGroup p = (ViewGroup) b.getParent();
        if (p != null) p.removeView(b);
        b.destroy();
        web.evaluateJavascript("if(window.nkBgSynced)nkBgSynced();", null);
    }

    static boolean hasSession() {
        try { String c = CookieManager.getInstance().getCookie("https://claude.ai"); return c != null && c.contains("sessionKey"); } catch (Exception e) { return false; }
    }

    void loginHelp(boolean force) {
        if (!force && hasSession()) return;
        new AlertDialog.Builder(this)
            .setTitle("Chưa đăng nhập Claude")
            .setMessage("Ứng dụng cần đăng nhập Claude một lần để đồng bộ dữ liệu (nhật ký, chấm công, nhân viên).\n\nBấm Đăng nhập → chọn \"Tiếp tục với email\" → nhập Gmail của anh → nhập mã hoặc dán liên kết trong thư Claude gửi.")
            .setPositiveButton("Đăng nhập", (d, w) -> web.loadUrl("https://claude.ai/login?returnTo=" + Uri.encode(BuildConfig.APP_URL.replace("https://claude.ai", ""))))
            .setNeutralButton("Dán liên kết", (d, w) -> askLink())
            .setNegativeButton("Để sau", null).show();
    }

    static final Pattern LINK = Pattern.compile("https://claude\\.ai/[^\\s\"'<>]+");
    String lastClip = "";

    @Override
    protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); if (i.getBooleanExtra("update", false)) Updater.check(this, true); else handleIntent(i); }

    boolean handleIntent(Intent i) {
        if (i == null) return false;
        String url = null;
        if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) url = i.getData().toString();
        else if (Intent.ACTION_SEND.equals(i.getAction())) url = findLink(i.getStringExtra(Intent.EXTRA_TEXT));
        if (url == null || !url.startsWith("https://claude.ai/")) return false;
        web.loadUrl(url);
        return true;
    }

    static String findLink(String t) {
        if (t == null) return null;
        Matcher m = LINK.matcher(t);
        return m.find() ? m.group() : null;
    }

    void googleHelp() {
        new AlertDialog.Builder(this)
            .setTitle("Đăng nhập trong ứng dụng")
            .setMessage("Google không cho đăng nhập bên trong ứng dụng.\n\nHãy bấm Quay lại, chọn \"Tiếp tục với email\" và nhập đúng địa chỉ Gmail anh vẫn dùng với Claude.\n\nKhi nhận thư của Claude:\n• Nếu thư có MÃ xác minh: nhập mã vào ứng dụng.\n• Nếu thư có NÚT/LIÊN KẾT đăng nhập: nhấn giữ liên kết → Sao chép (hoặc Chia sẻ → Quản lý công trình), rồi mở lại ứng dụng.")
            .setPositiveButton("Đã hiểu", (d, w) -> { if (web.canGoBack()) web.goBack(); })
            .setNeutralButton("Dán liên kết", (d, w) -> askLink())
            .show();
    }

    void askLink() {
        final EditText et = new EditText(this);
        et.setHint("https://claude.ai/magic-link…");
        String c = clipText();
        if (findLink(c) != null) et.setText(findLink(c));
        new AlertDialog.Builder(this)
            .setTitle("Dán liên kết đăng nhập")
            .setView(et)
            .setPositiveButton("Mở", (d, w) -> { String u = findLink(et.getText().toString()); if (u != null) web.loadUrl(u); else Toast.makeText(this, "Không phải liên kết claude.ai", Toast.LENGTH_LONG).show(); })
            .setNegativeButton("Hủy", null)
            .show();
    }

    String clipText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return "";
            CharSequence t = cd.getItemAt(0).coerceToText(this);
            return t == null ? "" : t.toString();
        } catch (Exception e) { return ""; }
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (!has) return;
        String c = clipText();
        final String u = findLink(c);
        if (u == null || u.equals(lastClip) || !(u.contains("magic-link") || u.contains("login") || u.contains("verify"))) return;
        lastClip = u;
        new AlertDialog.Builder(this)
            .setTitle("Đăng nhập Claude")
            .setMessage("Phát hiện liên kết đăng nhập vừa sao chép. Mở trong ứng dụng?")
            .setPositiveButton("Mở", (d, w) -> web.loadUrl(u))
            .setNegativeButton("Không", null)
            .show();
    }

    static String q(String s) { return "'" + (s == null ? "" : s.replace("\\", "\\\\").replace("'", "\\'")) + "'"; }

    static String guessName(String cd, String mime) {
        if (cd != null) {
            int i = cd.indexOf("filename=");
            if (i >= 0) return cd.substring(i + 9).replace("\"", "").trim();
        }
        String ext = mime == null ? "" : mime.contains("pdf") ? ".pdf" : mime.contains("sheet") ? ".xlsx" : mime.contains("word") ? ".docx" : mime.contains("csv") ? ".csv" : mime.contains("jpeg") ? ".jpg" : "";
        return "QLCT_" + System.currentTimeMillis() + ext;
    }

    void askPermissions() {
        List<String> need = new ArrayList<>();
        for (String p : Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS} : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.CAMERA})
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERMS);
        else startLoc();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == REQ_CAMERA && pendingPerm != null) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) pendingPerm.grant(pendingPerm.getResources());
            else pendingPerm.deny();
            pendingPerm = null;
        }
        startLoc();
    }

    void startLoc() {
        runOnUiThread(() -> {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
            if (lm == null) lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null || ll != null) return;
            ll = new LocationListener() {
                @Override public void onLocationChanged(Location l) { keep(l); }
                @Override public void onStatusChanged(String p, int s, Bundle b) { }
                @Override public void onProviderEnabled(String p) { }
                @Override public void onProviderDisabled(String p) { }
            };
            try {
                for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                    if (!lm.getAllProviders().contains(p)) continue;
                    lm.requestLocationUpdates(p, 1500, 0, ll, Looper.getMainLooper());
                    Location last = lm.getLastKnownLocation(p);
                    if (last != null) keep(last);
                }
            } catch (SecurityException ignored) { }
        });
    }

    void stopLoc() {
        if (lm != null && ll != null) lm.removeUpdates(ll);
        ll = null;
    }

    static long age(Location l) { return (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1000000L; }

    void keep(Location l) {
        Location b = best;
        if (b == null || age(b) > 20000 || l.getAccuracy() <= b.getAccuracy() || age(l) + 5000 < age(b)) best = l;
    }

    class Bridge {
        @JavascriptInterface
        public String getLocation() {
            startLoc();
            Location l = best;
            if (l == null || age(l) > 120000) return "";
            boolean mock = Build.VERSION.SDK_INT >= 31 ? l.isMock() : l.isFromMockProvider();
            return "{\"lat\":" + l.getLatitude() + ",\"lng\":" + l.getLongitude() + ",\"acc\":" + l.getAccuracy() + ",\"age\":" + age(l) + ",\"mock\":" + mock + ",\"provider\":\"" + l.getProvider() + "\"}";
        }

        @JavascriptInterface
        public String status() {
            boolean perm = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            LocationManager m = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            boolean on = m != null && (m.isProviderEnabled(LocationManager.GPS_PROVIDER) || m.isProviderEnabled(LocationManager.NETWORK_PROVIDER));
            return perm ? (on ? "ok" : "off") : "noperm";
        }

        @JavascriptInterface
        public void askLocation() { runOnUiThread(MainActivity.this::askPermissions); }

        @JavascriptInterface
        public String version() { return BuildConfig.VERSION_NAME; }

        @JavascriptInterface
        public void checkUpdate() { runOnUiThread(() -> Updater.check(MainActivity.this, true)); }

        @JavascriptInterface
        public void offerUpdate(String json) { Updater.offer(MainActivity.this, json); }

        @JavascriptInterface
        public int versionCode() { return BuildConfig.VERSION_CODE; }

        @JavascriptInterface
        public boolean canInstall() { return Updater.canInstall(MainActivity.this); }

        @JavascriptInterface
        public String installB64(String b64) {
            if (!Updater.canInstall(MainActivity.this)) {
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, "Bật \"Cho phép từ nguồn này\" cho Quản lý công trình rồi bấm Cập nhật lại", Toast.LENGTH_LONG).show();
                    try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { }
                });
                return "perm";
            }
            try {
                final byte[] data = Base64.decode(b64, Base64.DEFAULT);
                new Thread(() -> { try { Updater.installBytes(getApplicationContext(), data); } catch (Exception e) { runOnUiThread(() -> Toast.makeText(MainActivity.this, "Lỗi cài bản mới: " + e.getMessage(), Toast.LENGTH_LONG).show()); } }).start();
                return "ok";
            } catch (Exception e) { return "err"; }
        }

        @JavascriptInterface
        public boolean hasSession() { return MainActivity.hasSession(); }

        @JavascriptInterface
        public void login() { runOnUiThread(() -> loginHelp(true)); }

        @JavascriptInterface
        public void toast(String m) { runOnUiThread(() -> Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show()); }

        @JavascriptInterface
        public void saveB64(String name, String mime, String b64) {
            try {
                byte[] data = Base64.decode(b64, Base64.DEFAULT);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.MIME_TYPE, mime == null || mime.isEmpty() ? "application/octet-stream" : mime);
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    try (OutputStream os = getContentResolver().openOutputStream(u)) { os.write(data); }
                } else {
                    File f = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name);
                    try (FileOutputStream os = new FileOutputStream(f)) { os.write(data); }
                }
                toast("Đã lưu vào Tải về: " + name);
            } catch (Exception e) {
                toast("Không lưu được tệp: " + e.getMessage());
            }
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == REQ_TREE) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                Uri t = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(t, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    Updater.prefs(this).edit().putString("saveTree", t.toString()).apply();
                    web.post(() -> web.evaluateJavascript("if(window.nkFolderChanged)nkFolderChanged()", null));
                } catch (Exception e) {
                    Toast.makeText(this, "Không lưu được lựa chọn thư mục: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
            return;
        }
        if (code == REQ_FILE && fileCb != null) {
            Uri[] r = null;
            if (result == RESULT_OK) {
                if (data != null && (data.getData() != null || data.getClipData() != null)) r = WebChromeClient.FileChooserParams.parseResult(result, data);
                else if (camUri != null) r = new Uri[]{camUri};
            }
            fileCb.onReceiveValue(r);
            fileCb = null;
            camUri = null;
        }
    }

    @Override
    protected void onResume() { super.onResume(); startLoc(); Updater.resume(this); Updater.check(this, false); }

    @Override
    protected void onPause() { super.onPause(); stopLoc(); }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) { web.goBack(); return; }
        new AlertDialog.Builder(this)
            .setTitle("Quản lý công trình " + BuildConfig.VERSION_NAME)
            .setItems(new String[]{"Đăng nhập Claude", "Dán liên kết đăng nhập", "Về trang chính", "Kiểm tra cập nhật", "Thoát"}, (d, w) -> {
                if (w == 0) loginHelp(true); else if (w == 1) askLink(); else if (w == 2) web.loadUrl(BuildConfig.APP_URL); else if (w == 3) Updater.check(this, true); else moveTaskToBack(true);
            }).show();
    }
}
