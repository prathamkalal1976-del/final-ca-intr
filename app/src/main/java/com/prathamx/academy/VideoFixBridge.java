package com.prathamx.academy;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Lecture videos/audio jinki gallery/player duration galat (jaise 5s) dikhti hai,
 * unko MediaExtractor + MediaMuxer se remux karke sahi duration ke saath naya file banata hai.
 * MP3 / audio ke liye background play (screen off) bhi support.
 */
public class VideoFixBridge {
    private static final String TAG = "VideoFix";
    private final Context ctx;
    private final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** Last content URI from system file picker (MainActivity sets this). */
    public static volatile Uri lastPickedUri = null;

    /** Fixed files in cache, keyed by id for WebView intercept. */
    static final Map<String, File> FIXED = new HashMap<>();

    private PowerManager.WakeLock wakeLock;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private Object focusListener; // AudioManager.OnAudioFocusChangeListener

    public VideoFixBridge(Context ctx, WebView web) {
        this.ctx = ctx.getApplicationContext();
        this.web = web;
        try {
            audioManager = (AudioManager) this.ctx.getSystemService(Context.AUDIO_SERVICE);
        } catch (Exception ignored) {}
    }

    /** Lecture player khula ho to screenshot / screen-recording / recent-apps preview block (FLAG_SECURE). */
    @JavascriptInterface
    public void setSecure(final boolean on) {
        main.post(() -> {
            try {
                android.app.Activity a = (android.app.Activity) web.getContext();
                if (on) a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                else a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            } catch (Exception ignored) {}
        });
    }

    /**
     * Audio (MP3 etc) play karte waqt screen band hone par bhi play chalu rakhne ke liye.
     * on=true: partial wake lock + audio focus. on=false: release.
     */
    @JavascriptInterface
    public void keepPlaying(final boolean on) {
        main.post(() -> {
            try {
                if (on) {
                    // Wake lock
                    if (wakeLock == null) {
                        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                        if (pm != null) {
                            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PrathamX:AudioPlay");
                            wakeLock.setReferenceCounted(false);
                        }
                    }
                    if (wakeLock != null && !wakeLock.isHeld()) {
                        wakeLock.acquire(3 * 60 * 60 * 1000L); // max 3 hours
                    }
                    // Audio focus
                    requestAudioFocus();
                } else {
                    if (wakeLock != null && wakeLock.isHeld()) {
                        try { wakeLock.release(); } catch (Exception ignored) {}
                    }
                    abandonAudioFocus();
                }
            } catch (Exception e) {
                Log.w(TAG, "keepPlaying", e);
            }
        });
    }

