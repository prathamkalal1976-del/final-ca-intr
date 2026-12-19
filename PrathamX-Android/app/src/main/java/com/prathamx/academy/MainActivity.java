package com.prathamx.academy;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.webkit.WebViewAssetLoader;

public class MainActivity extends Activity {

    /**
     * "" (khali) = app index.html ko APK ke andar se chalata hai (offline-ready, par update ke liye naya APK chahiye).
     * Agar aapki site hosted hai to yahan uska URL daalo, jaise "https://yoursite.com/" — tab APK hamesha latest site kholega
     * (referral/QR links bhi sahi domain ke honge). Recommended agar site pehle se hosted hai.
     */
    static final String HOSTED_URL = "";

    private static final String ASSET_HOST = "appassets.androidx.com";
    private WebView web;
    private FrameLayout root;
    private View customView;
    private WebChromeClient.CustomViewCallback customCb;
    private ValueCallback<Uri[]> fileCb;
    private PermissionRequest pendingPerm;
    private BioBridge bio;
    private GoogleBridge gbridge;
    private String bioJs;
    private static final int REQ_FILE = 11, REQ_CAM = 12;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.parseColor("#080A1C"));
        getWindow().setNavigationBarColor(Color.parseColor("#080A1C"));
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#080A1C"));
        Ota.guard(this);          // pichhla OTA page fail hua ho to bundled page par wapas
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUserAgentString(s.getUserAgentString() + " PrathamXApp/5.2");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setBackgroundColor(Color.parseColor("#080A1C"));

        // Study Timer (iframe) isse native lock chalata hai: window.PrathamLock
        web.addJavascriptInterface(new LockBridge(this), "PrathamLock");
        bio = new BioBridge(this, web);
        web.addJavascriptInterface(bio, "PrathamBio");
        web.addJavascriptInterface(new NotifyBridge(this), "PrathamNotify");
        gbridge = new GoogleBridge(this, web);
        web.addJavascriptInterface(gbridge, "PrathamGoogle");
        web.addJavascriptInterface(new VideoFixBridge(this, web), "PrathamVideoFix");
        Reminders.scheduleNext(this);   // har launch par timetable alarm dobara pakka karo
        Reminders.scheduleExam(this);  // exam countdown daily alarm   // phone notifications   // Fingerprint / Face (BiometricPrompt)

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .setDomain(ASSET_HOST)
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                android.net.Uri u = r.getUrl();
                if (u != null && "/assets/index.html".equals(u.getPath())) {
                    java.io.InputStream oi = Ota.open(MainActivity.this, "index.html");
                    if (oi != null) return new WebResourceResponse("text/html", "UTF-8", oi);
                }
                if (u != null && "/fixed-video".equals(u.getPath())) {
                    String id = u.getQueryParameter("id");
                    java.io.File f = VideoFixBridge.getFixedFile(id);
                    if (f != null && f.exists()) {
                        try {
                            return new WebResourceResponse(
                                "video/mp4", "UTF-8",
                                new java.io.FileInputStream(f));
                        } catch (Exception e) { /* fall through */ }
                    }
                }
                if (u != null && "/enc-video".equals(u.getPath()) && PxCrypt.src != null) {
                    try {
                        long total = PxCrypt.plainSize();
                        long start = 0, end = total - 1; boolean part = false;
                        String rg = r.getRequestHeaders().get("Range");
                        if (rg != null && rg.startsWith("bytes=")) {
                            String[] pr = rg.substring(6).split("-", 2);
                            if (!pr[0].isEmpty()) start = Long.parseLong(pr[0]);
                            if (pr.length > 1 && !pr[1].isEmpty()) end = Math.min(end, Long.parseLong(pr[1]));
                            part = true;
                        }
                        if (start >= total) start = 0;
                        java.io.InputStream in = PxCrypt.open(start);
                        final long want = end - start + 1;
                        java.io.InputStream lim = new java.io.FilterInputStream(in) {
                            long left = want;
                            @Override public int read() throws java.io.IOException { if (left <= 0) return -1; int b = super.read(); if (b >= 0) left--; return b; }
                            @Override public int read(byte[] b, int o, int l) throws java.io.IOException {
                                if (left <= 0) return -1;
                                int n = super.read(b, o, (int) Math.min(l, left)); if (n > 0) left -= n; return n;
                            }
                        };
                        java.util.Map<String, String> h = new java.util.HashMap<>();
                        h.put("Accept-Ranges", "bytes");
                        h.put("Content-Length", String.valueOf(want));
                        h.put("Access-Control-Allow-Origin", "*");
                        if (part) h.put("Content-Range", "bytes " + start + "-" + end + "/" + total);
                        return new WebResourceResponse("video/mp4", null, part ? 206 : 200, part ? "Partial Content" : "OK", h, lim);
                    } catch (Exception e) { /* fall through */ }
                }
                return loader.shouldInterceptRequest(u);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return handleUrl(r.getUrl());
            }
            // Har page par px-biolock.js chalao (hosted site ho ya bundled): Face/Fingerprint + Notification fix
            @Override public void onPageFinished(WebView v, String url) {
                super.onPageFinished(v, url);
                if (bioJs == null) {
                    try {
                        java.io.InputStream in = Ota.open(MainActivity.this, "px-biolock.js");
                        if (in == null) in = getAssets().open("px-biolock.js");
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192]; int n;
                        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                        in.close();
                        bioJs = bo.toString("UTF-8");
                    } catch (Exception e) { bioJs = ""; }
                }
                if (!bioJs.isEmpty()) v.evaluateJavascript(bioJs, null);
                v.postDelayed(() -> Ota.markOk(MainActivity.this), 6000);   // page 6s chala = OTA theek hai
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(final PermissionRequest req) {
                runOnUiThread(new Runnable() { public void run() {
                    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        req.grant(req.getResources());
                    } else {
                        pendingPerm = req;
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAM);
                    }
                }});
            }
            @Override public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try { startActivityForResult(p.createIntent(), REQ_FILE); }
                catch (ActivityNotFoundException e) { fileCb = null; return false; }
                return true;
            }
            // WebView me alert/confirm/prompt default se dikhte nahi (confirm hamesha false) — admin lock ke liye zaroori
            @Override public boolean onJsAlert(WebView v, String url, String m, final android.webkit.JsResult r) {
                new AlertDialog.Builder(MainActivity.this).setMessage(m)
                    .setPositiveButton("OK", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { r.confirm(); } })
                    .setOnCancelListener(new DialogInterface.OnCancelListener() { public void onCancel(DialogInterface d) { r.cancel(); } }).show();
                return true;
            }
            @Override public boolean onJsConfirm(WebView v, String url, String m, final android.webkit.JsResult r) {
                new AlertDialog.Builder(MainActivity.this).setMessage(m)
                    .setPositiveButton("OK", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { r.confirm(); } })
                    .setNegativeButton("Cancel", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { r.cancel(); } })
                    .setOnCancelListener(new DialogInterface.OnCancelListener() { public void onCancel(DialogInterface d) { r.cancel(); } }).show();
                return true;
            }
            @Override public boolean onJsPrompt(WebView v, String url, String m, String def, final android.webkit.JsPromptResult r) {
                final android.widget.EditText et = new android.widget.EditText(MainActivity.this);
                et.setText(def == null ? "" : def);
                new AlertDialog.Builder(MainActivity.this).setMessage(m).setView(et)
                    .setPositiveButton("OK", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { r.confirm(et.getText().toString()); } })
                    .setNegativeButton("Cancel", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { r.cancel(); } })
                    .setOnCancelListener(new DialogInterface.OnCancelListener() { public void onCancel(DialogInterface d) { r.cancel(); } }).show();
                return true;
            }
            @Override public void onShowCustomView(View v, CustomViewCallback cb) {   // video fullscreen
                if (customView != null) { cb.onCustomViewHidden(); return; }
                customView = v; customCb = cb;
                root.addView(v, new FrameLayout.LayoutParams(-1, -1));
                web.setVisibility(View.GONE);
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }
            @Override public void onHideCustomView() { exitFull(); }
        });

        Ota.check(this);          // background me GitHub se naya index.html (agle launch par lagega)
        if (b == null) web.loadUrl(startUrl(getIntent()));
        else web.restoreState(b);

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 13);   // lock notice ke liye
        }
        showBlocked(getIntent());
    }

    private String startUrl(Intent i) {
        String base = HOSTED_URL.isEmpty() ? "https://" + ASSET_HOST + "/assets/index.html" : HOSTED_URL;
        Uri d = i == null ? null : i.getData();
        if (d != null && d.getQueryParameter("gj") != null) {          // group QR/invite link
            base += (base.contains("?") ? "&" : "?") + "gj=" + Uri.encode(d.getQueryParameter("gj"));
        }
        return base;
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (i.getData() != null) web.loadUrl(startUrl(i));
        showBlocked(i);
    }

    /** LockService ne blocked app se wapas laaya: notice dikhao. */
    private void showBlocked(Intent i) {
        if (i == null) return;
        String m = i.getStringExtra("blocked_msg");
        if (m == null) return;
        i.removeExtra("blocked_msg");
        new AlertDialog.Builder(this).setTitle("Study lock ON").setMessage(m)
                .setPositiveButton("Theek hai, padhta hoon", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { d.dismiss(); }
                }).show();
    }

    private boolean handleUrl(Uri u) {
        String h = u.getHost() == null ? "" : u.getHost();
        String sc = u.getScheme() == null ? "" : u.getScheme();
        if (sc.equals("https") && h.equals(ASSET_HOST)) return false;
        if (!HOSTED_URL.isEmpty() && HOSTED_URL.contains(h) && !h.isEmpty()) return false;
        if (sc.equals("about") || sc.equals("blob") || sc.equals("data") || sc.equals("javascript")) return false;
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}   // Drive/Telegram/WhatsApp/browser
        return true;
    }

    private void exitFull() {
        if (customView == null) return;
        root.removeView(customView);
        customView = null;
        web.setVisibility(View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        if (customCb != null) customCb.onCustomViewHidden();
    }

    @Override public void onBackPressed() {
        if (customView != null) { exitFull(); return; }
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (gbridge != null && gbridge.onActivityResult(req, res, data)) return;
        if (bio != null && bio.onActivityResult(req, res)) return;
        if (req == REQ_FILE && fileCb != null) {
            if (res == RESULT_OK && data != null) {
                Uri u = data.getData();
                if (u == null && data.getClipData() != null && data.getClipData().getItemCount() > 0) {
                    u = data.getClipData().getItemAt(0).getUri();
                }
                if (u != null) { VideoFixBridge.lastPickedUri = u; PxCrypt.src = PxCrypt.isPxl(this, u) ? new PxCrypt.UriSource(this, u) : null; }
            }
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fileCb = null;
        } else super.onActivityResult(req, res, data);
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        if (req == REQ_CAM && pendingPerm != null) {
            if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) pendingPerm.grant(pendingPerm.getResources());
            else pendingPerm.deny();
            pendingPerm = null;
        }
    }

    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }
    @Override protected void onPause() { super.onPause(); CookieManager.getInstance().flush(); }
    @Override protected void onDestroy() { root.removeAllViews(); web.destroy(); super.onDestroy(); }
}
