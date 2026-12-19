package com.prathamx.academy;

import android.app.Activity;
import android.content.Intent;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;

/** Native Google Sign-In (WebView me Google login block hota hai). JS: window.PrathamGoogle.signIn() */
public class GoogleBridge {
    static final int REQ = 21;
    static final String WEB_CLIENT_ID = "950595408263-kcntheh50ghok5hcceqde1t1qv76kb23.apps.googleusercontent.com";
    private final Activity act;
    private final WebView web;
    private final GoogleSignInClient client;

    GoogleBridge(Activity a, WebView w) {
        act = a; web = w;
        GoogleSignInOptions o = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(WEB_CLIENT_ID).requestEmail().build();
        client = GoogleSignIn.getClient(a, o);
    }

    @JavascriptInterface public void signIn() {
        act.runOnUiThread(() -> client.signOut().addOnCompleteListener(t ->
                act.startActivityForResult(client.getSignInIntent(), REQ)));
    }

    /** Pehle Google se login tha to bina screen ke wapas login (session kho jaye tab). */
    @JavascriptInterface public void silent() {
        act.runOnUiThread(() -> client.silentSignIn().addOnCompleteListener(t -> {
            try {
                GoogleSignInAccount a = t.getResult(ApiException.class);
                String tk = a.getIdToken();
                send(tk == null ? "" : tk, tk == null ? "silent no token" : "");
            } catch (Exception e) { send("", "silent fail"); }
        }));
    }

    @JavascriptInterface public void signOut() { act.runOnUiThread(() -> client.signOut()); }

    boolean onActivityResult(int req, int res, Intent data) {
        if (req != REQ) return false;
        try {
            GoogleSignInAccount acc = GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException.class);
            String t = acc.getIdToken();
            send(t == null ? "" : t, t == null ? "no token" : "");
        } catch (ApiException e) {
            send("", "code " + e.getStatusCode());
        }
        return true;
    }

    private void send(String tok, String err) {
        final String js = "window.__pxGoogleResult&&window.__pxGoogleResult(" + q(tok) + "," + q(err) + ")";
        web.post(() -> web.evaluateJavascript(js, null));
    }

    private static String q(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }
}
