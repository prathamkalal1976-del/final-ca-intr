package com.prathamx.academy;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Lock chalu hote hi status-bar notice: "Study lock ON — ... tak dusre apps nahi khulenge". LockService ka foreground notification bhi yahi hai. */
final class LockNotice {
    private static final String CH = "prx_lock";
    static final int ID = 5201;

    static Notification build(Context c, boolean hard, long endMs) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CH, "Study lock", NotificationManager.IMPORTANCE_LOW));
        }
        String text = hard
                ? "Dusre apps " + new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date(endMs)) + " tak nahi khulenge"
                : "Timer chalte waqt dusre apps nahi khulenge. Pehle PrathamX me Stop karo.";
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent open = PendingIntent.getActivity(c, 0,
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH) : new Notification.Builder(c);
        b.setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("🔒 Study lock ON")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        return b.build();
    }

    static void hide(Context c) {
        try { ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(ID); } catch (Exception ignored) {}
    }
}
