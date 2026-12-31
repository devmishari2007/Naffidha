package com.defha.naffidha;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Small edge pill («استماع / ينفّذ / تم») + floating confirm/text cards.
 * Draggable, tap to listen, long-press to hide. During execution it shows
 * the current step and an immediate stop button, then shrinks back.
 */
public final class Overlay {
    private Overlay() {}

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context appCtx;
    private static WindowManager wm;
    private static LinearLayout pill;
    private static TextView pillLabel;
    private static TextView pillStop;
    private static MicView pillMic;
    private static WindowManager.LayoutParams pillParams;
    private static View cardView;
    private static Runnable shrinkRunnable;

    public interface ConfirmCallback {
        void onResult(boolean confirmed);
    }

    public static void init(Context ctx) {
        appCtx = ctx.getApplicationContext();
        if (wm == null) {
            wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
        }
    }

    public static void onServiceConnected(Context ctx) {
        init(ctx);
        if (Prefs.pillVisible(appCtx)) showPill();
    }

    public static boolean isPillVisible() {
        return pill != null && pill.getVisibility() == View.VISIBLE;
    }

    public static boolean canDraw() {
        return appCtx != null && Settings.canDrawOverlays(appCtx);
    }

    // ---------------------------------------------------------------- pill

    public static void showPill() {
        MAIN.post(() -> {
            if (appCtx == null || !canDraw()) return;
            Prefs.setPillVisible(appCtx, true);
            if (pill != null) {
                pill.setVisibility(View.VISIBLE);
                return;
            }
            buildPill();
            try {
                wm.addView(pill, pillParams);
            } catch (Exception ignored) {
                pill = null;
            }
        });
    }

    public static void hidePill() {
        MAIN.post(() -> {
            if (appCtx != null) Prefs.setPillVisible(appCtx, false);
            removePillView();
        });
    }

    private static void removePillView() {
        if (pill != null && wm != null) {
            try { wm.removeView(pill); } catch (Exception ignored) {}
        }
        pill = null;
        pillLabel = null;
        pillStop = null;
        pillMic = null;
    }

    /** Temporarily hide for a screenshot; returns true if it was visible. */
    public static boolean hideForScreenshot() {
        final boolean[] was = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        MAIN.post(() -> {
            was[0] = pill != null && pill.getVisibility() == View.VISIBLE;
            if (pill != null) pill.setVisibility(View.INVISIBLE);
            latch.countDown();
        });
        try { latch.await(1, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return was[0];
    }

    public static void restoreAfterScreenshot(boolean wasVisible) {
        if (!wasVisible) return;
        MAIN.post(() -> {
            if (pill != null) pill.setVisibility(View.VISIBLE);
        });
    }

    private static void buildPill() {
        Context ctx = appCtx;
        pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Ui.roundedStroke(
                Color.argb(235, 27, 23, 53), Ui.VIOLET, 28, ctx));
        int padH = Ui.dp(ctx, 12);
        int padV = Ui.dp(ctx, 8);
        pill.setPadding(padH, padV, padH, padV);
        pill.setElevation(Ui.dp(ctx, 8));

        pillMic = new MicView(ctx);
        pill.addView(pillMic, new LinearLayout.LayoutParams(
                Ui.dp(ctx, 26), Ui.dp(ctx, 26)));

        pillLabel = Ui.text(ctx, "استماع", 15, Ui.TEXT);
        pillLabel.setMaxLines(2);
        pillLabel.setMaxWidth(Ui.dp(ctx, 190));
        pillLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.setMarginStart(Ui.dp(ctx, 8));
        pill.addView(pillLabel, labelLp);

        pillStop = Ui.text(ctx, "إيقاف", 14, Color.WHITE);
        pillStop.setGravity(Gravity.CENTER);
        pillStop.setBackground(Ui.rounded(Ui.RED, 16, ctx));
        pillStop.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 6), Ui.dp(ctx, 12), Ui.dp(ctx, 6));
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        stopLp.setMarginStart(Ui.dp(ctx, 10));
        pillStop.setLayoutParams(stopLp);
        pillStop.setVisibility(View.GONE);
        pillStop.setOnClickListener(v -> Executor.stop());
        pill.addView(pillStop);

        pillParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        pillParams.gravity = Gravity.TOP | Gravity.START;
        int savedX = Prefs.pillX(ctx);
        int savedY = Prefs.pillY(ctx);
        pillParams.x = savedX >= 0 ? savedX : Ui.dp(ctx, 8);
        pillParams.y = savedY >= 0 ? savedY : Ui.dp(ctx, 180);

