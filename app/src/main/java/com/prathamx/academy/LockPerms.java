package com.prathamx.academy;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;

/** Lock ke liye 2 permission: Usage access (kaunsi app khuli hai) + Display over other apps (lock screen dikhane ke liye). */
final class LockPerms {
    private LockPerms() {}

    @SuppressWarnings("deprecation")
    static boolean hasUsage(Context c) {
        try {
            AppOpsManager a = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int mode = Build.VERSION.SDK_INT >= 29
                    ? a.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName())
                    : a.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            if (mode == AppOpsManager.MODE_DEFAULT) {
                return c.checkCallingOrSelfPermission("android.permission.PACKAGE_USAGE_STATS") == PackageManager.PERMISSION_GRANTED;
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) { return false; }
    }

    static boolean hasOverlay(Context c) {
        try { return Settings.canDrawOverlays(c); } catch (Exception e) { return false; }
    }

    static boolean ok(Context c) { return hasUsage(c) && hasOverlay(c); }
}
