package com.prathamx.academy;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONObject;

/** window.PrathamBio : phone ka asli Fingerprint / Face / Screen-lock popup (Android framework API, koi extra library nahi). */
public class BioBridge {
    static final int REQ_CRED = 77;
    private final Activity act;
    private final WebView web;
    private String pendingId;

    BioBridge(Activity a, WebView w) { act = a; web = w; }

    private int auth30() {   // API 30+ : biometric ya screen lock
        return BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
    }

    private boolean secure() {
        KeyguardManager km = (KeyguardManager) act.getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    /** 0 = ready, 1 = hardware nahi, 2 = fingerprint/screen lock set nahi, 3 = baaki */
    @JavascriptInterface public int status() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                BiometricManager bm = (BiometricManager) act.getSystemService(Context.BIOMETRIC_SERVICE);
                int r = bm.canAuthenticate(auth30());
                if (r == BiometricManager.BIOMETRIC_SUCCESS) return 0;
                if (r == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE || r == BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE) return 1;
                if (r == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) return 2;
                return 3;
            }
            return secure() ? 0 : 2;   // purane phone: screen lock zaroori
        } catch (Exception e) { return 3; }
    }

    @JavascriptInterface public boolean isAvailable() { return status() == 0; }

    /** Popup kholta hai; result JS me window.__pxBioDone(id, ok, message) se aata hai. */
    @JavascriptInterface public void authenticate(final String id, final String title, final String sub) {
        act.runOnUiThread(new Runnable() { public void run() {
            try {
                if (Build.VERSION.SDK_INT < 28) { credential(id, title, sub); return; }
                BiometricPrompt.Builder b = new BiometricPrompt.Builder(act)
                        .setTitle(title == null || title.isEmpty() ? "PrathamX Admin" : title)
                        .setSubtitle(sub == null ? "" : sub);
                if (Build.VERSION.SDK_INT >= 30) {
                    b.setAllowedAuthenticators(auth30());
                } else {
                    b.setNegativeButton("Cancel", act.getMainExecutor(), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { done(id, false, "Cancel"); }
                    });
                }
                BiometricPrompt p = b.build();
                p.authenticate(new CancellationSignal(), act.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) { done(id, true, "ok"); }
                    @Override public void onAuthenticationError(int code, CharSequence m) { done(id, false, String.valueOf(m)); }
                });
            } catch (Exception e) { done(id, false, String.valueOf(e.getMessage())); }
        }});
    }

    /** Android 7 (API 24-27): screen lock (PIN/pattern/fingerprint) confirm screen. */
    @SuppressWarnings("deprecation")
    private void credential(String id, String title, String sub) {
        KeyguardManager km = (KeyguardManager) act.getSystemService(Context.KEYGUARD_SERVICE);
        Intent i = km == null ? null : km.createConfirmDeviceCredentialIntent(title, sub);
        if (i == null) { done(id, false, "Screen lock set nahi hai"); return; }
        pendingId = id;
        act.startActivityForResult(i, REQ_CRED);
    }

    /** MainActivity.onActivityResult se call hota hai. */
    boolean onActivityResult(int req, int res) {
        if (req != REQ_CRED) return false;
        if (pendingId != null) { done(pendingId, res == Activity.RESULT_OK, res == Activity.RESULT_OK ? "ok" : "Cancel"); pendingId = null; }
        return true;
    }

    private void done(String id, boolean ok, String m) {
        final String js = "window.__pxBioDone&&window.__pxBioDone(" + JSONObject.quote(id) + "," + ok + "," + JSONObject.quote(m) + ")";
        web.post(new Runnable() { public void run() { web.evaluateJavascript(js, null); }});
    }
}
