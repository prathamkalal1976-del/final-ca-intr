package com.prathamx.academy;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * .pxl lecture = "PXL1" + 16 byte IV + AES-256-CTR(ciphertext).
 * CTR seekable hai -> seek/speed sab original jaisa. Video re-encode nahi hota -> quality same.
 * Source: phone ki file (Uri) ya Google Drive (stream, download kiye bina).
 */
public class PxCrypt {
    static final int HEADER = 20;
    /** Key sirf memory me rehti hai (login ke baad Firebase se aati hai), APK/disk me nahi. */
    public static volatile String runtimeKey = null;
    /** Abhi jo lecture play ho rahi hai. */
    public static volatile Source src = null;
    /** true = normal (bina encrypt) mp4: seedha Drive se stream, key ki zaroorat nahi. */
    public static volatile boolean plain = false;

    public interface Source {
        byte[] header() throws IOException;                 // pehle 20 bytes
        long cipherSize() throws IOException;               // poori file ka size
        InputStream openAt(long cipherOffset) throws IOException;
    }

    static byte[] key() {
        String h = runtimeKey;
        if (h == null || h.length() != 64) return null;
        byte[] k = new byte[32];
        for (int i = 0; i < 32; i++) k[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return k;
    }

    // ---------- phone file ----------
    public static class UriSource implements Source {
        final Context c; final Uri u;
        public UriSource(Context c, Uri u) { this.c = c.getApplicationContext(); this.u = u; }
        public byte[] header() throws IOException {
            try (ParcelFileDescriptor p = c.getContentResolver().openFileDescriptor(u, "r");
                 FileInputStream in = new FileInputStream(p.getFileDescriptor())) {
                ByteBuffer b = ByteBuffer.allocate(HEADER);
                while (b.hasRemaining() && in.getChannel().read(b, b.position()) > 0) { }
                return b.array();
            }
        }
        public long cipherSize() throws IOException {
            try (ParcelFileDescriptor p = c.getContentResolver().openFileDescriptor(u, "r")) { return p.getStatSize(); }
        }
        public InputStream openAt(long off) throws IOException {
            final ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(u, "r");
            final FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
            fis.getChannel().position(off);
            return new InputStream() {
                public int read() throws IOException { return fis.read(); }
                public int read(byte[] b, int o, int l) throws IOException { return fis.read(b, o, l); }
                public void close() throws IOException { try { fis.close(); pfd.close(); } catch (Exception ignored) {} }
            };
        }
    }

    // ---------- Google Drive stream ----------
    public static class DriveSource implements Source {
        final String url; byte[] hdr; long size = -1;
        public DriveSource(String fileId) {
            url = "https://drive.usercontent.google.com/download?id=" + fileId + "&export=download&confirm=t";
        }
        HttpURLConnection conn(long from) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(30000);
            c.setRequestProperty("Range", "bytes=" + from + "-");
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) PrathamX");
            return c;
        }
        synchronized void probe() throws IOException {
            if (hdr != null) return;
            HttpURLConnection c = conn(0);
            int code = c.getResponseCode();
            if (code != 200 && code != 206) throw new IOException("Drive HTTP " + code);
            String ct = c.getContentType();
            if (ct != null && ct.startsWith("text/html")) throw new IOException("Drive ne file nahi di (quota/permission)");
            long total = -1;
            String cr = c.getHeaderField("Content-Range");
            if (cr != null && cr.contains("/")) { try { total = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim()); } catch (Exception ignored) {} }
            if (total < 0) total = c.getContentLengthLong();
            byte[] h = new byte[HEADER]; int n = 0;
            try (InputStream in = c.getInputStream()) {
                while (n < HEADER) { int r = in.read(h, n, HEADER - n); if (r < 0) break; n += r; }
            } finally { c.disconnect(); }
            if (n < HEADER || total <= HEADER) throw new IOException("Drive file padhi nahi gayi");
            size = total; hdr = h;
        }
        public byte[] header() throws IOException { probe(); return hdr; }
        public long cipherSize() throws IOException { probe(); return size; }
        public InputStream openAt(long off) throws IOException {
            final HttpURLConnection c = conn(off);
            int code = c.getResponseCode();
            if (code != 200 && code != 206) throw new IOException("Drive HTTP " + code);
            final InputStream in = c.getInputStream();
            if (code == 200 && off > 0) {            // server ne Range ignore kiya -> manually skip
                long left = off;
                while (left > 0) { long s = in.skip(left); if (s <= 0) break; left -= s; }
            }
            return new InputStream() {
                public int read() throws IOException { return in.read(); }
                public int read(byte[] b, int o, int l) throws IOException { return in.read(b, o, l); }
                public void close() throws IOException { try { in.close(); } catch (Exception ignored) {} c.disconnect(); }
            };
        }
    }

    public static boolean isPxl(Context c, Uri u) {
        try { byte[] h = new UriSource(c, u).header(); return h[0]=='P' && h[1]=='X' && h[2]=='L' && h[3]=='1'; }
        catch (Exception e) { return false; }
    }

    public static long plainSize() throws IOException { return plain ? src.cipherSize() : src.cipherSize() - HEADER; }

    /** Decrypted stream, plain offset `start` se shuru. */
    public static InputStream open(long start) throws Exception {
        if (plain) return src.openAt(start);
        byte[] k = key();
        if (k == null) throw new IOException("Lecture key nahi mili");
        final Source s = src;
        byte[] h = s.header();
        if (h[0]!='P' || h[1]!='X' || h[2]!='L' || h[3]!='1') throw new IOException("Ye .pxl file nahi hai");
        byte[] iv = new byte[16];
        System.arraycopy(h, 4, iv, 0, 16);
        BigInteger ctr = new BigInteger(1, iv).add(BigInteger.valueOf(start / 16));
        byte[] ivb = ctr.mod(BigInteger.ONE.shiftLeft(128)).toByteArray();
        byte[] iv2 = new byte[16];
        int n = Math.min(16, ivb.length);
        System.arraycopy(ivb, ivb.length - n, iv2, 16 - n, n);
        final Cipher ci = Cipher.getInstance("AES/CTR/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new IvParameterSpec(iv2));
        int skip = (int) (start % 16);
        if (skip > 0) ci.update(new byte[skip]);
        final InputStream raw = s.openAt(HEADER + start);

        return new InputStream() {
            final byte[] buf = new byte[64 * 1024];
            public int read() throws IOException { byte[] b = new byte[1]; return read(b, 0, 1) < 0 ? -1 : (b[0] & 0xff); }
            public int read(byte[] out, int off, int len) throws IOException {
                int r = raw.read(buf, 0, Math.min(len, buf.length));
                if (r <= 0) return -1;
                try { return ci.update(buf, 0, r, out, off); }
                catch (Exception e) { throw new IOException(e); }
            }
            public void close() throws IOException { raw.close(); }
        };
    }
}
