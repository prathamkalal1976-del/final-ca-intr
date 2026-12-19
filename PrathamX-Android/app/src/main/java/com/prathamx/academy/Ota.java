package com.prathamx.academy;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Over-the-air update: index.html / px-biolock.js GitHub se apne aap aate hain (naya APK install kiye bina).
 * Naya version app ke agle khulne par dikhta hai. Java/native badlav ke liye APK abhi bhi chahiye.
 * Safety: agar naya page chala nahi (6s ke andar OK mark nahi hua) to agli baar purana bundled page wapas.
 */
public class Ota {
    static final String[] FILES = {"index.html", "px-biolock.js"};

    static SharedPreferences sp(Context c) { return c.getSharedPreferences("px_ota", Context.MODE_PRIVATE); }
    static File dir(Context c) { File d = new File(c.getFilesDir(), "ota"); d.mkdirs(); return d; }

    public static InputStream open(Context c, String name) {
        try {
            File f = new File(dir(c), name);
            return f.exists() ? new FileInputStream(f) : null;
        } catch (Exception e) { return null; }
    }

    static void wipe(Context c) {
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) f.delete();
        sp(c).edit().clear().apply();
    }

    /** Start par: naya APK aaya ya pichhli baar page chala nahi -> OTA cache saaf. */
    public static void guard(Context c) {
        SharedPreferences p = sp(c);
        if (p.getBoolean("pending", false) || p.getInt("apk", -1) != BuildConfig.VERSION_CODE) wipe(c);
        sp(c).edit().putBoolean("pending", true).putInt("apk", BuildConfig.VERSION_CODE).apply();
    }

    public static void markOk(Context c) { sp(c).edit().putBoolean("pending", false).apply(); }

    public static void check(final Context ctx) {
        final Context c = ctx.getApplicationContext();
        final String base = BuildConfig.OTA_BASE;
        if (base == null || base.isEmpty()) return;
        new Thread(() -> {
            for (String n : FILES) { try { fetch(c, base + "/" + n, n); } catch (Exception ignored) { } }
        }).start();
    }

    static void fetch(Context c, String url, String name) throws Exception {
        SharedPreferences p = sp(c);
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000); h.setReadTimeout(30000);
        String et = p.getString("etag_" + name, null);
        if (et != null && new File(dir(c), name).exists()) h.setRequestProperty("If-None-Match", et);
        int code = h.getResponseCode();
        if (code != 200) { h.disconnect(); return; }          // 304 = same, 404 = repo private / file nahi
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = h.getInputStream()) {
            byte[] b = new byte[16384]; int n;
            while ((n = in.read(b)) > 0) { bo.write(b, 0, n); if (bo.size() > 16 * 1024 * 1024) return; }
        } finally { h.disconnect(); }
        byte[] data = bo.toByteArray();
        String head = new String(data, "UTF-8");
        boolean ok = name.endsWith(".html")
                ? (data.length > 200000 && head.contains("</html>") && head.contains("PrathamX"))
                : data.length > 1000;
        if (!ok) return;                                       // adhoori/galat file apply nahi hogi
        File tmp = new File(dir(c), name + ".tmp");
        try (FileOutputStream fo = new FileOutputStream(tmp)) { fo.write(data); }
        File dst = new File(dir(c), name);
        if (dst.exists()) dst.delete();
        if (tmp.renameTo(dst)) {
            String ne = h.getHeaderField("ETag");
            p.edit().putString("etag_" + name, ne).apply();
        }
    }
}
