package com.defha.naffidha;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import java.io.File;

/**
 * Foreground download of the heavy local model — started ONLY by the
 * user's explicit button tap in the model card, never automatically.
 * Progress in the notification and via a static listener for the UI;
 * partial bytes stay visible in the model folder for resume.
 */
public class ModelDownloadService extends Service {
    public interface Listener {
        void onState(String tierName, long done, long total,
                     boolean running, String message);
    }

    private static volatile Listener listener;
    private static volatile boolean running;
    private static volatile String runningTier = "";
    private static ModelDownloader activeDownloader;

    private static final String CHANNEL_ID = "naffidha_model";
    private static final int NOTIFICATION_ID = 73;

    public static void setListener(Listener l) { listener = l; }
    public static boolean isRunning() { return running; }
    public static String runningTier() { return runningTier; }

    public static void start(Context ctx, LocalModelEngine.Tier tier) {
        Intent intent = new Intent(ctx, ModelDownloadService.class);
        intent.putExtra("tier", tier.name());
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent);
        else ctx.startService(intent);
    }

    public static void cancel() {
        ModelDownloader d = activeDownloader;
        if (d != null) d.cancel();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) return START_NOT_STICKY;
        String tierName = intent != null ? intent.getStringExtra("tier") : null;
        LocalModelEngine.Tier tier = LocalModelEngine.Tier.FAST;
        try {
            if (tierName != null) tier = LocalModelEngine.Tier.valueOf(tierName);
        } catch (Exception ignored) {}
        final LocalModelEngine.Tier chosen = tier;
        running = true;
        runningTier = chosen.name();
        startForegroundNotification(chosen, 0);
        notifyListener(chosen, 0, chosen.sizeBytes, true,
                "ينزّل نموذج «" + chosen.label + "»…");
        new Thread(() -> {
            ModelDownloader downloader = new ModelDownloader();
            activeDownloader = downloader;
            downloader.download(chosen, LocalModelEngine.modelDir(this),
                    new ModelDownloader.Progress() {
                        @Override
                        public void onProgress(long done, long total) {
                            updateNotification(chosen, done);
                            notifyListener(chosen, done, total, true,
                                    "ينزّل «" + chosen.label + "» "
                                            + LocalIntent.percent(done, total) + "٪");
                        }

                        @Override
                        public void onDone(File modelFile) {
                            finish(chosen, chosen.sizeBytes,
                                    "جاهز أوفلاين ✓ نموذج «" + chosen.label
                                            + "» اكتمل وتحققت بصمته.");
                        }

                        @Override
                        public void onError(String msg, String details) {
                            File part = LocalModelEngine.partFile(
                                    ModelDownloadService.this, chosen);
                            long have = part.isFile() ? part.length() : 0;
                            finish(chosen, have, msg
                                    + (details.isEmpty() ? "" : " (" + details + ")"));
                        }
                    });
        }, "naffidha-model-download").start();
        return START_NOT_STICKY;
    }

    private void finish(LocalModelEngine.Tier tier, long done, String message) {
        running = false;
        runningTier = "";
        activeDownloader = null;
        notifyListener(tier, done, tier.sizeBytes, false, message);
        stopForeground(true);
        stopSelf();
    }

    private void notifyListener(LocalModelEngine.Tier tier, long done,
                                long total, boolean isRunning, String msg) {
        Listener l = listener;
        if (l != null) l.onState(tier.name(), done, total, isRunning, msg);
    }

    private void startForegroundNotification(LocalModelEngine.Tier tier, long done) {
        Notification notification = buildNotification(tier, done);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification(LocalModelEngine.Tier tier, long done) {
        NotificationManager nm = (NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification(tier, done));
    }

    private Notification buildNotification(LocalModelEngine.Tier tier, long done) {
        NotificationManager nm = (NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "تنزيل النموذج المحلي",
                    NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setContentTitle("نفّذها — النموذج المحلي الثقيل")
                .setContentText("ينزّل «" + tier.label + "» "
                        + LocalIntent.percent(done, tier.sizeBytes)
                        + "٪ — لا يُنزَّل إلا بزرّك")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setProgress(100, LocalIntent.percent(done, tier.sizeBytes), false)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
