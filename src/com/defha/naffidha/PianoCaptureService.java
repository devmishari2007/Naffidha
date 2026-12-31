package com.defha.naffidha;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Screen-capture session for the piano player.
 *
 * Consent: Android shows its own capture dialog every session
 * (CapturePermissionActivity); this service only starts from that
 * grant. Frames are analysed in memory at reduced resolution and
 * discarded immediately — never saved, never sent anywhere. The
 * foreground notification says the session is live and carries a
 * stop action. Taps stay disarmed until Executor arms the engine
 * (after the game is open), so menus are never tapped by the player.
 */
public class PianoCaptureService extends Service {
    public static final String ACTION_START = "com.defha.naffidha.PIANO_START";
    public static final String ACTION_STOP = "com.defha.naffidha.PIANO_STOP";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String EXTRA_MODE = "mode";
    public static final String MODE_GAME = "game";
    public static final String MODE_DEMO = "demo";

    private static final String CHANNEL_ID = "naffidha_piano";
    private static final int NOTIFICATION_ID = 4711;
    /** Capture width; height follows the display aspect. Small = fast. */
    private static final int CAPTURE_WIDTH = 360;

    public interface Listener {
        void onCaptureReady(String mode);
        void onCaptureDenied(String mode);
        void onSessionStopped(long taps, long durationMs, double fps);
        void onStats(long taps, double fps);
    }

    private static volatile PianoCaptureService instance;
    private static volatile Listener listener;
    private static volatile boolean armed;

    public static void setListener(Listener value) { listener = value; }
    public static boolean isRunning() { return instance != null; }
    public static boolean isArmed() { return armed; }

    public static void arm() {
        armed = true;
        PianoCaptureService s = instance;
        if (s != null) s.engine.reset();
    }

    public static void disarm() { armed = false; }

