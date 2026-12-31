package com.defha.naffidha;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * «شاشة العرض والتدريب»: our own piano-tiles game, drawn here, that
 * the same pixel engine plays from the screen's pixels — it has no
 * knowledge of tile positions. This is the showpiece: press
 * «العب عني», grant the capture consent, and watch it play itself.
 * Manual touch play works too, with the same scoring.
 */
public class PianoDemoActivity extends Activity {
    private static PianoDemoActivity instance;
    private GameView game;
    private TextView scoreView;
    private TextView statsView;
    private TextView autoButton;
    private boolean autoMode;

    // ---------------------------------------------------- static callbacks

    public static void onCaptureReady() {
        PianoDemoActivity a = instance;
        if (a != null) a.runOnUiThread(a::beginAutoCountdown);
    }

    public static void onCaptureDenied() {
        PianoDemoActivity a = instance;
        if (a != null) a.runOnUiThread(() -> {
            a.autoMode = false;
            a.refreshAutoButton();
            Toast.makeText(a, "ألغيت إذن التقاط الشاشة، فما لعبت عنك.",
                    Toast.LENGTH_LONG).show();
        });
    }

    public static void onPianoStats(long taps, double fps) {
        PianoDemoActivity a = instance;
        if (a != null && a.statsView != null) {
            a.runOnUiThread(() -> a.statsView.setText(
                    "نقرات المحرك: " + taps
                            + (fps > 0 ? " • " + String.format(
                                    java.util.Locale.ROOT, "%.0f", fps)
                                    + " إطار/ثانية" : "")));
        }
    }

    public static void onSessionStopped(long taps, long durationMs, double fps) {
        PianoDemoActivity a = instance;
        if (a != null) a.runOnUiThread(() -> {
            if (a.autoMode) {
                a.autoMode = false;
                a.game.pauseGame();
                a.refreshAutoButton();
            }
        });
    }

    // ------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        instance = this;
        Executor.init(this);