    private void requestAudioFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (focusRequest == null) {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build();
                    focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(attrs)
                            .setOnAudioFocusChangeListener(i -> {})
                            .build();
                }
                audioManager.requestAudioFocus(focusRequest);
            } else {
                if (focusListener == null) {
                    focusListener = (AudioManager.OnAudioFocusChangeListener) i -> {};
                }
                audioManager.requestAudioFocus(
                        (AudioManager.OnAudioFocusChangeListener) focusListener,
                        AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Exception ignored) {}
    }

    private void abandonAudioFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest);
            } else if (focusListener != null) {
                audioManager.abandonAudioFocus((AudioManager.OnAudioFocusChangeListener) focusListener);
            }
        } catch (Exception ignored) {}
    }

    /** Drive file id (sirf letters/digits/_/-) se encrypted lecture stream karo. */
    @JavascriptInterface
    public boolean playDrive(String fileId) {
        if (fileId == null || !fileId.matches("[A-Za-z0-9_-]{10,100}")) return false;
        PxCrypt.plain = false;
        PxCrypt.src = new PxCrypt.DriveSource(fileId);
        return true;
    }

    /** enc=false: normal mp4 (encrypt nahi), seedha Drive se stream. */
    @JavascriptInterface
    public boolean playDriveMode(String fileId, boolean enc) {
        if (fileId == null || !fileId.matches("[A-Za-z0-9_-]{10,100}")) return false;
        PxCrypt.plain = !enc;
        PxCrypt.src = new PxCrypt.DriveSource(fileId);
        return true;
    }

    @JavascriptInterface
    public void setKey(String hex) { PxCrypt.runtimeKey = (hex == null) ? null : hex.trim(); }

    @JavascriptInterface
    public String getDeviceId() {
        try { return android.provider.Settings.Secure.getString(ctx.getContentResolver(), android.provider.Settings.Secure.ANDROID_ID); }
        catch (Exception e) { return ""; }
    }

    @JavascriptInterface
    public boolean hasLastUri() {
        return lastPickedUri != null;
    }

    /**
     * Background remux. JS ko callback: window.__pxVideoFixDone(ok, idOrError, durationMs)
     */
    @JavascriptInterface
    public void fixLast() {
        final Uri uri = lastPickedUri;
        if (uri == null) {
            done(false, "Pehle video/audio file choose karo (My lecture se)", 0);
            return;
        }
        new Thread(() -> {
            try {
                File out = remux(uri);
                String id = "f" + System.currentTimeMillis();
                synchronized (FIXED) {
                    // purani fixed files saaf
                    for (File f : FIXED.values()) {
                        try { f.delete(); } catch (Exception ignored) {}
                    }
                    FIXED.clear();
                    FIXED.put(id, out);
                }
                long durMs = probeDurationMs(out);
                if (durMs <= 0) durMs = probeDurationMsRetriever(out);
                done(true, id, durMs);
            } catch (Exception e) {
                Log.e(TAG, "fix failed", e);
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                done(false, msg, 0);
            }
        }, "px-videofix").start();
    }

    private void done(boolean ok, String idOrErr, long durMs) {
        final String arg = ok
                ? ("true," + jsonStr(idOrErr) + "," + durMs)
                : ("false," + jsonStr(idOrErr) + ",0");
        main.post(() -> {
            try {
                web.evaluateJavascript(
                        "(function(){try{if(window.__pxVideoFixDone)window.__pxVideoFixDone(" + arg + ");}catch(e){}})();",
                        null);
            } catch (Exception ignored) {}
        });
    }

    private static String jsonStr(String s) {
        if (s == null) return "\"\"";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
    }

    private File remux(Uri uri) throws IOException {
        File dir = new File(ctx.getCacheDir(), "px_fixed");
        if (!dir.exists()) dir.mkdirs();
        File out = new File(dir, "lecture_" + System.currentTimeMillis() + ".mp4");

        MediaExtractor extractor = new MediaExtractor();
        MediaMuxer muxer = null;
        try {
            extractor.setDataSource(ctx, uri, null);
            int trackCount = extractor.getTrackCount();
            if (trackCount == 0) throw new IOException("Is file me koi video/audio track nahi mili");

            muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int[] map = new int[trackCount];
            for (int i = 0; i < trackCount; i++) map[i] = -1;

            boolean any = false;
            boolean hasVideo = false;
            for (int i = 0; i < trackCount; i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    // Skip weird/unsupported codecs that crash muxer on some devices
                    if (mime.contains("unknown") || mime.contains("raw")) continue;
                    try {
                        extractor.selectTrack(i);
                        map[i] = muxer.addTrack(format);
                        any = true;
                        if (mime.startsWith("video/")) hasVideo = true;
                    } catch (Exception e) {
                        Log.w(TAG, "skip track " + i + " mime=" + mime, e);
                        map[i] = -1;
                    }
                }
            }
            if (!any) {
                throw new IOException("Video/audio track nahi mili ya support nahi (codec issue)");
            }

            muxer.start();
            // Bada buffer – high bitrate lectures ke liye
            ByteBuffer buffer = ByteBuffer.allocate(2 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            long maxPts = 0;
            int samples = 0;
            while (true) {
                info.offset = 0;
                info.size = extractor.readSampleData(buffer, 0);
                if (info.size < 0) break;
                int track = extractor.getSampleTrackIndex();
                if (track >= 0 && map[track] >= 0) {
                    long pts = extractor.getSampleTime();
                    if (pts < 0) pts = 0;
                    info.presentationTimeUs = pts;
                    if (pts > maxPts) maxPts = pts;
                    info.flags = extractor.getSampleFlags();
                    try {
                        muxer.writeSampleData(map[track], buffer, info);
                        samples++;
                    } catch (Exception e) {
                        Log.w(TAG, "writeSample skip", e);
                    }
                }
                extractor.advance();
            }

            try {
                muxer.stop();
            } catch (Exception e) {
                Log.w(TAG, "muxer.stop", e);
            }
            try {
                muxer.release();
            } catch (Exception ignored) {}
            muxer = null;

            if (!out.exists() || out.length() < 500 || samples < 5) {
                try { out.delete(); } catch (Exception ignored) {}
                throw new IOException("Fix fail – output empty/short. File corrupt ya unsupported format ho sakti hai.");
            }
            Log.i(TAG, "remux ok samples=" + samples + " maxPtsUs=" + maxPts + " size=" + out.length() + " hasVideo=" + hasVideo);
            return out;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Remux error: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()), e);
        } finally {
            try { extractor.release(); } catch (Exception ignored) {}
            if (muxer != null) {
                try { muxer.release(); } catch (Exception ignored) {}
            }
        }
    }

    private long probeDurationMs(File f) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(f.getAbsolutePath());
            long max = 0;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat fmt = ex.getTrackFormat(i);
                if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                    long d = fmt.getLong(MediaFormat.KEY_DURATION);
                    if (d > max) max = d;
                }
            }
            return max / 1000; // us -> ms
        } catch (Exception e) {
            return 0;
        } finally {
            try { ex.release(); } catch (Exception ignored) {}
        }
    }

    private long probeDurationMsRetriever(File f) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) return Long.parseLong(d);
        } catch (Exception ignored) {
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
        return 0;
    }

    /** Serve fixed file bytes for WebView intercept. */
    public static byte[] readFixed(String id) {
        File f;
        synchronized (FIXED) {
            f = FIXED.get(id);
        }
        if (f == null || !f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            return buf;
        } catch (Exception e) {
            return null;
        }
    }

    public static File getFixedFile(String id) {
        synchronized (FIXED) {
            return FIXED.get(id);
        }
    }
}
