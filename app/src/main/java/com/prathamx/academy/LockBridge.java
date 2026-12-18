package com.prathamx.academy;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Base64;
import android.provider.Settings;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** window.PrathamLock — Study Timer (JS) isi se native lock ko control karta hai. */
public class LockBridge {
    private final Context ctx;
    LockBridge(Context c) { ctx = c.getApplicationContext(); }

    /** Lock ke liye dono permission (Usage access + Display over other apps) mil chuki hain? */
    @JavascriptInterface public boolean isEnabled() { return LockPerms.ok(ctx); }
    @JavascriptInterface public boolean hasUsage() { return LockPerms.hasUsage(ctx); }
    @JavascriptInterface public boolean hasOverlay() { return LockPerms.hasOverlay(ctx); }

    /** Purana naam (Accessibility hata diya gaya) — ab Usage access khulta hai. */
    @JavascriptInterface public void openAccessibility() { openUsageAccess(); }

    @JavascriptInterface public void openUsageAccess() {
        Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:" + ctx.getPackageName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { ctx.startActivity(i); }
        catch (Exception e) { ctx.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
    }

    @JavascriptInterface public void openOverlay() {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.getPackageName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { ctx.startActivity(i); }
        catch (Exception e) { ctx.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
    }

    @JavascriptInterface public void openAppInfo() {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.getPackageName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    /** allowedJson = ["org.telegram.messenger", ...]; endMs = Hard mode ka end time (ms since epoch) */
    @JavascriptInterface public void setLock(String allowedJson, boolean hard, double endMs) {
        Set<String> set = new HashSet<>();
        try { JSONArray a = new JSONArray(allowedJson); for (int i = 0; i < a.length(); i++) set.add(a.getString(i)); }
        catch (Exception ignored) {}
        LockState.set(ctx, set, hard, (long) endMs);
        LockService.start(ctx);     // foreground service: UsageStats se app dekhta hai + overlay dikhata hai
    }

    @JavascriptInterface public void clear() { LockState.clear(ctx); LockService.stop(ctx); LockNotice.hide(ctx); }

    /** Asli hosted site URL (referral / invite link ke liye). Khali ho to JS apna origin use karega. */
    @JavascriptInterface public String getSiteUrl() { return MainActivity.HOSTED_URL; }
    @JavascriptInterface public boolean isLocked() { return LockState.isActive(ctx); }
    @JavascriptInterface public int getTries() { return LockState.tries(ctx); }

    /** Installed launcher apps with REAL icons: [{"n":"Telegram","p":"org.telegram.messenger","i":"<base64 png>"}, ...] */
    @JavascriptInterface public String getApps() {
        PackageManager pm = ctx.getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> l = pm.queryIntentActivities(q, 0);
        final List<ResolveInfo> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo r : l) {
            String p = r.activityInfo.packageName;
            if (p.equals(ctx.getPackageName()) || !seen.add(p)) continue;
            out.add(r);
        }
        final PackageManager fpm = pm;
        Collections.sort(out, new Comparator<ResolveInfo>() {
            public int compare(ResolveInfo a, ResolveInfo b) {
                return String.valueOf(a.loadLabel(fpm)).compareToIgnoreCase(String.valueOf(b.loadLabel(fpm)));
            }
        });
        JSONArray arr = new JSONArray();
        for (ResolveInfo r : out) {
            try {
                arr.put(new JSONObject().put("n", String.valueOf(r.loadLabel(pm))).put("p", r.activityInfo.packageName)
                        .put("i", iconB64(r.loadIcon(pm))));
            } catch (Exception ignored) {}
        }
        return arr.toString();
    }

    private static String iconB64(Drawable d) {
        try {
            int sz = 96;
            Bitmap bm;
            if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) {
                bm = Bitmap.createScaledBitmap(((BitmapDrawable) d).getBitmap(), sz, sz, true);
            } else {
                bm = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bm);
                d.setBounds(0, 0, sz, sz);
                d.draw(c);
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            bm.compress(Bitmap.CompressFormat.PNG, 100, bo);
            return Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) { return ""; }
    }

    /** JS: lecture session end time (ms) tak YouTube khula. 0 bhejo to band. */
    @JavascriptInterface public void allowYt(double endMs) {
        LockState.allowYt(ctx, "com.google.android.youtube", (long) endMs);
    }

    /** JS: YouTube link se lecture ki length (seconds). Fail hone par -1. */
    @JavascriptInterface public int ytSeconds(String link) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?:v=|youtu\\.be/|shorts/|embed/)([A-Za-z0-9_-]{11})").matcher(link == null ? "" : link);
            if (!m.find()) return -1;
            java.net.HttpURLConnection con = (java.net.HttpURLConnection)
                    new java.net.URL("https://www.youtube.com/watch?v=" + m.group(1)).openConnection();
            con.setConnectTimeout(8000);
            con.setReadTimeout(8000);
            con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(con.getInputStream(), "UTF-8"));
            java.util.regex.Pattern lp = java.util.regex.Pattern.compile("\"lengthSeconds\":\"(\\d+)\"");
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while (sb.length() < 1500000 && (n = r.read(buf)) > 0) {
                sb.append(buf, 0, n);
                java.util.regex.Matcher lm = lp.matcher(sb);
                if (lm.find()) { r.close(); con.disconnect(); return Integer.parseInt(lm.group(1)); }
            }
            r.close();
            con.disconnect();
        } catch (Exception ignored) {}
        return -1;
    }
}
