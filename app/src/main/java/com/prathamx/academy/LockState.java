package com.prathamx.academy;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashSet;
import java.util.Set;

/** Lock ki state SharedPreferences me, taaki LockService aur WebView dono padh sakein. */
final class LockState {
    private static final String P = "prx_lock";
    private static final long NORMAL_CAP_MS = 3L * 60 * 60 * 1000;   // Normal mode max 3 ghante (safety)
    private static final long HARD_CAP_MS = 12L * 60 * 60 * 1000;    // Hard mode max 12 ghante (safety)

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences(P, Context.MODE_PRIVATE); }

    static void set(Context c, Set<String> allowed, boolean hard, long endMs) {
        long now = System.currentTimeMillis();
        long end = hard ? Math.min(Math.max(endMs, now + 60_000), now + HARD_CAP_MS) : now + NORMAL_CAP_MS;
        sp(c).edit().putBoolean("on", true).putBoolean("hard", hard).putLong("end", end)
                .putStringSet("allowed", allowed).putInt("tries", 0).apply();
    }

    static void clear(Context c) { sp(c).edit().putBoolean("on", false).apply(); }

    static boolean isActive(Context c) {
        SharedPreferences s = sp(c);
        if (!s.getBoolean("on", false)) return false;
        if (System.currentTimeMillis() >= s.getLong("end", 0)) { clear(c); return false; }
        return true;
    }

    static long end(Context c) { return sp(c).getLong("end", 0); }
    static boolean isHard(Context c) { return sp(c).getBoolean("hard", false); }
    static Set<String> allowed(Context c) { return new HashSet<>(sp(c).getStringSet("allowed", new HashSet<String>())); }
    static int tries(Context c) { return sp(c).getInt("tries", 0); }
    static void addTry(Context c) { SharedPreferences s = sp(c); s.edit().putInt("tries", s.getInt("tries", 0) + 1).apply(); }

    /** YouTube lecture session: is package ke liye endMs tak allow. */
    static void allowYt(Context c, String pkg, long endMs) {
        sp(c).edit().putString("yt_pkg", pkg).putLong("yt_end", endMs).apply();
    }
    static boolean ytAllowed(Context c, String pkg) {
        SharedPreferences s = sp(c);
        return pkg.equals(s.getString("yt_pkg", "")) && System.currentTimeMillis() < s.getLong("yt_end", 0);
    }
}
