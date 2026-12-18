package com.prathamx.academy;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Daily Timetable + Exam countdown reminders: AlarmManager se, app band ho tab bhi + phone restart ke baad bhi. */
public class Reminders {
    static final String ACTION = "com.prathamx.academy.REMIND";
    static final String ACTION_TEST = "com.prathamx.academy.REMIND_TEST";
    static final String ACTION_EXAM = "com.prathamx.academy.EXAM_COUNTDOWN";
    private static final String PREFS = "prx_rem";
    private static final String EXAM_PREFS = "prx_exam_cd";
    private static final String CH = "prx_timetable";
    private static final String CH_EXAM = "prx_exam";
    private static final long WEEK_MIN = 7L * 24 * 60;
    private static final int REQ_TT = 7001, REQ_TEST = 7002, REQ_EXAM = 7010;

    /** JS se aaya poora schedule: {pause:"YYYY-MM-DD", items:[{k, w(week-minute, Sunday 00:00 = 0), t, b}]} */
    static void save(Context c, String json) {
        try { new JSONObject(json); } catch (Exception e) { return; }
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("data", json).apply();
    }

    private static JSONObject load(Context c) {
        try { return new JSONObject(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("data", "{}")); }
        catch (Exception e) { return new JSONObject(); }
    }

    private static int weekMinute(long t) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(t);
        return (cal.get(Calendar.DAY_OF_WEEK) - 1) * 1440 + cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
    }

    /** Sabse paas ka trigger time (millis) ya 0. */
    static long nextTime(Context c) {
        try {
            JSONArray items = load(c).optJSONArray("items");
            if (items == null || items.length() == 0) return 0;
            long now = System.currentTimeMillis();
            long minStart = now - (now % 60000L);
            int cur = weekMinute(now);
            long best = Long.MAX_VALUE;
            for (int i = 0; i < items.length(); i++) {
                int w = items.getJSONObject(i).optInt("w", -1);
                if (w < 0) continue;
                long delta = ((w - cur) % WEEK_MIN + WEEK_MIN) % WEEK_MIN;
                long trig = minStart + delta * 60000L;
                if (trig <= now) trig += WEEK_MIN * 60000L;
                if (trig < best) best = trig;
            }
            return best == Long.MAX_VALUE ? 0 : best;
        } catch (Exception e) { return 0; }
    }

    /** JS ko status: {n, next, exact, notif} */
    static String info(Context c) {
        try {
            JSONArray items = load(c).optJSONArray("items");
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean exact = true;
            boolean notif = nm != null && nm.areNotificationsEnabled();
            return new JSONObject().put("n", items == null ? 0 : items.length()).put("next", nextTime(c))
                    .put("exact", exact).put("notif", notif).toString();
        } catch (Exception e) { return "{}"; }
    }

    /** setAlarmClock: Doze / screen-off / battery saver me bhi bilkul time par bajta hai. */
    private static void arm(Context c, long at, PendingIntent pi) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent show = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent spi = PendingIntent.getActivity(c, 7003, show,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        try {
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, spi), pi);
        } catch (Exception e) {
            if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.set(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    /** Test: N second baad ek notification (app band karke check karne ke liye). */
    static void testIn(Context c, int sec) {
        try {
            Intent in = new Intent(c, ReminderReceiver.class).setAction(ACTION_TEST);
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            arm(c, System.currentTimeMillis() + Math.max(5, sec) * 1000L, PendingIntent.getBroadcast(c, REQ_TEST, in, fl));
        } catch (Exception ignored) {}
    }

    static void fireTest(Context c) {
        show(c, "✅ Test notification", "Ye tab aayi jab app band tha. Timetable reminders bhi aise hi aayenge.", 9999);
    }

    /** Sabse paas wala reminder dhoondh ke ek alarm laga do. */
    static void scheduleNext(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            JSONArray items = load(c).optJSONArray("items");
            Intent in = new Intent(c, ReminderReceiver.class).setAction(ACTION);
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            if (items == null || items.length() == 0) {
                am.cancel(PendingIntent.getBroadcast(c, REQ_TT, in, fl));
                return;
            }
            long now = System.currentTimeMillis();
            long minStart = now - (now % 60000L);
            int cur = weekMinute(now);
            long best = Long.MAX_VALUE;
            for (int i = 0; i < items.length(); i++) {
                int w = items.getJSONObject(i).optInt("w", -1);
                if (w < 0) continue;
                long delta = ((w - cur) % WEEK_MIN + WEEK_MIN) % WEEK_MIN;
                long trig = minStart + delta * 60000L;
                if (trig <= now) trig += WEEK_MIN * 60000L;
                if (trig < best) best = trig;
            }
            if (best == Long.MAX_VALUE) return;
            PendingIntent pi = PendingIntent.getBroadcast(c, REQ_TT, in.putExtra("t", best), fl);
            arm(c, best, pi);
        } catch (Exception ignored) {}
    }

    /** Alarm bajne par: us minute ke saare reminders dikhao. */
    static void fire(Context c, long t) {
        try {
            if (t <= 0) return;
            JSONObject d = load(c);
            String pause = d.optString("pause", "");
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(t));
            if (!pause.isEmpty() && pause.compareTo(today) >= 0) return;
            JSONArray items = d.optJSONArray("items");
            if (items == null) return;
            int wm = weekMinute(t), n = 0;
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.getJSONObject(i);
                if (it.optInt("w", -1) != wm) continue;
                String body = it.optString("b", "");
                int st = it.optInt("st", -1);
                if (st >= 0) {
                    int cur = weekMinute(System.currentTimeMillis());
                    int rem = ((st - cur) % 10080 + 10080) % 10080;
                    if (rem > 5040) rem -= 10080;
                    String head = rem > 0 ? rem + " min baad shuru" : rem == 0 ? "Abhi shuru karo" : "Shuru ho chuka (" + (-rem) + " min pehle)";
                    body = head + it.optString("x", "");
                }
                show(c, it.optString("t", "PrathamX"), body, (int) ((t / 60000L) % 100000) * 10 + (n++ % 10));
            }
        } catch (Exception ignored) {}
    }

    private static void show(Context c, String title, String body, int id) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "Daily Timetable reminders", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Timetable ke hisab se study / break reminders");
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
        Intent i = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH) : new Notification.Builder(c);
        nb.setSmallIcon(android.R.drawable.ic_popup_reminder)
          .setContentTitle(title).setContentText(body)
          .setStyle(new Notification.BigTextStyle().bigText(body))
          .setContentIntent(pi).setAutoCancel(true)
          .setCategory(Notification.CATEGORY_REMINDER)
          .setWhen(System.currentTimeMillis()).setShowWhen(true);
        if (Build.VERSION.SDK_INT < 26) nb.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
        nm.notify(id, nb.build());
    }

    // ─── Exam countdown (roz subah notification: kitne din baaki) ───

    /**
     * JS se: {n:"Exam name", d:"YYYY-MM-DD", hour:8, plan:"optional aaj ka plan summary", on:true}
     * on:false → cancel.
     */
    static void saveExam(Context c, String json) {
        try {
            JSONObject o = new JSONObject(json);
            SharedPreferences.Editor ed = c.getSharedPreferences(EXAM_PREFS, Context.MODE_PRIVATE).edit();
            if (!o.optBoolean("on", true) || o.optString("d", "").isEmpty()) {
                ed.clear().apply();
                cancelExam(c);
                return;
            }
            ed.putString("n", o.optString("n", "Exam"));
            ed.putString("d", o.optString("d", ""));
            ed.putInt("hour", Math.max(0, Math.min(23, o.optInt("hour", 8))));
            ed.putString("plan", o.optString("plan", ""));
            ed.putBoolean("on", true);
            ed.apply();
            scheduleExam(c);
        } catch (Exception ignored) {}
    }

    static String examInfo(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences(EXAM_PREFS, Context.MODE_PRIVATE);
            if (!p.getBoolean("on", false)) return "{\"on\":false}";
            return new JSONObject()
                    .put("on", true)
                    .put("n", p.getString("n", "Exam"))
                    .put("d", p.getString("d", ""))
                    .put("hour", p.getInt("hour", 8))
                    .put("next", nextExamTime(c))
                    .toString();
        } catch (Exception e) { return "{\"on\":false}"; }
    }

    private static long nextExamTime(Context c) {
        SharedPreferences p = c.getSharedPreferences(EXAM_PREFS, Context.MODE_PRIVATE);
        if (!p.getBoolean("on", false)) return 0;
        int hour = p.getInt("hour", 8);
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.HOUR_OF_DAY, hour);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return cal.getTimeInMillis();
    }

    static void scheduleExam(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences(EXAM_PREFS, Context.MODE_PRIVATE);
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent in = new Intent(c, ReminderReceiver.class).setAction(ACTION_EXAM);
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getBroadcast(c, REQ_EXAM, in, fl);
            if (!p.getBoolean("on", false) || p.getString("d", "").isEmpty()) {
                am.cancel(pi);
                return;
            }
            // exam date ke baad band
            String d = p.getString("d", "");
            try {
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                Date exam = sdf.parse(d);
                if (exam != null) {
                    Calendar end = Calendar.getInstance();
                    end.setTime(exam);
                    end.add(Calendar.DAY_OF_YEAR, 1);
                    if (System.currentTimeMillis() >= end.getTimeInMillis()) {
                        am.cancel(pi);
                        return;
                    }
                }
            } catch (Exception ignored) {}
            long at = nextExamTime(c);
            if (at > 0) arm(c, at, pi);
        } catch (Exception ignored) {}
    }

    private static void cancelExam(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent in = new Intent(c, ReminderReceiver.class).setAction(ACTION_EXAM);
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            am.cancel(PendingIntent.getBroadcast(c, REQ_EXAM, in, fl));
        } catch (Exception ignored) {}
    }

    static void fireExam(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences(EXAM_PREFS, Context.MODE_PRIVATE);
            if (!p.getBoolean("on", false)) return;
            String name = p.getString("n", "Exam");
            String d = p.getString("d", "");
            if (d.isEmpty()) return;
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            Date exam = sdf.parse(d);
            if (exam == null) return;
            Calendar today = Calendar.getInstance();
            today.set(Calendar.HOUR_OF_DAY, 0);
            today.set(Calendar.MINUTE, 0);
            today.set(Calendar.SECOND, 0);
            today.set(Calendar.MILLISECOND, 0);
            Calendar exCal = Calendar.getInstance();
            exCal.setTime(exam);
            exCal.set(Calendar.HOUR_OF_DAY, 0);
            exCal.set(Calendar.MINUTE, 0);
            exCal.set(Calendar.SECOND, 0);
            exCal.set(Calendar.MILLISECOND, 0);
            long days = (exCal.getTimeInMillis() - today.getTimeInMillis()) / 86400000L;
            String title, body;
            if (days > 1) {
                title = "🎯 " + days + " din baaki — " + name;
                body = name + " ke liye " + days + " din bache hain. Aaj ka plan complete karo!";
            } else if (days == 1) {
                title = "⚡ Kal exam hai — " + name;
                body = "Kal " + name + " hai! Revision tight rakho, rest bhi lo.";
            } else if (days == 0) {
                title = "🔥 Aaj exam hai — " + name;
                body = "All the best! Calm raho, jo padha hai woh yaad hai.";
            } else {
                title = "✅ " + name + " ho gaya";
                body = "Exam complete. Ab result ke liye best of luck!";
            }
            String plan = p.getString("plan", "");
            if (!plan.isEmpty() && days >= 0) body = body + "\n\nAaj ka plan:\n" + plan;
            showExam(c, title, body, 7011);
        } catch (Exception ignored) {}
        // next day ke liye dobara schedule
        scheduleExam(c);
    }

    private static void showExam(Context c, String title, String body, int id) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH_EXAM, "Exam countdown", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Roz exam ke kitne din baaki hain — reminder");
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
        Intent i = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH_EXAM) : new Notification.Builder(c);
        nb.setSmallIcon(android.R.drawable.ic_popup_reminder)
          .setContentTitle(title).setContentText(body)
          .setStyle(new Notification.BigTextStyle().bigText(body))
          .setContentIntent(pi).setAutoCancel(true)
          .setCategory(Notification.CATEGORY_REMINDER)
          .setWhen(System.currentTimeMillis()).setShowWhen(true);
        if (Build.VERSION.SDK_INT < 26) nb.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
        nm.notify(id, nb.build());
    }
}
