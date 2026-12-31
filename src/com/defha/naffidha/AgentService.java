package com.defha.naffidha;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Accessibility service: reads the visible node tree and performs taps,
 * typing, swipes and global actions on the user's behalf.
 * Typed text and passwords are never recorded: password nodes expose no
 * text here, and nothing from the tree is persisted.
 */
public class AgentService extends AccessibilityService {
    private static volatile AgentService instance;

    public static AgentService get() { return instance; }
    public static boolean isRunning() { return instance != null; }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Overlay.onServiceConnected(this);
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    /**
     * «علّمها» recording hook. Only set while the user is explicitly
     * teaching a routine; events carry coordinates/package/scroll
     * deltas only — typed text and passwords are never read.
     */
    public interface Recorder {
        void onRecordedEvent(int eventType, String packageName,
                             Rect bounds, int scrollDx, int scrollDy,
                             boolean password);
    }

    private static volatile Recorder recorder;

    public static void setRecorder(Recorder r) { recorder = r; }
    public static boolean isRecording() { return recorder != null; }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        Recorder r = recorder;
        if (r == null || event == null) return;
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_VIEW_CLICKED
                && type != AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
                && type != AccessibilityEvent.TYPE_VIEW_SCROLLED
                && type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return;
        }
        String pkg = event.getPackageName() == null
                ? "" : event.getPackageName().toString();
        Rect bounds = new Rect();
        boolean password = false;
        AccessibilityNodeInfo source = event.getSource();
        if (source != null) {
            password = source.isPassword();
            source.getBoundsInScreen(bounds);
        }
        int dx = 0, dy = 0;
        try {
            dx = event.getScrollDeltaX();
            dy = event.getScrollDeltaY();
        } catch (Exception ignored) {}
        r.onRecordedEvent(type, pkg, bounds, dx, dy, password);
    }

    @Override
    public void onInterrupt() {}

    // ------------------------------------------------------------ node tree

    public static final class Node {
        public int index;
        public String text = "";
        public String desc = "";
        public Rect bounds = new Rect();
        public boolean clickable;
        public boolean editable;
        public boolean password;
        public boolean focused;
        AccessibilityNodeInfo ref;

        public String label() {
            if (!text.isEmpty()) return text;
            return desc;
        }

        public int centerX() { return bounds.centerX(); }
        public int centerY() { return bounds.centerY(); }
    }

    /** Snapshot of interesting visible nodes (text/desc/clickable/editable). */
    public List<Node> snapshot(int maxNodes) {
        List<Node> out = new ArrayList<>();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return out;
        collect(root, out, maxNodes, 0);
        for (int i = 0; i < out.size(); i++) out.get(i).index = i;
        return out;
    }

    private void collect(AccessibilityNodeInfo node, List<Node> out,
                         int maxNodes, int depth) {
        if (node == null || out.size() >= maxNodes || depth > 40) return;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        boolean visible = node.isVisibleToUser() && bounds.width() > 0 && bounds.height() > 0;
        String text = node.isPassword() ? "" : safe(node.getText());
        String desc = safe(node.getContentDescription());
        boolean interesting = visible && (!text.isEmpty() || !desc.isEmpty()
                || node.isClickable() || node.isEditable());
        if (interesting) {
            Node n = new Node();
            n.text = text;
            n.desc = desc;
            n.bounds = bounds;
            n.clickable = node.isClickable();
            n.editable = node.isEditable();
            n.password = node.isPassword();
            n.focused = node.isFocused();
            n.ref = node;
            out.add(n);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collect(node.getChild(i), out, maxNodes, depth + 1);
        }
    }

    private static String safe(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }

    public boolean hasPasswordField() {
        for (Node n : snapshot(120)) {
            if (n.password && n.editable) return true;
        }
        return false;
    }

    /** All visible texts, de-duplicated, for «اقرأ الشاشة». */
    public List<String> visibleTexts() {
        List<String> out = new ArrayList<>();
        for (Node n : snapshot(160)) {
            String label = n.label();
            if (!label.isEmpty() && !out.contains(label)) out.add(label);
        }
        return out;
    }

    // ----------------------------------------------------------------- tap

    /** Tap a node: ACTION_CLICK on it or its clickable ancestor, else a
     *  gesture on its center. */
    public boolean tapNode(Node node) {
        if (node == null) return false;
        AccessibilityNodeInfo ref = node.ref;
        while (ref != null) {
            if (ref.isClickable()
                    && ref.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
            ref = ref.getParent();
        }
        return tapAt(node.centerX(), node.centerY());
    }

    public boolean tapAt(int x, int y) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 60))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    public boolean longTapAt(int x, int y, long holdMs) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(
                        path, 0, Math.max(200, holdMs)))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    /** Find a node by spoken label (normalized contains / similarity). */
    public Node findByLabel(String spoken) {
        String want = Arabic.normalize(spoken);
        if (want.isEmpty()) return null;
        Node best = null;
        int bestScore = 0;
        for (Node n : snapshot(200)) {
            String label = Arabic.normalize(n.label());
            if (label.isEmpty()) continue;
            int score;
            if (label.equals(want)) score = 100;
            else if (label.contains(want) || want.contains(label)) score = 88;
            else score = Arabic.similarity(want, label);
            if (n.clickable) score += 4;
            if (score > bestScore) { bestScore = score; best = n; }
        }
        return bestScore >= 62 ? best : null;
    }

    /** Find the install button on a Play Store page, or null. */
    public Node findInstallButton() {
        Node fallback = null;
        for (Node n : snapshot(200)) {
            String label = Arabic.normalize(n.label());
            if (label.equals("تثبيت") || label.equals("install")
                    || label.equals("تثبيت التطبيق")) {
                if (n.clickable) return n;
                if (fallback == null) fallback = n;
            }
        }
        return fallback;
    }

    /**
     * Find a confident game start button (Play / العب / ابدأ / تشغيل),
     * clickable preferred, exact label only — never a guess tap.
     */
    public Node findStartButton() {
        String[] words = {"play", "العب", "ابدأ", "ابدا", "تشغيل", "start",
                "العب الآن", "ابدأ اللعب", "▶", "►"};
        Node fallback = null;
        for (Node n : snapshot(200)) {
            String label = Arabic.normalize(n.label());
            if (label.isEmpty()) continue;
            for (String w : words) {
                if (label.equals(Arabic.normalize(w))) {
                    if (n.clickable) return n;
                    if (fallback == null) fallback = n;
                }
            }
        }
        return fallback;
    }

    /** Find a send/search button by description or text. */
    public Node findSendButton() {
        String[] words = {"ارسال", "send", "بحث", "search", "ابعت", "نشر", "post"};
        Node fallback = null;
        for (Node n : snapshot(200)) {
            String label = Arabic.normalize(n.label());
            if (label.isEmpty()) continue;
            for (String w : words) {
                if (label.equals(w) || label.contains(w)) {
                    if (n.clickable) return n;
                    if (fallback == null) fallback = n;
                }
            }
        }
        return fallback;
    }

    // ---------------------------------------------------------------- type

    /**
     * Type into the focused editable field, or the first visible one.
     * Never types into a password field. Returns false when no field found.
     */
    public boolean typeText(String text) {
        Node target = null;
        for (Node n : snapshot(200)) {
            if (!n.editable || n.password) continue;
            if (n.focused) { target = n; break; }
            if (target == null) target = n;
        }
        if (target == null) return false;
        return typeInto(target, text);
    }

    public boolean typeInto(Node target, String text) {
        if (target == null || target.password || target.ref == null) return false;
        target.ref.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle args = new Bundle();
        args.putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (target.ref.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true;
        }
        // Some fields need a tap first, then a fresh snapshot.
        tapNode(target);
        try { Thread.sleep(450); } catch (InterruptedException ignored) {}
        for (Node n : snapshot(200)) {
            if (n.editable && !n.password && (n.focused || n.bounds.equals(target.bounds))) {
                Bundle retry = new Bundle();
                retry.putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                if (n.ref != null
                        && n.ref.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, retry)) {
                    return true;
                }
            }
        }
        return false;
    }

    // --------------------------------------------------------------- swipe

    public boolean swipe(String direction, int screenW, int screenH) {
        int cx = screenW / 2;
        int cy = screenH / 2;
        int dx = (int) (screenW * 0.35f);
        int dy = (int) (screenH * 0.32f);
        int x1 = cx, y1 = cy, x2 = cx, y2 = cy;
        switch (direction) {
            case "down": y1 = cy + dy; y2 = cy - dy; break;   // content moves down-view
            case "up": y1 = cy - dy; y2 = cy + dy; break;
            case "right": x1 = cx - dx; x2 = cx + dx; break;
            case "left": x1 = cx + dx; x2 = cx - dx; break;
            default: return false;
        }
        return swipePoints(x1, y1, x2, y2);
    }

    public boolean swipePoints(int x1, int y1, int x2, int y2) {
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 320))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    // --------------------------------------------------------- piano taps

    /** One piano tap/hold in real display pixels. */
    public static final class PianoTap {
        public int x;
        public int y;
        public long holdMs;
        public PianoTap(int x, int y, long holdMs) {
            this.x = x;
            this.y = y;
            this.holdMs = holdMs;
        }
    }

    private static final class ActiveHold {
        GestureDescription.StrokeDescription stroke;
        Path path;
        long endsAtMs;
        long segmentEndsAtMs;
    }

    private final java.util.List<ActiveHold> activeHolds =
            new java.util.ArrayList<>();

    /**
     * Dispatch several taps in ONE gesture (double tiles land together).
     * Long tiles become continued strokes: while a hold is active, any
     * new gesture re-includes its continuation so the finger stays down
     * instead of being cancelled by the next tap.
     */
    public synchronized boolean pianoTaps(java.util.List<PianoTap> taps) {
        long now = System.currentTimeMillis();
        GestureDescription.Builder builder = new GestureDescription.Builder();
        boolean any = false;

        // Continue or finish active holds. On a bare tick (no new taps)
        // only dispatch when a hold segment is about to end, so the
        // finger is not restarted every frame; when new taps arrive the
        // continuation rides along so the hold is never cancelled.
        boolean hasTaps = taps != null && !taps.isEmpty();
        java.util.Iterator<ActiveHold> it = activeHolds.iterator();
        while (it.hasNext()) {
            ActiveHold hold = it.next();
            long remaining = hold.endsAtMs - now;
            if (!hasTaps && remaining > 30
                    && now < hold.segmentEndsAtMs - 90) {
                continue;
            }
            try {
                if (remaining <= 30) {
                    builder.addStroke(hold.stroke.continueStroke(
                            hold.path, 0, Math.max(20, remaining), false));
                    it.remove();
                } else {
                    long segment = Math.min(remaining, 400);
                    GestureDescription.StrokeDescription next =
                            hold.stroke.continueStroke(hold.path, 0,
                                    segment, true);
                    hold.stroke = next;
                    hold.segmentEndsAtMs = now + segment;
                    builder.addStroke(next);
                }
                any = true;
            } catch (Exception e) {
                it.remove();
            }
        }

        if (taps != null) {
            for (PianoTap tap : taps) {
                Path path = new Path();
                path.moveTo(tap.x, tap.y);
                if (tap.holdMs > 120) {
                    long first = Math.min(tap.holdMs, 400);
                    GestureDescription.StrokeDescription stroke =
                            new GestureDescription.StrokeDescription(
                                    path, 0, first, true);
                    ActiveHold hold = new ActiveHold();
                    hold.stroke = stroke;
                    hold.path = path;
                    hold.endsAtMs = now + tap.holdMs;
                    hold.segmentEndsAtMs = now + first;
                    activeHolds.add(hold);
                    builder.addStroke(stroke);
                } else {
                    builder.addStroke(new GestureDescription.StrokeDescription(
                            path, 0, 55));
                }
                any = true;
            }
        }
        if (!any) return false;
        try {
            return dispatchGesture(builder.build(), null, null);
        } catch (Exception e) {
            activeHolds.clear();
            return false;
        }
    }

    /** Keep holds alive / release them on time even with no new taps. */
    public synchronized void pianoTick() {
        if (!activeHolds.isEmpty()) pianoTaps(null);
    }

    public synchronized void pianoReleaseAll() {
        if (activeHolds.isEmpty()) return;
        // Force every hold to finish in one last gesture.
        for (ActiveHold hold : activeHolds) hold.endsAtMs = 0;
        pianoTaps(null);
        activeHolds.clear();
    }

    // -------------------------------------------------------------- global

    public boolean back() { return performGlobalAction(GLOBAL_ACTION_BACK); }
    public boolean home() { return performGlobalAction(GLOBAL_ACTION_HOME); }
    public boolean recents() { return performGlobalAction(GLOBAL_ACTION_RECENTS); }
    public boolean notifications() {
        return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
    }
    public boolean takeScreenshotAction() {
        return performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
    }
    public boolean lockScreen() {
        return performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }
    public boolean splitScreen() {
        return performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN);
    }

    // ---------------------------------------------------------- screenshot

    /** Blocking screenshot for the visual loop (call off the main thread).
     *  Returns a software bitmap or null. */
    public Bitmap screenshotBlocking(long timeoutMs) {
        final Bitmap[] result = new Bitmap[1];
        final CountDownLatch latch = new CountDownLatch(1);
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(),
                        new TakeScreenshotCallback() {
                            @Override
                            public void onSuccess(ScreenshotResult screenshot) {
                                try {
                                    HardwareBuffer buffer = screenshot.getHardwareBuffer();
                                    Bitmap hw = Bitmap.wrapHardwareBuffer(
                                            buffer, screenshot.getColorSpace());
                                    if (hw != null) {
                                        result[0] = hw.copy(Bitmap.Config.ARGB_8888, false);
                                    }
                                    buffer.close();
                                } catch (Exception ignored) {
                                } finally {
                                    latch.countDown();
                                }
                            }

                            @Override
                            public void onFailure(int errorCode) {
                                latch.countDown();
                            }
                        });
            } catch (Exception e) {
                latch.countDown();
            }
        });
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {}
        return result[0];
    }
}
