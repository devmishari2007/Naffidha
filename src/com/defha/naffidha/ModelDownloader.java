package com.defha.naffidha;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Model download: manual only, by the user's own button tap, never
 * automatic. Resumes from the visible .part bytes, never deletes
 * partial bytes on failure, and only accepts the model after exact
 * size + SHA-256 match.
 */
public final class ModelDownloader {
    public interface Progress {
        void onProgress(long doneBytes, long totalBytes);
        void onDone(File modelFile);
        void onError(String arabicMessage, String details);
    }

    private volatile boolean cancelled;

    public void cancel() { cancelled = true; }

    /** Blocking; call off the main thread. Size shown to user before. */
    public void download(LocalModelEngine.Tier tier, File dir, Progress cb) {
        cancelled = false;
        try {
            if (!dir.exists() && !dir.mkdirs()) {
                throw new Exception("تعذّر إنشاء مجلد النماذج");
            }
            File part = new File(dir, tier.fileName + ".part");
            File dest = new File(dir, tier.fileName);
            if (dest.isFile() && dest.length() == tier.sizeBytes
                    && sha256(dest).equals(tier.sha256)) {
                cb.onDone(dest);
                return;
            }
            long have = part.isFile() ? part.length() : 0;
            if (have > tier.sizeBytes) have = 0;
            if (have == tier.sizeBytes) {
                // Complete part from an earlier run: verify, don't refetch.
                if (sha256(part).equals(tier.sha256)) {
                    if (dest.exists() && !dest.delete()) {
                        throw new Exception("تعذّر استبدال النموذج القديم");
                    }
                    if (!part.renameTo(dest)) {
                        throw new Exception("تعذّر نقل النموذج لمكانه");
                    }
                    cb.onDone(dest);
                    return;
                }
                have = 0;
            }
            HttpURLConnection c = (HttpURLConnection)
                    new URL(tier.url).openConnection();
            c.setConnectTimeout(30_000);
            c.setReadTimeout(60_000);
            if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
            int code = c.getResponseCode();
            boolean append = have > 0
                    && code == HttpURLConnection.HTTP_PARTIAL;
            if (!append) have = 0;
            if (code != HttpURLConnection.HTTP_OK && !append) {
                throw new Exception("رد الخادم " + code);
            }
            try (InputStream in = c.getInputStream();
                 FileOutputStream out = new FileOutputStream(part, append)) {
                byte[] buf = new byte[1 << 16];
                long done = have;
                long lastReport = 0;
                int r;
                while (!cancelled && (r = in.read(buf)) > 0) {
                    out.write(buf, 0, r);
                    done += r;
                    if (done - lastReport >= 4_000_000 || done == tier.sizeBytes) {
                        lastReport = done;
                        cb.onProgress(done, tier.sizeBytes);
                    }
                }
            }
            if (cancelled) {
                cb.onError("أُوقف التنزيل، والجزء المنزّل محفوظ للاستكمال", "");
                return;
            }
            if (part.length() != tier.sizeBytes) {
                throw new Exception("الحجم غير مكتمل: " + part.length()
                        + " من " + tier.sizeBytes);
            }
            cb.onProgress(tier.sizeBytes, tier.sizeBytes);
            String hash = sha256(part);
            if (!hash.equals(tier.sha256)) {
                throw new Exception("بصمة SHA-256 لا تطابق الأصل، لن يُعتمد الملف");
            }
            if (dest.exists() && !dest.delete()) {
                throw new Exception("تعذّر استبدال النموذج القديم");
            }
            if (!part.renameTo(dest)) {
                throw new Exception("تعذّر نقل النموذج لمكانه");
            }
            cb.onDone(dest);
        } catch (Exception e) {
            cb.onError("فشل تنزيل النموذج، والجزء المنزّل محفوظ للاستكمال",
                    String.valueOf(e.getMessage()));
        }
    }

    public static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