        pill.setOnTouchListener(new PillTouch());
    }

    private static final class PillTouch implements View.OnTouchListener {
        private float downX, downY;
        private int startX, startY;
        private boolean moved;
        private boolean longPressed;
        private final Runnable longPress = () -> {
            longPressed = true;
            hidePill();
            Toast.makeText(appCtx,
                    "أخفيت الزر العائم. أظهره من داخل «نفّذها» متى أردت.",
                    Toast.LENGTH_LONG).show();
        };

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = pillParams.x;
                    startY = pillParams.y;
                    moved = false;
                    longPressed = false;
                    MAIN.postDelayed(longPress, 550);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) (e.getRawX() - downX);
                    int dy = (int) (e.getRawY() - downY);
                    if (Math.abs(dx) > 14 || Math.abs(dy) > 14) {
                        moved = true;
                        MAIN.removeCallbacks(longPress);
                        pillParams.x = Math.max(0, startX + dx);
                        pillParams.y = Math.max(0, startY + dy);
                        try { wm.updateViewLayout(pill, pillParams); }
                        catch (Exception ignored) {}
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    MAIN.removeCallbacks(longPress);
                    if (moved) {
                        Prefs.setPillPos(appCtx, pillParams.x, pillParams.y);
                    } else if (!longPressed
                            && e.getActionMasked() == MotionEvent.ACTION_UP) {
                        Executor.listen(appCtx);
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    /**
     * Live listening state: «أسمعك» with a pulsing mic, and the spoken
     * words growing in the pill as partial results arrive.
     */
    public static void setPillListening(String partialText) {
        String partial = partialText == null ? "" : partialText.trim();
        String label = partial.isEmpty()
                ? (appCtx != null && Prefs.isOffline(appCtx)
                        ? "أسمعك… تكلّم • أوفلاين" : "أسمعك… تكلّم")
                : "أسمعك: " + partial;
        setPill(label, true, Ui.CYAN);
        MAIN.post(() -> {
            if (pillMic != null) pillMic.setPulsing(true);
            if (pillLabel != null) {
                pillLabel.setMaxWidth(Ui.dp(appCtx, 240));
                pillLabel.setMaxLines(3);
            }
        });
    }

    /** Idle pill label carries the offline state honestly. */
    public static String idleLabel() {
        return appCtx != null && Prefs.isOffline(appCtx)
                ? "استماع • أوفلاين" : "استماع";
    }

    /** Pill states: listening partials, executing step, done, error. */
    public static void setPill(String label, boolean showStop, int micColor) {
        MAIN.post(() -> {
            if (pill == null) {
                if (appCtx != null && Prefs.pillVisible(appCtx) && canDraw()) {
                    showPill();
                    MAIN.postDelayed(() -> setPill(label, showStop, micColor), 120);
                }
                return;
            }
            if (shrinkRunnable != null) MAIN.removeCallbacks(shrinkRunnable);
            pill.setVisibility(View.VISIBLE);
            String shown = label == null || label.isEmpty() ? "استماع" : label;
            if (shown.length() > 90) shown = shown.substring(0, 90).trim() + "…";
            pillLabel.setText(shown);
            pillStop.setVisibility(showStop ? View.VISIBLE : View.GONE);
            pillMic.setColor(micColor);
            if (!shown.startsWith("أسمعك")) {
                pillMic.setPulsing(false);
                pillLabel.setMaxWidth(Ui.dp(appCtx, 190));
                pillLabel.setMaxLines(2);
            }
        });
    }

    /** After finishing: show «تم» briefly, then shrink to the idle pill. */
    public static void pillDone(String message) {
        setPill(message == null || message.isEmpty() ? "تم" : message, false, Ui.GREEN);
        shrinkRunnable = () -> setPill(idleLabel(), false, Ui.CYAN);
        MAIN.postDelayed(shrinkRunnable, 4000);
    }

    public static void pillError(String message) {
        setPill(message, false, Ui.RED);
        shrinkRunnable = () -> setPill(idleLabel(), false, Ui.CYAN);
        MAIN.postDelayed(shrinkRunnable, 4000);
    }

    // --------------------------------------------------------------- cards

    public static void showConfirm(String title, String message,
                                   ConfirmCallback callback) {
        showConfirm(title, message, "نفّذ", "إلغاء", callback);
    }

    public static void showConfirm(String title, String message,
                                   String okLabel, String cancelLabel,
                                   ConfirmCallback callback) {
        MAIN.post(() -> {
            if (appCtx == null || !canDraw()) {
                callback.onResult(false);
                return;
            }
            dismissCard();
            Context ctx = appCtx;
            LinearLayout card = baseCard(ctx, title, message);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

            TextView ok = Ui.primaryButton(ctx, okLabel);
            LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            okLp.setMarginEnd(Ui.dp(ctx, 10));
            ok.setLayoutParams(okLp);
            ok.setOnClickListener(v -> {
                dismissCard();
                callback.onResult(true);
            });

            TextView cancel = Ui.softButton(ctx, cancelLabel);
            cancel.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            cancel.setOnClickListener(v -> {
                dismissCard();
                callback.onResult(false);
            });

            row.addView(ok);
            row.addView(cancel);
            card.addView(Ui.spacer(ctx, 14));
            card.addView(row);
            addCard(card);
        });
    }

    /** Blocking confirm for the visual loop thread. */
    public static boolean confirmBlocking(String title, String message, long timeoutMs) {
        final boolean[] result = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        showConfirm(title, message, confirmed -> {
            result[0] = confirmed;
            latch.countDown();
        });
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {}
        dismissCard();
        return result[0];
    }

    public static void showTextCard(String title, String message) {
        MAIN.post(() -> {
            if (appCtx == null || !canDraw()) return;
            dismissCard();
            Context ctx = appCtx;
            LinearLayout card = baseCard(ctx, title, message);
            TextView close = Ui.primaryButton(ctx, "إغلاق");
            close.setOnClickListener(v -> dismissCard());
            card.addView(Ui.spacer(ctx, 14));
            card.addView(close);
            addCard(card);
        });
    }

    /** Provider error card: short message + copy-details button. */
    public static void showErrorCard(String title, String message, String detail) {
        MAIN.post(() -> {
            if (appCtx == null || !canDraw()) return;
            dismissCard();
            Context ctx = appCtx;
            LinearLayout card = baseCard(ctx, title, message);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

            TextView copy = Ui.softButton(ctx, "نسخ التفاصيل");
            LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            copyLp.setMarginEnd(Ui.dp(ctx, 10));
            copy.setLayoutParams(copyLp);
            copy.setOnClickListener(v -> Executor.copyToClipboard("تفاصيل الخطأ", detail));

            TextView close = Ui.primaryButton(ctx, "إغلاق");
            close.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            close.setOnClickListener(v -> dismissCard());

            row.addView(copy);
            row.addView(close);
            card.addView(Ui.spacer(ctx, 14));
            card.addView(row);
            addCard(card);
        });
    }

    private static LinearLayout baseCard(Context ctx, String title, String message) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.setBackground(Ui.roundedStroke(Ui.CARD, Ui.VIOLET, 20, ctx));
        int pad = Ui.dp(ctx, 18);
        card.setPadding(pad, pad, pad, pad);
        card.setElevation(Ui.dp(ctx, 12));

        TextView titleView = Ui.text(ctx, title, 18, Ui.TEXT);
        titleView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(titleView);

        ScrollView scroll = new ScrollView(ctx);
        TextView body = Ui.text(ctx, message, 15, Ui.MUTED);
        body.setLineSpacing(0, 1.25f);
        scroll.addView(body);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        scrollLp.topMargin = Ui.dp(ctx, 8);
        scroll.setLayoutParams(scrollLp);
        card.addView(scroll);
        return card;
    }

    private static void addCard(View card) {
        int width = Math.min(Ui.dp(appCtx, 340),
                appCtx.getResources().getDisplayMetrics().widthPixels - Ui.dp(appCtx, 32));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                width,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.CENTER;
        cardView = card;
        try {
            wm.addView(card, params);
        } catch (Exception ignored) {
            cardView = null;
        }
    }

    public static void dismissCard() {
        MAIN.post(() -> {
            if (cardView != null && wm != null) {
                try { wm.removeView(cardView); } catch (Exception ignored) {}
            }
            cardView = null;
        });
    }

    // -------------------------------------------------------- marker

    private static View markerView;

    /** Ring marker showing where an element/colour was found. */
    public static void showMarker(final int cx, final int cy) {
        MAIN.post(() -> {
            if (appCtx == null || !canDraw()) return;
            hideMarkerInternal();
            final int size = Ui.dp(appCtx, 72);
            markerView = new View(appCtx) {
                @Override
                protected void onDraw(Canvas canvas) {
                    Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Ui.dp(appCtx, 4));
                    paint.setColor(Ui.CYAN);
                    canvas.drawCircle(getWidth() / 2f, getHeight() / 2f,
                            getWidth() / 2f - Ui.dp(appCtx, 4), paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(getWidth() / 2f, getHeight() / 2f,
                            Ui.dp(appCtx, 5), paint);
                }
            };
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    size, size,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            params.x = cx - size / 2;
            params.y = cy - size / 2;
            try {
                wm.addView(markerView, params);
                MAIN.postDelayed(Overlay::hideMarkerInternal, 2600);
            } catch (Exception ignored) {
                markerView = null;
            }
        });
    }

    private static void hideMarkerInternal() {
        if (markerView != null && wm != null) {
            try { wm.removeView(markerView); } catch (Exception ignored) {}
        }
        markerView = null;
    }

    // -------------------------------------------------- calibration lines

    private static View linesView;

    /**
     * Optional lane/hit-line guides over the game for calibration.
     * Red/orange on purpose: the pixel engine keys on dark and
     * blue/violet tiles, so these lines never read as a tile.
     * Not touchable; the game stays playable underneath.
     */
    public static void showCalibrationLines(int lanes, float hitLineFrac) {
        MAIN.post(() -> {
            if (appCtx == null || !canDraw()) return;
            hideCalibrationLinesInternal();
            linesView = new LinesView(appCtx, lanes, hitLineFrac);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            try {
                wm.addView(linesView, params);
            } catch (Exception ignored) {
                linesView = null;
            }
        });
    }

    public static void hideCalibrationLines() {
        MAIN.post(Overlay::hideCalibrationLinesInternal);
    }

    private static void hideCalibrationLinesInternal() {
        if (linesView != null && wm != null) {
            try { wm.removeView(linesView); } catch (Exception ignored) {}
        }
        linesView = null;
    }

    private static final class LinesView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int lanes;
        private final float hitLineFrac;

        LinesView(Context ctx, int lanes, float hitLineFrac) {
            super(ctx);
            this.lanes = Math.max(1, lanes);
            this.hitLineFrac = hitLineFrac;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, w * 0.004f));
            paint.setColor(Color.argb(200, 255, 92, 92));
            for (int i = 1; i < lanes; i++) {
                float x = w * i / lanes;
                canvas.drawLine(x, 0, x, h, paint);
            }
            paint.setColor(Color.argb(235, 255, 170, 40));
            paint.setStrokeWidth(Math.max(3f, w * 0.006f));
            float hitY = h * hitLineFrac;
            canvas.drawLine(0, hitY, w, hitY, paint);
            // Lane centre dots on the hit line: where taps land.
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(235, 255, 170, 40));
            for (int i = 0; i < lanes; i++) {
                float x = w * (i + 0.5f) / lanes;
                canvas.drawCircle(x, hitY, Math.max(5f, w * 0.012f), paint);
            }
        }
    }

    // ------------------------------------------------------------- mic icon

    static final class MicView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color = Ui.CYAN;
        private boolean pulsing;

        MicView(Context ctx) {
            super(ctx);
            paint.setStyle(Paint.Style.FILL);
        }

        void setColor(int color) {
            this.color = color;
            invalidate();
        }

        /** Breathing ring while listening, so «أسمعك» feels alive. */
        void setPulsing(boolean value) {
            if (pulsing == value) return;
            pulsing = value;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (pulsing) {
                double phase = (System.currentTimeMillis() % 1100) / 1100.0;
                float ringR = (float) (Math.min(w, h) * (0.30 + 0.20 * phase));
                int alpha = (int) (170 * (1.0 - phase));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(w * 0.07f);
                paint.setColor(Color.argb(alpha,
                        Color.red(color), Color.green(color), Color.blue(color)));
                canvas.drawCircle(w * 0.5f, h * 0.46f, ringR, paint);
                paint.setStyle(Paint.Style.FILL);
                postInvalidateDelayed(50);
            }
            paint.setColor(color);
            // capsule
            canvas.drawRoundRect(w * 0.36f, h * 0.06f, w * 0.64f, h * 0.58f,
                    w * 0.14f, w * 0.14f, paint);
            // cradle arc
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(w * 0.09f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawArc(w * 0.18f, h * 0.22f, w * 0.82f, h * 0.78f,
                    0f, 180f, false, paint);
            // stem + base
            canvas.drawLine(w * 0.5f, h * 0.78f, w * 0.5f, h * 0.92f, paint);
            canvas.drawLine(w * 0.32f, h * 0.94f, w * 0.68f, h * 0.94f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }
}
