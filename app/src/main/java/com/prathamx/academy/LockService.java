package com.prathamx.academy;

import android.app.Notification;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Vibrator;
import android.telecom.TelecomManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * v58: AccessibilityService HATA diya (BHIM / JioFinance / bank apps accessibility on dekh kar band ho jaate the).
 * Ab ye ek Foreground Service hai jo UsageStatsManager se dekhta hai ki kaunsi app khuli hai, aur blocked app ho
 * to uske upar "Study lock ON" overlay (SYSTEM_ALERT_WINDOW) dikhata hai.
 *
 * Hamesha allowed: PrathamX khud, system UI, launcher, keyboard, phone/contacts (calls), permission dialogs,
 * aur UPI / payment apps (BHIM, GPay, PhonePe, Paytm, JioFinance ... — jo bhi upi:// handle karti hai).
 * Hard mode me Settings + package installer bhi block.
 *
 * NOTE: YouTube Shorts ko alag se block karna sirf Accessibility se hota tha — wo feature ab nahi hai.
 */
public class LockService extends Service {
    private static final int POLL_MS = 600;
    private static final String[] ALWAYS = {
            "android", "com.android.systemui", "com.google.android.permissioncontroller", "com.android.permissioncontroller",
            "com.android.contacts", "com.google.android.contacts", "com.samsung.android.contacts", "com.samsung.android.app.contacts",
            "com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer", "com.android.phone",
            "com.android.incallui", "com.samsung.android.incallui", "com.android.server.telecom", "com.google.android.telecom"
    };
    private static final String[] HARD_BLOCK = {
            "com.android.settings", "com.samsung.android.settings", "com.google.android.packageinstaller",
            "com.android.packageinstaller", "com.samsung.android.packageinstaller"
    };
    /** Known payment apps (iske alawa jo apps upi:// handle karti hain wo bhi automatically allowed hain). */
    private static final String[] PAY = {
            "in.org.npci.upiapp", "com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm",
            "com.dreamplug.androidapp", "com.mobikwik_new"
    };

    private final Set<String> always = new HashSet<>();
    private final Set<String> homes = new HashSet<>();
    private final Set<String> pay = new HashSet<>();

    private HandlerThread ht;
    private Handler bg, ui;
    private UsageStatsManager usm;
    private WindowManager wm;
    private View overlay;                       // sirf main thread me touch karo
    private String current;                     // bg thread: abhi foreground app
    private volatile String wanted;             // jis app ke liye overlay maanga gaya
    private long lastQuery, lastBlock;
    private volatile long suppressUntil;
    private volatile boolean destroyed;         // destroy ke baad koi pending overlay na bane

    // ---------------------------------------------------------------- start / stop helpers
    static void start(Context c) {
        try {
            Intent i = new Intent(c, LockService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Exception ignored) {}
    }

    static void stop(Context c) {
        try { c.stopService(new Intent(c, LockService.class)); } catch (Exception ignored) {}
    }

    /** Phone restart / app update ke baad lock agar abhi chal raha ho to service dobara chalu. */
    static void resumeIfActive(Context c) {
        if (LockState.isActive(c) && LockPerms.ok(c)) start(c);
    }

    // ---------------------------------------------------------------- lifecycle
    @Override public void onCreate() {
        super.onCreate();
        ui = new Handler(Looper.getMainLooper());
        ht = new HandlerThread("prx-lock");
        ht.start();
        bg = new Handler(ht.getLooper());
        usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
    }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        try {
            Notification n = LockNotice.build(this, LockState.isHard(this), LockState.end(this));
            if (Build.VERSION.SDK_INT >= 34) startForeground(LockNotice.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(LockNotice.ID, n);
        } catch (Exception e) { stopSelf(); return START_NOT_STICKY; }

        if (!LockState.isActive(this) || !LockPerms.ok(this)) { quit(); return START_NOT_STICKY; }

        bg.removeCallbacks(tick);
        bg.post(new Runnable() { @Override public void run() {
            refreshAlways();
            current = null;       // dobara usage events se foreground app dhundo
            lastQuery = 0;
        }});
        bg.post(tick);
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        destroyed = true;
        try { bg.removeCallbacksAndMessages(null); ht.quitSafely(); } catch (Exception ignored) {}
        hideNow();
        super.onDestroy();
    }

    private void quit() {
        hideNow();
        try { stopForeground(Service.STOP_FOREGROUND_REMOVE); } catch (Exception ignored) {}
        stopSelf();
    }

    // ---------------------------------------------------------------- polling (background thread)
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!LockState.isActive(LockService.this)) {
                ui.post(new Runnable() { @Override public void run() { quit(); } });
                return;
            }
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            boolean screenOn = pm == null || pm.isInteractive();       // screen off me battery bachao
            if (screenOn) { try { poll(); } catch (Exception ignored) {} }
            bg.postDelayed(this, screenOn ? POLL_MS : 2500);
        }
    };

    private final Runnable hideRun = new Runnable() { @Override public void run() { hideNow(); } };

    private void poll() {
        String fg = foreground();
        if (fg == null) return;
        if (System.currentTimeMillis() < suppressUntil) return;     // abhi PrathamX par wapas ja rahe hain
        apply(shouldBlock(fg) ? fg : null);
    }

    @SuppressWarnings("deprecation")
    private String foreground() {
        if (usm == null) return current;
        long now = System.currentTimeMillis();
        long from = (current == null || lastQuery == 0) ? now - 60L * 60 * 1000 : lastQuery - 1500;
        UsageEvents ev = usm.queryEvents(from, now);
        lastQuery = now;
        if (ev == null) return current;
        UsageEvents.Event e = new UsageEvents.Event();
        String last = null;
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) last = e.getPackageName();   // = ACTIVITY_RESUMED
        }
        if (last != null) current = last;
        return current;
    }

    private void apply(final String blocked) {
        if (blocked == null) {
            if (wanted != null) { wanted = null; ui.post(hideRun); }
            return;
        }
        if (blocked.equals(wanted)) return;
        wanted = blocked;
        countTry();
        ui.post(new Runnable() { @Override public void run() { show(blocked); } });
    }

    // ---------------------------------------------------------------- allow / block rules
    private void refreshAlways() {
        always.clear();
        homes.clear();
        pay.clear();
        for (String s : ALWAYS) always.add(s);
        always.add(getPackageName());
        for (String s : PAY) pay.add(s);
        PackageManager pm = getPackageManager();
        try {   // launcher(s)
            List<ResolveInfo> h = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
            for (ResolveInfo r : h) { always.add(r.activityInfo.packageName); homes.add(r.activityInfo.packageName); }
        } catch (Exception ignored) {}
        try {   // keyboards
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            for (InputMethodInfo i : im.getInputMethodList()) always.add(i.getPackageName());
        } catch (Exception ignored) {}
        try {   // default dialer
            TelecomManager tm = (TelecomManager) getSystemService(Context.TELECOM_SERVICE);
            String d = tm.getDefaultDialerPackage();
            if (d != null) always.add(d);
        } catch (Exception ignored) {}
        try {   // UPI / payment apps: jo bhi upi:// handle karti hai
            Intent upi = new Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay?pa=test@upi&pn=Test&cu=INR"));
            for (ResolveInfo r : pm.queryIntentActivities(upi, 0)) pay.add(r.activityInfo.packageName);
        } catch (Exception ignored) {}
    }

    /** Hard mode me koi allowed app (Phone/Contacts ke alawa) na ho to launcher/Home bhi band: user PrathamX me hi rahe. */
    private boolean onlyPrathamAllowed() {
        for (String a : LockState.allowed(this)) if (!always.contains(a)) return false;
        return true;
    }

    private static final String YT_PKG = "com.google.android.youtube";

    private boolean shouldBlock(String p) {
        if (LockState.isHard(this)) {
            for (String b : HARD_BLOCK) if (b.equals(p)) return true;
            if (homes.contains(p) && onlyPrathamAllowed()) return true;
        }
        if (YT_PKG.equals(p)) return !LockState.ytAllowed(this, p);   // YouTube sirf lecture session me
        if (always.contains(p)) return false;
        if (pay.contains(p)) return false;                 // payment apps hamesha chalengi
        if (LockState.allowed(this).contains(p)) return false;
        return true;
    }

    private void countTry() {
        long now = System.currentTimeMillis();
        if (now - lastBlock < 1500) return;       // ek hi try ko baar-baar count na karo
        lastBlock = now;
        LockState.addTry(this);
        try { ((Vibrator) getSystemService(Context.VIBRATOR_SERVICE)).vibrate(60); } catch (Exception ignored) {}
    }

    private static String left(long end) {
        long m = Math.max(1, (end - System.currentTimeMillis() + 59_999) / 60_000);
        return m >= 60 ? (m / 60) + "h " + (m % 60) + "m" : m + " min";
    }

    // ---------------------------------------------------------------- overlay (main thread)
    private void show(String pkg) {
        if (destroyed) return;
        hideNow();
        if (!LockPerms.hasOverlay(this)) { openMain(); return; }
        try {
            View v = buildOverlay(pkg);
            int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            wm.addView(v, lp);
            overlay = v;
            v.requestFocus();
        } catch (Exception e) {
            overlay = null;
            openMain();     // overlay nahi bana to seedha PrathamX kholne ki koshish
        }
    }

    private void hideNow() {
        if (overlay != null) {
            try { wm.removeView(overlay); } catch (Exception ignored) {}
            overlay = null;
        }
    }

    private void leave() {
        suppressUntil = System.currentTimeMillis() + 2500;
        wanted = null;
        hideNow();
        openMain();
    }

    private void openMain() {
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (Exception ignored) {}
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private View buildOverlay(String pkg) {
        String label = pkg;
        try {
            PackageManager pm = getPackageManager();
            label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception ignored) {}
        boolean hard = LockState.isHard(this);
        long end = LockState.end(this);
        String msg = hard
                ? label + " " + new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date(end)) + " tak nahi khulegi (" + left(end) + " baaki). Padhai karo!"
                : label + " timer chalte waqt nahi khulegi. Pehle PrathamX me Stop karo.";

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFA080A1C);
        box.setPadding(dp(28), dp(28), dp(28), dp(28));
        box.setClickable(true);                        // touch peeche ki app tak na jaye
        box.setFocusableInTouchMode(true);
        box.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, KeyEvent e) {
                if (code == KeyEvent.KEYCODE_BACK) { if (e.getAction() == KeyEvent.ACTION_UP) leave(); return true; }
                return false;
            }
        });

        box.addView(text("🔒", 54, Color.WHITE, false));
        TextView title = text("Study lock ON", 24, Color.WHITE, true);
        title.setPadding(0, dp(8), 0, dp(8));
        box.addView(title);
        TextView m = text(msg, 16, 0xFFC9CCE6, false);
        m.setPadding(0, 0, 0, dp(24));
        box.addView(m);

        Button b = new Button(this);
        b.setText("PrathamX me wapas jao");
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        GradientDrawable bgd = new GradientDrawable();
        bgd.setColor(0xFF6C5CE7);
        bgd.setCornerRadius(dp(14));
        b.setBackground(bgd);
        b.setPadding(dp(28), dp(12), dp(28), dp(12));
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { leave(); } });
        box.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return box;
    }
}