    public static void stopSession(Context ctx) {
        armed = false;
        Intent intent = new Intent(ctx, PianoCaptureService.class);
        intent.setAction(ACTION_STOP);
        try {
            ctx.startService(intent);
        } catch (Exception ignored) {
            PianoCaptureService s = instance;
            if (s != null) s.stopSelf();
        }
    }

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread thread;
    private Handler handler;
    private PianoEngine engine;
    private String mode = MODE_GAME;
    private long startedAtMs;
    private long lastPillUpdateMs;
    private int displayW;
    private int displayH;
    private int captureW;
    private int captureH;
    private int[] pixels;
    private boolean stopping;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            finishSession();
            return START_NOT_STICKY;
        }
        if (instance != null && instance != this) {
            // One session at a time; the new grant replaces the old.
            instance.finishSession();
        }
        instance = this;
        stopping = false;
        mode = intent != null && intent.getStringExtra(EXTRA_MODE) != null
                ? intent.getStringExtra(EXTRA_MODE) : MODE_GAME;

        // Foreground first (Android 14 requires the mediaProjection
        // foreground service to be running before the projection is
        // created from the consent result).
        startForegroundNotification();

        int resultCode = intent != null
                ? intent.getIntExtra(EXTRA_RESULT_CODE, 0) : 0;
        Intent data = intent != null
                ? (Intent) intent.getParcelableExtra(EXTRA_RESULT_DATA) : null;
        if (data == null) {
            notifyDenied();
            finishSession();
            return START_NOT_STICKY;
        }
        try {
            MediaProjectionManager manager = (MediaProjectionManager)
                    getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            projection = manager.getMediaProjection(resultCode, data);
            if (projection == null) throw new IllegalStateException("no projection");
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() {
                    // User revoked capture from the system UI.
                    finishSession();
                }
            }, new Handler(getMainLooper()));
        } catch (Exception e) {
            notifyDenied();
            finishSession();
            return START_NOT_STICKY;
        }

        DisplayMetrics dm = new DisplayMetrics();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        wm.getDefaultDisplay().getRealMetrics(dm);
        displayW = dm.widthPixels;
        displayH = dm.heightPixels;
        captureW = CAPTURE_WIDTH;
        captureH = Math.max(160, (int) ((long) CAPTURE_WIDTH * displayH / displayW));
        pixels = new int[captureW * captureH];
        engine = new PianoEngine(Prefs.pianoConfig(this));
        startedAtMs = System.currentTimeMillis();

        thread = new HandlerThread("naffidha-piano");
        thread.start();
        handler = new Handler(thread.getLooper());
        imageReader = ImageReader.newInstance(captureW, captureH,
                PixelFormat.RGBA_8888, 2);
        imageReader.setOnImageAvailableListener(
                reader -> onFrame(reader), handler);
        virtualDisplay = projection.createVirtualDisplay(
                "naffidha-piano", captureW, captureH, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(), null, handler);

        if (Prefs.pianoShowLines(this)) {
            Overlay.showCalibrationLines(Prefs.pianoLanes(this),
                    Prefs.pianoHitPercent(this) / 100f);
        }
        Listener l = listener;
        if (l != null) l.onCaptureReady(mode);
        return START_NOT_STICKY;
    }

    private void onFrame(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) return;
            if (!armed) return;
            AgentService service = AgentService.get();
            if (service == null) return;
            if (!copyPixels(image)) return;
            long now = System.currentTimeMillis();
            List<PianoEngine.Event> events =
                    engine.analyze(pixels, captureW, captureH, now);
            if (!events.isEmpty()) {
                final List<AgentService.PianoTap> taps = new ArrayList<>();
                for (PianoEngine.Event e : events) {
                    taps.add(new AgentService.PianoTap(
                            (int) (e.xFrac * displayW),
                            (int) (e.yFrac * displayH),
                            e.holdMs));
                }
                int delay = events.get(0).delayMs;
                if (delay > 0) {
                    handler.postDelayed(() -> {
                        if (armed) service.pianoTaps(taps);
                    }, delay);
                } else {
                    service.pianoTaps(taps);
                }
            } else {
                service.pianoTick();
            }
            if (now - lastPillUpdateMs >= 300) {
                lastPillUpdateMs = now;
                long taps = engine.tapsFired();
                double fps = engine.measuredFps();
                Overlay.setPill("يلعب • نقرات " + taps, true, Ui.VIOLET);
                Listener l = listener;
                if (l != null) l.onStats(taps, fps);
            }
        } catch (Exception ignored) {
            // A dropped frame is fine; the next one is 16-50ms away.
        } finally {
            if (image != null) {
                try { image.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** Copy the RGBA plane into the reusable ARGB buffer. */
    private boolean copyPixels(Image image) {
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length == 0) return false;
        ByteBuffer buffer = planes[0].getBuffer();
        int pixelStride = planes[0].getPixelStride();
        int rowStride = planes[0].getRowStride();
        int w = Math.min(captureW, image.getWidth());
        int h = Math.min(captureH, image.getHeight());
        byte[] row = new byte[rowStride];
        for (int y = 0; y < h; y++) {
            buffer.position(y * rowStride);
            int toRead = Math.min(rowStride, buffer.remaining());
            buffer.get(row, 0, toRead);
            int base = y * captureW;
            for (int x = 0; x < w; x++) {
                int i = x * pixelStride;
                if (i + 2 >= row.length) break;
                int r = row[i] & 0xFF;
                int g = row[i + 1] & 0xFF;
                int b = row[i + 2] & 0xFF;
                pixels[base + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        return true;
    }

    private void notifyDenied() {
        Listener l = listener;
        if (l != null) l.onCaptureDenied(mode);
    }

    private synchronized void finishSession() {
        if (stopping) return;
        stopping = true;
        armed = false;
        long taps = engine != null ? engine.tapsFired() : 0;
        double fps = engine != null ? engine.measuredFps() : 0;
        long duration = startedAtMs > 0
                ? System.currentTimeMillis() - startedAtMs : 0;
        AgentService service = AgentService.get();
        if (service != null) service.pianoReleaseAll();
        Overlay.hideCalibrationLines();
        cleanup();
        if (instance == this) instance = null;
        Listener l = listener;
        if (l != null && startedAtMs > 0) l.onSessionStopped(taps, duration, fps);
        stopForeground(true);
        stopSelf();
    }

    private void cleanup() {
        try {
            if (virtualDisplay != null) virtualDisplay.release();
        } catch (Exception ignored) {}
        virtualDisplay = null;
        try {
            if (imageReader != null) imageReader.close();
        } catch (Exception ignored) {}
        imageReader = null;
        try {
            if (projection != null) projection.stop();
        } catch (Exception ignored) {}
        projection = null;
        if (thread != null) {
            thread.quitSafely();
            thread = null;
        }
    }

    @Override
    public void onDestroy() {
        armed = false;
        Overlay.hideCalibrationLines();
        cleanup();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private void startForegroundNotification() {
        NotificationManager nm = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "لاعب البيانو", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("جلسة لعب البيانو بموافقتك على التقاط الشاشة");
            nm.createNotificationChannel(channel);
        }
        Intent stopIntent = new Intent(this, PianoCaptureService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 7, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification notification = builder
                .setContentTitle("نفّذها يلعب البيانو")
                .setContentText("التقاط الشاشة شغال بموافقتك لهذه الجلسة فقط، "
                        + "والإطارات تُحلَّل في الذاكرة ولا تُحفظ ولا تُرسل.")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .addAction(android.R.drawable.ic_media_pause, "إيقاف اللعب",
                        stopPending)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }
}
