package com.prathamx.academy;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.webkit.JavascriptInterface;

/** window.PrathamNotify : website ke new Notification(...) ko asli Android notification bana deta hai. */
public class NotifyBridge {
    private static final String CH = "prx_updates";
    private final Activity act;

    NotifyBridge(Activity a) { act = a; }

    /** "granted" / "default" (poochna baaki) / "denied" */
    @JavascriptInterface public String perm() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return "granted";
            return act.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) ? "default" : "default";
        }
        NotificationManager nm = (NotificationManager) act.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm != null && nm.areNotificationsEnabled() ? "granted" : "denied";
    }

    @JavascriptInterface public void ask() {
        if (Build.VERSION.SDK_INT >= 33 && act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            act.runOnUiThread(new Runnable() { public void run() {
                act.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 13);
            }});
        }
    }

    /** Daily Timetable: poora weekly schedule (JSON) save karke alarm laga deta hai. */
    @JavascriptInterface public void setReminders(String json) {
        Reminders.save(act, json);
        Reminders.scheduleNext(act);
    }

    @JavascriptInterface public void testIn(int sec) { Reminders.testIn(act, sec); }

    @JavascriptInterface public String remInfo() { return Reminders.info(act); }

    /** Battery optimization se bahar nikalne ka popup (alarm / notification on time aaye). */
    @JavascriptInterface public void batterySettings() {
        act.runOnUiThread(new Runnable() { public void run() {
            try {
                android.os.PowerManager pm = (android.os.PowerManager) act.getSystemService(Context.POWER_SERVICE);
                if (Build.VERSION.SDK_INT >= 23 && pm != null && !pm.isIgnoringBatteryOptimizations(act.getPackageName())) {
                    act.startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:" + act.getPackageName())));
                } else {
                    act.startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            } catch (Exception e) {
                try { act.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + act.getPackageName()))); } catch (Exception ignored) {}
            }
        }});
    }

    /** Exact time par alarm allowed hai? (Android 12+ me "Alarms & reminders" permission) */
    @JavascriptInterface public boolean exactOk() {
        return true;   // setAlarmClock use hota hai: permission ki zaroorat nahi
    }

    @JavascriptInterface public void openExactSettings() {
        if (Build.VERSION.SDK_INT < 31) return;
        act.runOnUiThread(new Runnable() { public void run() {
            try {
                act.startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        android.net.Uri.parse("package:" + act.getPackageName())));
            } catch (Exception ignored) {}
        }});
    }

    @JavascriptInterface public void show(String title, String body) {
        try {
            NotificationManager nm = (NotificationManager) act.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CH, "PrathamX updates", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Announcements, live class aur study reminders");
                nm.createNotificationChannel(ch);
            }
            Intent i = new Intent(act, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(act, 0, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            String t = title == null || title.isEmpty() ? "PrathamX" : title;
            String b = body == null ? "" : body;
            Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(act, CH) : new Notification.Builder(act);
            nb.setSmallIcon(android.R.drawable.stat_notify_chat)
              .setContentTitle(t).setContentText(b)
              .setStyle(new Notification.BigTextStyle().bigText(b))
              .setContentIntent(pi).setAutoCancel(true);
            if (Build.VERSION.SDK_INT < 26) nb.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
            nm.notify((int) (System.currentTimeMillis() & 0x7fffffff), nb.build());
        } catch (Exception ignored) {}
    }

    /** Exam countdown: roz subah notification — kitne din baaki. JSON: {n,d,hour,plan,on} */
    @JavascriptInterface public void setExam(String json) {
        Reminders.saveExam(act, json);
    }

    @JavascriptInterface public String examInfo() { return Reminders.examInfo(act); }

    /** Exam countdown test: turant ek notification (din count ke saath). */
    @JavascriptInterface public void testExam() {
        Reminders.fireExam(act);
    }

}
