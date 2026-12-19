/*!
 * PrathamX Face / Fingerprint Lock  v1.0  (px-biolock.js)
 *
 * Ek hi file, dono jagah:
 *   - Android app (WebView): phone ka asli BiometricPrompt  (window.PrathamBio)
 *   - Laptop / PC browser  : Windows Hello via WebAuthn     (https zaroori)
 *
 * Kya karta hai:
 *   1. Admin Panel > Settings ke "Face / Fingerprint Lock" card ko khud dhoondh ke
 *      working ON / OFF / Test controls laga deta hai (purana "available nahi" message hata deta hai).
 *   2. "Face / Fingerprint se kholo" button par click ho to biometric maangta hai.
 *      Success par:  event 'pxbio:unlocked'  aur  window.pxBioLogin()  (agar page ne define kiya ho).
 *   3. Android app me website ke new Notification(...) ko asli phone notification banata hai.
 *
 * JS API:  PXBio.supported() / PXBio.reason() / PXBio.enabled() / PXBio.enable() /
 *          PXBio.disable() / PXBio.unlock()   (enable/disable/unlock Promise<boolean> dete hain)
 */
(function () {
  "use strict";
  if (window.PXBio && window.PXBio.__v) return;

  var KEY = "px_biolock_v1";
  var CARD_ATTR = "data-pxbio";

  /* ---------------- storage ---------------- */
  function load() { try { return JSON.parse(localStorage.getItem(KEY) || "null"); } catch (e) { return null; } }
  function save(v) { try { if (v) localStorage.setItem(KEY, JSON.stringify(v)); else localStorage.removeItem(KEY); } catch (e) {} }

  /* ---------------- helpers ---------------- */
  function hasNative() { return !!(window.PrathamBio && typeof window.PrathamBio.authenticate === "function"); }
  function b64(buf) { var s = "", a = new Uint8Array(buf); for (var i = 0; i < a.length; i++) s += String.fromCharCode(a[i]); return btoa(s); }
  function unb64(s) { var r = atob(s), a = new Uint8Array(r.length); for (var i = 0; i < r.length; i++) a[i] = r.charCodeAt(i); return a.buffer; }
  function rnd(n) { var a = new Uint8Array(n); (window.crypto || window.msCrypto).getRandomValues(a); return a; }

  var cbs = {};
  window.__pxBioDone = function (id, ok, m) { var f = cbs[id]; delete cbs[id]; if (f) f(!!ok, m); };
  function nativeAuth(title, sub) {
    return new Promise(function (res) {
      var id = "b" + Date.now() + Math.floor(Math.random() * 1000);
      cbs[id] = function (ok, m) { res({ ok: ok, msg: m }); };
      try { window.PrathamBio.authenticate(id, title || "PrathamX Admin", sub || ""); }
      catch (e) { delete cbs[id]; res({ ok: false, msg: String(e) }); }
    });
  }

  var uvpaa = null;   // laptop: platform authenticator available?
  function probeWeb() {
    if (uvpaa !== null) return Promise.resolve(uvpaa);
    if (!window.PublicKeyCredential || !window.PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable)
      { uvpaa = false; return Promise.resolve(false); }
    return window.PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable()
      .then(function (v) { uvpaa = !!v; return uvpaa; }, function () { uvpaa = false; return false; });
  }

  /* ---------------- core ---------------- */
  /** Promise<{ok:boolean, why:string}> */
  function check() {
    if (hasNative()) {
      var st = 3; try { st = window.PrathamBio.status(); } catch (e) {}
      if (st === 0) return Promise.resolve({ ok: true, why: "" });
      if (st === 2) return Promise.resolve({ ok: false, why: "Phone me pehle Fingerprint / Face ya Screen Lock set karo (Settings > Security)." });
      if (st === 1) return Promise.resolve({ ok: false, why: "Is phone me Fingerprint / Face hardware available nahi hai." });
      return Promise.resolve({ ok: false, why: "Biometric abhi available nahi hai. Phone ka screen lock check karo." });
    }
    if (window.isSecureContext === false)
      return Promise.resolve({ ok: false, why: "Laptop par ye https site par hi chalta hai (http / file:// par nahi)." });
    if (!window.PublicKeyCredential)
      return Promise.resolve({ ok: false, why: "Ye browser Windows Hello support nahi karta. Chrome ya Edge use karo." });
    return probeWeb().then(function (v) {
      return v ? { ok: true, why: "" }
               : { ok: false, why: "Windows Hello set karo: Settings > Accounts > Sign-in options (face / fingerprint / PIN)." };
    });
  }

  function emit(name) { try { document.dispatchEvent(new CustomEvent(name)); } catch (e) {} }

  function enable() {
    return check().then(function (c) {
      if (!c.ok) { return { ok: false, msg: c.why }; }
      if (hasNative()) {
        return nativeAuth("Admin Lock ON karo", "Fingerprint / Face se confirm karo").then(function (r) {
          if (!r.ok) return { ok: false, msg: "Confirm nahi hua: " + r.msg };
          save({ t: "native" }); return { ok: true };
        });
      }
      return navigator.credentials.create({
        publicKey: {
          challenge: rnd(32),
          rp: { name: "PrathamX Admin", id: location.hostname },
          user: { id: rnd(16), name: "prathamx-admin", displayName: "PrathamX Admin" },
          pubKeyCredParams: [{ type: "public-key", alg: -7 }, { type: "public-key", alg: -257 }],
          authenticatorSelection: { authenticatorAttachment: "platform", userVerification: "required", residentKey: "preferred" },
          timeout: 60000, attestation: "none"
        }
      }).then(function (cred) {
        save({ t: "web", id: b64(cred.rawId) }); return { ok: true };
      }, function (e) {
        return { ok: false, msg: (e && e.name === "NotAllowedError") ? "Cancel ho gaya." : ("Error: " + (e && e.message || e)) };
      });
    }).then(function (r) { if (r.ok) emit("pxbio:change"); return r; });
  }

  function unlock() {
    var s = load();
    if (!s) return Promise.resolve({ ok: false, msg: "Lock ON nahi hai." });
    if (s.t === "native") {
      if (!hasNative()) return Promise.resolve({ ok: false, msg: "Ye lock phone app me ON kiya tha. Yahan password se login karo." });
      return nativeAuth("Admin Login", "Fingerprint / Face se kholo");
    }
    if (hasNative()) return Promise.resolve({ ok: false, msg: "Ye lock laptop par ON kiya tha. Phone par password se login karke ON karo." });
    if (!window.PublicKeyCredential) return Promise.resolve({ ok: false, msg: "Browser support nahi." });
    return navigator.credentials.get({
      publicKey: {
        challenge: rnd(32), rpId: location.hostname, timeout: 60000, userVerification: "required",
        allowCredentials: [{ type: "public-key", id: unb64(s.id), transports: ["internal"] }]
      }
    }).then(function () { return { ok: true }; }, function (e) {
      return { ok: false, msg: (e && e.name === "NotAllowedError") ? "Cancel ho gaya." : ("Error: " + (e && e.message || e)) };
    });
  }

  function disable() {
    if (!load()) return Promise.resolve({ ok: true });
    return unlock().then(function (r) {
      if (!r.ok) return r;
      save(null); emit("pxbio:change"); return { ok: true };
    });
  }

  window.PXBio = {
    __v: 1,
    enabled: function () { return !!load(); },
    check: check,
    supported: function () { return check().then(function (c) { return c.ok; }); },
    reason: function () { return check().then(function (c) { return c.why; }); },
    enable: function () { return enable().then(function (r) { return r.ok; }); },
    disable: function () { return disable().then(function (r) { return r.ok; }); },
    unlock: function () { return unlock().then(function (r) { return r.ok; }); },
    _enable: enable, _disable: disable, _unlock: unlock
  };

  /* ---------------- Settings card (auto) ---------------- */
  var busy = false, rendering = false;
  var TITLE_RE = /^[^A-Za-z]*Face\s*\/\s*Fingerprint\s*Lock\s*$/i;

  function findTitle() {
    var els = document.querySelectorAll("div,span,h1,h2,h3,h4,h5,b,strong,p,label");
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      if (el.children.length > 3 || el.closest("[" + CARD_ATTR + "]")) continue;
      var t = el.textContent || "";
      if (t.length < 60 && TITLE_RE.test(t)) {
        // sabse andar wala element lo
        var inner = el.querySelector("div,span,h1,h2,h3,h4,h5,b,strong,p,label");
        if (inner && TITLE_RE.test(inner.textContent || "")) continue;
        return el;
      }
    }
    return null;
  }

  function findCard(title) {
    var n = title.parentElement, best = null, hops = 0;
    while (n && n !== document.body && hops < 6) {
      var t = n.textContent || "";
      if (t.length > 1500) break;
      if (/Password login|Windows Hello|screen lock|Har device/i.test(t)) { best = n; break; }
      n = n.parentElement; hops++;
    }
    return best || (title.parentElement && title.parentElement.parentElement) || null;
  }

  function mk(tag, css, text) {
    var e = document.createElement(tag);
    e.style.cssText = css || "";
    if (text != null) e.textContent = text;
    return e;
  }

  function render(card, title) {
    if (rendering) return; rendering = true;
    var box = card.querySelector(":scope > [" + CARD_ATTR + "-ui]");
    if (!box) {
      // purana content chhupao (title wali branch rakho)
      var keep = title; while (keep && keep.parentElement !== card) keep = keep.parentElement;
      Array.prototype.forEach.call(card.children, function (c) { if (c !== keep) { c.setAttribute(CARD_ATTR + "-hid", "1"); c.style.display = "none"; } });
      box = mk("div", "margin-top:12px");
      box.setAttribute(CARD_ATTR + "-ui", "1");
      card.appendChild(box);
    }
    // title ko saaf dikhao (kuch themes me white-on-white hota hai)
    title.style.color = "#1e1b4b"; title.style.opacity = "1";

    var on = PXBio.enabled();
    check().then(function (c) {
      box.innerHTML = "";
      var msgColor = on ? "#047857" : (c.ok ? "#1f2937" : "#b45309");
      var status = on ? "✅ Is device par ON hai" : (c.ok ? "Is device par OFF hai" : "⚠️ " + c.why);
      box.appendChild(mk("div", "font-weight:700;font-size:16px;line-height:1.4;color:" + msgColor + ";margin-bottom:6px", status));
      box.appendChild(mk("div", "font-size:13px;line-height:1.5;color:#475569;margin-bottom:12px",
        hasNative() ? "Phone ka Fingerprint / Face / Screen lock use hoga. Password login bhi chalta rahega."
                    : "Laptop par Windows Hello (face / fingerprint / PIN) chalega. Har device par ek baar ON karna hota hai. Password login bhi chalta rahega."));
      var out = mk("div", "font-size:13px;color:#b91c1c;margin-bottom:8px;min-height:0");
      var btnCss = "display:block;width:100%;min-height:46px;border-radius:12px;font-size:15px;font-weight:700;cursor:pointer;margin-top:8px;";
      function press(fn, label, btn) {
        btn.onclick = function () {
          if (busy) return; busy = true; btn.disabled = true; btn.style.opacity = ".6"; out.textContent = "";
          fn().then(function (r) {
            busy = false;
            if (r && r.ok === false && r.msg) { out.textContent = r.msg; btn.disabled = false; btn.style.opacity = "1"; }
            else render(card, title);
          });
        };
      }
      box.appendChild(out);
      if (!on) {
        var b1 = mk("button", btnCss + "border:0;background:#6c5ce7;color:#fff", "🔐 Face / Fingerprint Lock ON karo");
        if (!c.ok) { b1.disabled = true; b1.style.opacity = ".5"; }
        press(enable, "", b1); box.appendChild(b1);
      } else {
        var b2 = mk("button", btnCss + "border:2px solid #6c5ce7;background:#fff;color:#4c3fd1", "✔ Test karo");
        press(unlock, "", b2); box.appendChild(b2);
        var b3 = mk("button", btnCss + "border:1px solid #ef4444;background:#fff;color:#b91c1c", "OFF karo");
        press(disable, "", b3); box.appendChild(b3);
      }
      rendering = false;
    });
  }

  function scan() {
    if (busy || rendering) return;
    if (document.getElementById("px-admin-overlay")) return;   // is page ka apna (v51.1) admin lock already hai
    var title = findTitle(); if (!title) return;
    var card = findCard(title); if (!card) return;
    card.setAttribute(CARD_ATTR, "1");
    if (!card.querySelector(":scope > [" + CARD_ATTR + "-ui]")) render(card, title);
  }

  /* ---------------- "Face / Fingerprint se kholo" button ---------------- */
  document.addEventListener("click", function (ev) {
    var b = ev.target && ev.target.closest && ev.target.closest("button,a,[role=button],div");
    if (!b) return;
    var t = (b.textContent || "").trim();
    if (t.length > 60 || !/Face\s*\/\s*Fingerprint\s*se/i.test(t)) return;
    if (b.closest("[" + CARD_ATTR + "]")) return;
    if (document.getElementById("px-admin-overlay")) return;
    ev.preventDefault(); ev.stopImmediatePropagation();
    if (!PXBio.enabled()) { alert("Pehle password se login karo, phir Admin Panel > Settings me Face / Fingerprint Lock ON karo."); return; }
    unlock().then(function (r) {
      if (!r.ok) { if (r.msg) alert(r.msg); return; }
      emit("pxbio:unlocked");
      try { if (typeof window.pxBioLogin === "function") window.pxBioLogin(); } catch (e) {}
    });
  }, true);

  /* ---------------- Android: Notification shim ---------------- */
  try {
    if (window.PrathamNotify && typeof PrathamNotify.show === "function" && !(window.Notification && window.Notification.__px)) {
      var N = function (title, opts) { PrathamNotify.show(String(title || ""), String((opts && opts.body) || "")); };
      N.__px = true;
      N.requestPermission = function (cb) {
        return new Promise(function (res) {
          try { PrathamNotify.ask(); } catch (e) {}
          setTimeout(function () { var p = N.permission; try { cb && cb(p); } catch (e) {} res(p); }, 1200);
        });
      };
      Object.defineProperty(N, "permission", { get: function () { try { return PrathamNotify.perm(); } catch (e) { return "default"; } } });
      window.Notification = N;
    }
  } catch (e) {}

  /* ---------------- start ---------------- */
  var tm = null;
  function later() { clearTimeout(tm); tm = setTimeout(scan, 250); }
  function start() {
    scan();
    try { new MutationObserver(later).observe(document.documentElement, { childList: true, subtree: true }); } catch (e) {}
    setInterval(scan, 2000);
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start); else start();
})();