        FrameLayout root = new FrameLayout(this);
        game = new GameView(this);
        root.addView(game, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        top.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 8));
        top.setBackgroundColor(Color.argb(210, 27, 23, 53));

        TextView title = Ui.text(this, "عرض البيانو — يلعب من البكسلات", 18, Ui.TEXT);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        top.addView(title);

        scoreView = Ui.text(this, "النقاط 0 • فاتت 0", 16, Ui.CYAN);
        top.addView(scoreView);
        statsView = Ui.text(this,
                "المحرك لا يعرف مواضع البلاطات؛ يراها كما تراها عينك.",
                13, Ui.MUTED);
        top.addView(statsView);
        top.addView(Ui.spacer(this, 8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        autoButton = Ui.primaryButton(this, "العب عني");
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f);
        autoLp.setMarginEnd(Ui.dp(this, 8));
        autoButton.setLayoutParams(autoLp);
        autoButton.setOnClickListener(v -> toggleAuto());
        row.addView(autoButton);

        TextView manual = Ui.softButton(this, "ألعب بنفسي");
        LinearLayout.LayoutParams manualLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        manualLp.setMarginEnd(Ui.dp(this, 8));
        manual.setLayoutParams(manualLp);
        manual.setOnClickListener(v -> {
            if (PianoCaptureService.isRunning()) {
                PianoCaptureService.stopSession(this);
            }
            autoMode = false;
            refreshAutoButton();
            game.startCountdown();
        });
        row.addView(manual);

        TextView back = Ui.softButton(this, "رجوع");
        back.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f));
        back.setOnClickListener(v -> finish());
        row.addView(back);

        top.addView(row);
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        root.addView(top, topLp);

        setContentView(root);
        game.setScoreListener((score, missed, combo) -> runOnUiThread(() ->
                scoreView.setText("النقاط " + score + " • فاتت " + missed
                        + " • سلسلة " + combo)));
    }

    @Override
    protected void onDestroy() {
        if (instance == this) instance = null;
        if (autoMode && PianoCaptureService.isRunning()) {
            PianoCaptureService.stopSession(this);
        }
        game.shutdown();
        super.onDestroy();
    }

    private void toggleAuto() {
        if (autoMode || PianoCaptureService.isRunning()) {
            PianoCaptureService.stopSession(this);
            autoMode = false;
            game.pauseGame();
            refreshAutoButton();
            return;
        }
        if (!AgentService.isRunning()) {
            Toast.makeText(this,
                    "فعّل خدمة إمكانية الوصول «نفّذها» أولًا، فبدونها لا أستطيع النقر.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        autoMode = true;
        refreshAutoButton();
        statsView.setText("وافق على التقاط الشاشة لهذه الجلسة؛ "
                + "الإطارات تُحلَّل هنا ولا تُحفظ ولا تُرسل.");
        CapturePermissionActivity.request(this, PianoCaptureService.MODE_DEMO);
    }

    private void beginAutoCountdown() {
        refreshAutoButton();
        game.startCountdown();
        // Arm as play begins; countdown digits are above the hit line
        // and light-on-dark, so they never read as tiles anyway.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (autoMode && PianoCaptureService.isRunning()) {
                PianoCaptureService.arm();
                Overlay.setPill("يلعب • نقرات 0", true, Ui.VIOLET);
            }
        }, 2900);
    }

    private void refreshAutoButton() {
        autoButton.setText(autoMode ? "إيقاف اللعب" : "العب عني");
    }

    // ------------------------------------------------------------- the game

    static final class GameView extends View {
        interface ScoreListener {
            void onScore(int score, int missed, int combo);
        }

        private static final int LANES = 4;
        private static final float SHORT_H = 0.17f;
        private static final float LONG_H = 0.40f;

        private static final class Tile {
            int lane;
            float top;          // fraction of height, may be negative
            float height;
            boolean isLong;
            boolean hit;
            boolean holding;
            boolean counted;
            long hitAtMs;
        }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<Tile> tiles = new ArrayList<>();
        private final Set<Integer> pressedLanes = new HashSet<>();
        private final Random random = new Random();
        private final Handler handler = new Handler(Looper.getMainLooper());
        private ScoreListener scoreListener;

        private boolean playing;
        private boolean countdown;
        private long countdownEndsAt;
        private long lastFrameMs;
        private float distanceSinceSpawn = 1f;
        private int lastLane = -1;
        private int score;
        private int missed;
        private int combo;
        private int maxCombo;
        private long startedAtMs;

        private final Runnable frame = new Runnable() {
            @Override public void run() {
                step();
                invalidate();
                if (playing || countdown) handler.postDelayed(this, 16);
            }
        };

        GameView(Context ctx) {
            super(ctx);
            setBackgroundColor(Color.rgb(238, 240, 250));
        }

        void setScoreListener(ScoreListener listener) {
            scoreListener = listener;
        }

        void startCountdown() {
            tiles.clear();
            pressedLanes.clear();
            score = 0;
            missed = 0;
            combo = 0;
            maxCombo = 0;
            distanceSinceSpawn = 1f;
            lastLane = -1;
            countdown = true;
            playing = false;
            countdownEndsAt = System.currentTimeMillis() + 3000;
            lastFrameMs = System.currentTimeMillis();
            handler.removeCallbacks(frame);
            handler.post(frame);
            notifyScore();
        }

        void pauseGame() {
            playing = false;
            countdown = false;
            handler.removeCallbacks(frame);
            invalidate();
        }

        void shutdown() {
            handler.removeCallbacks(frame);
        }

        private float speed() {
            float level = Math.min(14, score / 120f);
            return Math.min(0.85f, 0.34f + level * 0.035f);
        }

        private void step() {
            long now = System.currentTimeMillis();
            float dt = Math.min(0.05f, (now - lastFrameMs) / 1000f);
            lastFrameMs = now;
            if (countdown) {
                if (now >= countdownEndsAt) {
                    countdown = false;
                    playing = true;
                    startedAtMs = now;
                }
                return;
            }
            if (!playing) return;

            float move = speed() * dt;
            distanceSinceSpawn += move;
            float spawnGap = Math.max(0.27f, 0.34f - score / 4000f);
            if (distanceSinceSpawn >= spawnGap) {
                spawn();
                distanceSinceSpawn = 0f;
            }

            float hitFrac = Prefs.pianoHitPercent(getContext()) / 100f;
            Iterator<Tile> it = tiles.iterator();
            while (it.hasNext()) {
                Tile t = it.next();
                t.top += move;
                if (t.isLong && !t.counted) {
                    t.holding = pressedLanes.contains(t.lane)
                            && t.top < hitFrac && t.top + t.height >= hitFrac;
                    if (t.holding && t.top + 0.10f >= hitFrac) {
                        t.counted = true;
                        t.hit = true;
                        t.hitAtMs = now;
                        score += 30;
                        combo++;
                        maxCombo = Math.max(maxCombo, combo);
                        notifyScore();
                    }
                }
                if (t.hit && now - t.hitAtMs > 160) {
                    it.remove();
                    continue;
                }
                if (!t.counted && t.top > 1.02f) {
                    missed++;
                    combo = 0;
                    notifyScore();
                    it.remove();
                }
            }
        }

        private void spawn() {
            double roll = random.nextDouble();
            if (roll < 0.16) {
                // Double tile: two lanes at once.
                int a = randomLane();
                int b = randomLane();
                if (b == a) b = (b + 1) % LANES;
                addTile(a, SHORT_H, false);
                addTile(b, SHORT_H, false);
            } else if (roll < 0.38) {
                addTile(randomLane(), LONG_H, true);
            } else {
                addTile(randomLane(), SHORT_H, false);
            }
        }

        private int randomLane() {
            int lane = random.nextInt(LANES);
            if (lane == lastLane && random.nextBoolean()) {
                lane = (lane + 1 + random.nextInt(LANES - 1)) % LANES;
            }
            lastLane = lane;
            return lane;
        }

        private void addTile(int lane, float height, boolean isLong) {
            Tile t = new Tile();
            t.lane = lane;
            t.height = height;
            t.isLong = isLong;
            t.top = -height;
            tiles.add(t);
        }

        private void notifyScore() {
            if (scoreListener != null) {
                scoreListener.onScore(score, missed, combo);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                int idx = event.getActionIndex();
                float x = event.getX(idx);
                float y = event.getY(idx);
                int lane = laneAt(x);
                pressedLanes.add(lane);
                tapLane(lane, y / Math.max(1, getHeight()));
                return true;
            }
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_POINTER_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                pressedLanes.clear();
                for (int i = 0; i < event.getPointerCount(); i++) {
                    if (i == event.getActionIndex()
                            && action != MotionEvent.ACTION_CANCEL) continue;
                    pressedLanes.add(laneAt(event.getX(i)));
                }
                if (action == MotionEvent.ACTION_CANCEL) pressedLanes.clear();
                return true;
            }
            return true;
        }

        private int laneAt(float x) {
            int lane = (int) (x / Math.max(1f, getWidth()) * LANES);
            return Math.max(0, Math.min(LANES - 1, lane));
        }

        private void tapLane(int lane, float yFrac) {
            if (!playing) return;
            long now = System.currentTimeMillis();
            Tile best = null;
            for (Tile t : tiles) {
                if (t.lane != lane || t.counted) continue;
                if (yFrac >= t.top - 0.03f && yFrac <= t.top + t.height + 0.03f) {
                    if (best == null || t.top > best.top) best = t;
                }
            }
            if (best == null) return;
            if (best.isLong) {
                best.holding = true;
                return;
            }
            best.counted = true;
            best.hit = true;
            best.hitAtMs = now;
            score += 10;
            combo++;
            maxCombo = Math.max(maxCombo, combo);
            notifyScore();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            long now = System.currentTimeMillis();

            // Light background whose hue drifts during the song: the
            // engine must key on the tiles, not a fixed background.
            double phase = (now % 24000) / 24000.0;
            int bgR = (int) (232 + 18 * Math.sin(phase * Math.PI * 2));
            int bgG = (int) (236 + 14 * Math.sin(phase * Math.PI * 2 + 2));
            int bgB = 250;
            canvas.drawColor(Color.rgb(bgR, bgG, bgB));

            float laneW = w / LANES;
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < LANES; i++) {
                if (i % 2 == 1) {
                    paint.setColor(Color.argb(36, 90, 80, 180));
                    canvas.drawRect(i * laneW, 0, (i + 1) * laneW, h, paint);
                }
            }
            paint.setColor(Color.argb(90, 90, 90, 130));
            for (int i = 1; i < LANES; i++) {
                canvas.drawRect(i * laneW - 1, 0, i * laneW + 1, h, paint);
            }

            // Hit line.
            float hitY = h * Prefs.pianoHitPercent(getContext()) / 100f;
            paint.setColor(Color.argb(160, 255, 170, 40));
            canvas.drawRect(0, hitY - 2, w, hitY + 2, paint);

            // Pressed lane glow.
            for (int lane : pressedLanes) {
                paint.setColor(Color.argb(46, 52, 211, 153));
                canvas.drawRect(lane * laneW, 0, (lane + 1) * laneW, h, paint);
            }

            for (Tile t : tiles) {
                float left = t.lane * laneW + laneW * 0.045f;
                float right = (t.lane + 1) * laneW - laneW * 0.045f;
                float top = t.top * h;
                float bottom = (t.top + t.height) * h;
                if (t.hit) {
                    paint.setColor(Color.rgb(52, 211, 153));
                } else if (t.isLong) {
                    paint.setColor(t.holding
                            ? Color.rgb(46, 64, 230) : Color.rgb(64, 72, 220));
                } else {
                    paint.setColor(Color.rgb(18, 18, 34));
                }
                float radius = laneW * 0.10f;
                canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
                if (t.isLong && !t.hit) {
                    paint.setColor(Color.argb(120, 190, 200, 255));
                    float cx = (left + right) / 2f;
                    canvas.drawRoundRect(cx - laneW * 0.05f, top + h * 0.02f,
                            cx + laneW * 0.05f, bottom - h * 0.02f,
                            radius, radius, paint);
                }
            }

            paint.setTextAlign(Paint.Align.CENTER);
            if (countdown) {
                long remain = Math.max(0, countdownEndsAt - now);
                int digit = (int) Math.ceil(remain / 1000.0);
                paint.setColor(Color.rgb(90, 60, 200));
                paint.setTextSize(h * 0.16f);
                paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                canvas.drawText(String.valueOf(Math.max(1, digit)),
                        w / 2f, h * 0.52f, paint);
            } else if (!playing) {
                paint.setColor(Color.rgb(70, 64, 120));
                paint.setTextSize(h * 0.028f);
                paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                if (score > 0 || missed > 0) {
                    canvas.drawText("النقاط " + score + " • فاتت " + missed
                                    + " • أطول سلسلة " + maxCombo,
                            w / 2f, h * 0.50f, paint);
                } else {
                    canvas.drawText("اضغط «العب عني» وشاهد المحرك يلعب من البكسلات",
                            w / 2f, h * 0.50f, paint);
                }
            }
        }
    }
}
