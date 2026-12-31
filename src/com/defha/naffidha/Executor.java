package com.defha.naffidha;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.app.NotificationManager;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Command execution: local planner first (instant, no key, nothing leaves
 * the phone); unknown/complex commands go to the visual Gemini loop only
 * when the user selected that mode and saved their own key.
 */
public final class Executor {
    private Executor() {}

    public interface StatusListener {
        void onStatus(String message, boolean busy);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context appCtx;
    private static StatusListener statusListener;
    private static volatile boolean stopRequested;
    private static volatile int generation;
    private static volatile boolean visualRunning;
    private static TextToSpeech tts;
    private static boolean ttsReady;

    // ConfirmActivity fallback latch
    private static CountDownLatch confirmLatch;
    private static volatile boolean confirmResult;

    public static void init(Context ctx) {
        appCtx = ctx.getApplicationContext();
        Overlay.init(appCtx);
        PianoCaptureService.setListener(new PianoCaptureService.Listener() {
            @Override public void onCaptureReady(String mode) {
                Executor.onCaptureReady(mode);
            }
            @Override public void onCaptureDenied(String mode) {
                Executor.onCaptureDenied(mode);
            }
            @Override public void onSessionStopped(long taps, long durationMs,
                                                   double fps) {
                Executor.onPianoSessionStopped(taps, durationMs, fps);
            }
            @Override public void onStats(long taps, double fps) {
                PianoDemoActivity.onPianoStats(taps, fps);
            }
        });
    }

    public static void setStatusListener(StatusListener listener) {
        statusListener = listener;
    }

    public static boolean isVisualRunning() { return visualRunning; }

    // ------------------------------------------------------------- status

    private static void status(String message, boolean busy) {
        MAIN.post(() -> {
            if (statusListener != null) statusListener.onStatus(message, busy);
        });
    }

    private static void step(String message) {
        Overlay.setPill(message, true, Ui.VIOLET);
        status(message, true);
    }

    private static void done(String message) {
        Overlay.pillDone(message);
        status(message, false);
    }

    private static void error(String message) {
        Overlay.pillError(message);
        status(message, false);
        if (appCtx != null && !Overlay.isPillVisible()) {
            MAIN.post(() -> Toast.makeText(appCtx, message, Toast.LENGTH_LONG).show());
        }
    }

    // -------------------------------------------------------------- listen

    public static void listen(Context ctx) {
        init(ctx);
        if (Voice.isListening()) {
            Voice.cancel();
            Overlay.setPill("استماع", false, Ui.CYAN);
            status("أوقفت الاستماع.", false);
            return;
        }
        if (appCtx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            error("امنح إذن الميكروفون أولًا من بطاقة الصلاحيات.");
            Intent intent = new Intent(appCtx, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(intent);
            return;
        }
        stopRequested = false;
        Overlay.setPillListening("");
        status("أسمعك… تكلّم الآن.", true);
        Voice.start(appCtx, new Voice.Listener() {
            @Override public void onPartial(String text) {
                Overlay.setPillListening(text);
                status(text, true);
            }

            @Override public void onFinal(String text) {
                execute(appCtx, text);
            }

            @Override public void onError(String arabicMessage) {
                error(arabicMessage);
            }

            @Override public void onListening() {
                Overlay.setPillListening("");
            }
        });
    }

    public static void stop() {
        if (recording) {
            finishRecording();
            return;
        }
        stopRequested = true;
        generation++;
        Voice.cancel();
        LocalModelEngine.get().cancel();
        boolean wasPiano = PianoCaptureService.isRunning();
        if (wasPiano) {
            PianoCaptureService.stopSession(appCtx);
        }
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) {}
        }
        Overlay.dismissCard();
        if (!wasPiano) {
            Overlay.setPill("أوقفت التنفيذ", false, Ui.AMBER);
            MAIN.postDelayed(() -> Overlay.setPill("استماع", false, Ui.CYAN), 1800);
        }
        status("أوقفت التنفيذ.", false);
    }

    // ------------------------------------------------------------- execute

    public static void execute(Context ctx, String rawCommand) {
        init(ctx);
        final String command = rawCommand == null ? "" : rawCommand.trim();
        if (command.isEmpty()) {
            error("اكتب أو قل أمرًا أولًا، مثل: افتح المتجر");
            return;
        }
        stopRequested = false;
        final int gen = ++generation;
        Prefs.addHistory(appCtx, command);

        // Learned phrase first: replay the canonical local command.
        String learned = Prefs.learnedLookup(appCtx, command);
        String effective = learned != null ? learned : command;
        if (learned != null) step("تعلّمتها منك قبل: " + learned);

        // Piano intention spans the whole phrase («فوت على البيانو
        // والعب») so it is parsed before sequence splitting.
        CommandParser.Parsed piano = CommandParser.parsePiano(effective);
        if (piano != null) {
            runLocal(piano, gen, () -> {}, command);
            return;
        }
        // A taught routine answers by its name, fully offline.
        Routines.Routine taught = Routines.match(
                Prefs.routines(appCtx), effective);
        CommandParser.Parsed probe = CommandParser.parse(effective);
        if (taught != null
                && probe.type != CommandParser.Type.TEACH_ROUTINE
                && probe.type != CommandParser.Type.STOP) {
            runRoutine(taught, gen);
            return;
        }
        List<String> segments = CommandParser.splitSequence(effective);
        runSegments(segments, 0, gen, command);
    }

    private static void runSegments(List<String> segments, int index, int gen,
                                    String originalPhrase) {
        if (!alive(gen) || index >= segments.size()) return;
        String segment = segments.get(index);
        Runnable next = () -> {
            if (alive(gen) && index + 1 < segments.size()) {
                MAIN.postDelayed(() -> runSegments(segments, index + 1, gen,
                        originalPhrase), 350);
            }
        };
        CommandParser.Parsed parsed = CommandParser.parse(segment);
        if (parsed.type == CommandParser.Type.STOP) {
            stop();
            return;
        }
        if (parsed.type == CommandParser.Type.UNKNOWN) {
            runUnknown(segment, gen, next);
            return;
        }
        // Learning keys on the whole phrase only for single commands.
        String learnPhrase = segments.size() == 1 ? originalPhrase : segment;
        runLocal(parsed, gen, next, learnPhrase);
    }

    private static void runUnknown(String command, int gen, Runnable next) {
        // Chain: instant rules already failed -> heavy local model
        // (fully offline, if the user downloaded it) -> cloud only in
        // an explicit cloud mode -> teach card.
        if (LocalModelEngine.readyTier(appCtx) != null) {
            runLocalModel(command, gen, next);
            return;
        }
        String mode = Prefs.mode(appCtx);
        boolean hasKey = Prefs.MODE_VISUAL.equals(mode)
                ? Prefs.hasKey(appCtx)
                : Prefs.activePlannerProvider(appCtx) != null;
        OfflinePolicy.Route route = OfflinePolicy.decide(mode, false, hasKey);
        if (route == OfflinePolicy.Route.VISUAL) {
            runVisual(command);
            return;
        }
        if (route == OfflinePolicy.Route.PLANNER) {
            runPlanner(command, Prefs.activePlannerProvider(appCtx), gen, next);
            return;
        }
        // Fully offline: never sent anywhere. Teach instead.
        String msg = "ما فهمت «" + command + "» أوفلاين، وما أرسلته لأي مكان. "
                + "علّمني إياه مرة وحدة: قل «علّمها روتين جديد» وسوّ الحركات "
                + "بنفسك ثم اضغط إيقاف وسمّه، وبعدها أنفّذه بصوتك دائمًا. "
                + "أو نزّل «النموذج المحلي الثقيل» من بطاقته في التطبيق ليفهم لهجتك أوفلاين، " +
                "أو جرّب: «شغّل الكشاف»، «كم الساعة»، «احسب خمسة زائد ثلاثة»، "
                + "«اضغط على اللون الأحمر».";
        error(msg);
        if (Overlay.canDraw()) {
            Overlay.showTextCard("أوفلاين كامل — علّمها", msg);
        }
        next.run();
    }

    private static boolean alive(int gen) {
        return !stopRequested && gen == generation;
    }

    private static AgentService requireService() {
        AgentService service = AgentService.get();
        if (service == null) {
            error("فعّل خدمة إمكانية الوصول «نفّذها» من بطاقة الصلاحيات أولًا، "
                    + "وبدونها لا أستطيع لمس الشاشة.");
        }
        return service;
    }

    private static void later(Runnable next, long delayMs) {
        if (next == null) return;
        if (delayMs <= 0) next.run();
        else MAIN.postDelayed(next, delayMs);
    }

    private static void runLocal(CommandParser.Parsed p, int gen,
                                 Runnable next, String learnPhrase) {
        switch (p.type) {
            case OPEN_APP: {
                step("يفتح " + p.arg + "…");
                openAppSmart(p.arg, learnPhrase, gen, next);
                break;
            }
            case OPEN_THEN_ASK: {
                confirmSend(p.arg2, () -> {
                    if (!alive(gen)) return;
                    step("يفتح " + p.arg + "…");
                    if (!openApp(p.arg)) {
                        error("ما لقيت تطبيق «" + p.arg + "» مثبتًا، فما أرسلت شيئًا. "
                                + "قل: ابحث عن تطبيق " + p.arg + " لتثبيته من المتجر.");
                        later(next, 300);
                        return;
                    }
                    step("ينتظر فتح " + p.arg + "…");
                    MAIN.postDelayed(() -> {
                        if (alive(gen)) typeAndSend(p.arg2, gen, next);
                    }, 3200);
                }, () -> later(next, 300));
                break;
            }
            case PLAY_SEARCH: {
                step("يبحث في المتجر عن " + p.arg + "…");
                if (playSearch(p.arg)) {
                    done("فتحت بحث المتجر عن «" + p.arg + "». "
                            + "افتح صفحة التطبيق ثم قل: حمّل التطبيق");
                } else {
                    error("ما قدرت أفتح متجر Play على هذا الهاتف.");
                }
                later(next, 1400);
                break;
            }
            case YOUTUBE_SEARCH: {
                step("يدور في يوتيوب عن " + p.arg + "…");
                if (youtubeSearch(p.arg)) done("فتحت يوتيوب على «" + p.arg + "».");
                else error("ما قدرت أفتح يوتيوب على هذا الهاتف.");
                later(next, 1200);
                break;
            }
            case VOLUME_UP:
            case VOLUME_DOWN:
            case VOLUME_MUTE: {
                if (adjustVolume(p.type)) {
                    done(p.type == CommandParser.Type.VOLUME_MUTE
                            ? "كتمت الصوت." : "عدّلت الصوت.");
                } else {
                    error("ما قدرت أعدّل الصوت.");
                }
                later(next, 300);
                break;
            }
            case WIFI_PANEL: {
                if (openPanel(Settings.Panel.ACTION_WIFI)) done("فتحت لوحة الواي فاي.");
                else error("ما قدرت أفتح لوحة الواي فاي.");
                later(next, 800);
                break;
            }
            case BLUETOOTH_PANEL: {
                if (openPanel(Settings.ACTION_BLUETOOTH_SETTINGS)) {
                    done("فتحت إعدادات البلوتوث.");
                } else {
                    error("ما قدرت أفتح إعدادات البلوتوث.");
                }
                later(next, 800);
                break;
            }
            case DIAL: {
                step("يجهّز الاتصال…");
                if (dial(p.arg)) done("جهّزت الرقم " + p.arg + " — اضغط اتصال بنفسك.");
                else error("ما قدرت أفتح لوحة الاتصال.");
                later(next, 800);
                break;
            }
            case INSTALL: {
                AgentService service = requireService();
                if (service == null) { later(next, 300); break; }
                step("يدور على زر التثبيت…");
                AgentService.Node install = service.findInstallButton();
                if (install != null && service.tapNode(install)) {
                    done("ضغطت زر التثبيت. أكمل أي تأكيد يظهر من المتجر بنفسك.");
                } else {
                    error("ما لقيت زر «تثبيت» على الشاشة. افتح صفحة التطبيق "
                            + "في المتجر أولًا ثم قل: حمّل التطبيق");
                }
                later(next, 800);
                break;
            }
            case TYPE: {
                AgentService service = requireService();
                if (service == null) { later(next, 300); break; }
                step("يكتب…");
                if (service.typeText(p.arg)) done("كتبت: " + p.arg);
                else error("ما لقيت حقل كتابة على الشاشة. افتح محادثة أو حقلًا أولًا.");
                later(next, 500);
                break;
            }
            case ASK: {
                confirmSend(p.arg, () -> {
                    if (alive(gen)) typeAndSend(p.arg, gen, next);
                    else later(next, 0);
                }, () -> later(next, 300));
                break;
            }
            case TAP: {
                AgentService service = requireService();
                if (service == null) { later(next, 300); break; }
                step("يدور على «" + p.arg + "»…");
                AgentService.Node node = service.findByLabel(p.arg);
                if (node == null) {
                    error("ما لقيت «" + p.arg + "» على الشاشة الحالية.");
                    later(next, 300);
                    break;
                }
                Runnable tap = () -> {
                    if (service.tapNode(node)) done("ضغطت «" + node.label() + "»");
                    else error("ما قدرت أضغط «" + node.label() + "».");
                    later(next, 700);
                };
                if (Prefs.confirmDangerous(appCtx)
                        && AgentJson.looksDangerous(node.label())) {
                    confirmAsync("خطوة حساسة",
                            "«" + node.label() + "» قد ترسل أو تدفع أو تحذف أو تثبّت. أنفّذ؟",
                            confirmed -> {
                                if (confirmed) tap.run();
                                else { done("ألغيت، ما ضغطت شيئًا."); later(next, 300); }
                            });
                } else {
                    tap.run();
                }
                break;
            }
            case SWIPE: {
                AgentService service = requireService();
                if (service == null) { later(next, 300); break; }
                int[] size = screenSize();
                if (service.swipe(p.direction, size[0], size[1])) done("مرّرت.");
                else error("ما قدرت أمرّر الشاشة.");
                later(next, 600);
                break;
            }
            case BACK:
            case HOME:
            case RECENTS:
            case NOTIFICATIONS: {
                AgentService service = requireService();
                if (service == null) { later(next, 300); break; }
                boolean ok;
                String label;
                if (p.type == CommandParser.Type.BACK) { ok = service.back(); label = "رجعت."; }
                else if (p.type == CommandParser.Type.HOME) { ok = service.home(); label = "رحت للرئيسية."; }
                else if (p.type == CommandParser.Type.RECENTS) { ok = service.recents(); label = "فتحت التطبيقات الأخيرة."; }
                else { ok = service.notifications(); label = "فتحت الإشعارات."; }
                if (ok) done(label);
                else error("ما قدرت أنفّذ التنقّل.");
                later(next, 700);
                break;
            }
            case ALARM: {
                if (p.hour < 0) {
                    error("الساعة كم أعاير المنبه؟ قل مثلًا: عاير منبه سبعة الصبح");
                    later(next, 300);
                    break;
                }
                step("يعاير المنبه…");
                if (setAlarm(p.hour, p.minute)) {
                    done("عايرت المنبه " + spokenTime(p.hour, p.minute) + ".");
                } else {
                    error("ما قدرت أعاير المنبه مباشرة. فتحت لك الساعة لتضبطه بنفسك.");
                    openApp("الساعة");
                }
                later(next, 600);
                break;
            }
            case TIMER: {
                if (p.seconds <= 0) {
                    error("كم مدة المؤقّت؟ قل مثلًا: مؤقّت خمس دقائق");
                    later(next, 300);
                    break;
                }
                step("يضبط المؤقّت…");
                if (setTimer(p.seconds)) {
                    done("ضبطت مؤقّتًا " + spokenDuration(p.seconds) + ".");
                } else {
                    error("ما قدرت أضبط المؤقّت مباشرة. فتحت لك الساعة.");
                    openApp("الساعة");
                }
                later(next, 600);
                break;
            }
            case GOOGLE_SEARCH: {
                step("يبحث في جوجل عن " + p.arg + "…");
                if (googleSearch(p.arg)) done("فتحت بحث جوجل عن «" + p.arg + "».");
                else error("ما قدرت أفتح البحث على هذا الهاتف.");
                later(next, 1200);
                break;
            }
            case OPEN_LINK: {
                step("يفتح الرابط…");
                if (openUrl(p.arg)) done("فتحت " + p.arg);
                else error("ما قدرت أفتح هذا الرابط.");
                later(next, 1200);
                break;
            }
            case READ_SCREEN: {
                AgentService service = requireService();
                if (service == null) { later(next, 300); break; }
                List<String> texts = service.visibleTexts();
                if (texts.isEmpty()) {
                    error("ما لقيت نصوصًا ظاهرة على الشاشة الحالية.");
                    later(next, 300);
                    break;
                }
                StringBuilder b = new StringBuilder();
                for (String t : texts) {
                    if (b.length() > 0) b.append('\n');
                    b.append("• ").append(t);
                    if (b.length() > 3000) break;
                }
                if (Overlay.canDraw()) {
                    Overlay.showTextCard("المكتوب على الشاشة", b.toString());
                }
                status(b.toString(), false);
                Overlay.pillDone("قرأت الشاشة");
                speak(joinForSpeech(texts));
                later(next, 500);
                break;
            }
            case PLAY_PIANO: {
                startPianoGame(gen);
                later(next, 500);
                break;
            }
            case STOP_PIANO: {
                stopPiano();
                later(next, 300);
                break;
            }
            case FLASHLIGHT_ON:
            case FLASHLIGHT_OFF: {
                boolean on = p.type == CommandParser.Type.FLASHLIGHT_ON;
                if (setFlashlight(on)) done(on ? "شغّلت الكشاف." : "طفّيت الكشاف.");
                else error("ما قدرت أتحكم بالكشاف على هذا الهاتف.");
                later(next, 300);
                break;
            }
            case MEDIA_PLAY_PAUSE:
            case MEDIA_NEXT:
            case MEDIA_PREV: {
                int key = p.type == CommandParser.Type.MEDIA_NEXT
                        ? KeyEvent.KEYCODE_MEDIA_NEXT
                        : p.type == CommandParser.Type.MEDIA_PREV
                                ? KeyEvent.KEYCODE_MEDIA_PREVIOUS
                                : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                if (mediaKey(key)) {
                    done(p.type == CommandParser.Type.MEDIA_NEXT ? "المقطع اللي بعده."
                            : p.type == CommandParser.Type.MEDIA_PREV
                                    ? "رجعت للمقطع اللي قبله."
                                    : "شغّلت/وقّفت التشغيل.");
                } else {
                    error("ما قدرت أتحكم بالتشغيل.");
                }
                later(next, 300);
                break;
            }
            case SCREENSHOT:
            case LOCK_SCREEN:
            case SPLIT_SCREEN: {
                AgentService service = requireService();
                if (service == null) { later(next, 300); break; }
                boolean ok = p.type == CommandParser.Type.SCREENSHOT
                        ? service.takeScreenshotAction()
                        : p.type == CommandParser.Type.LOCK_SCREEN
                                ? service.lockScreen()
                                : service.splitScreen();
                if (ok) {
                    done(p.type == CommandParser.Type.SCREENSHOT ? "أخذت لقطة شاشة."
                            : p.type == CommandParser.Type.LOCK_SCREEN
                                    ? "قفلت الشاشة." : "قسّمت الشاشة.");
                } else {
                    error("النظام ما نفّذ هذا الإجراء على هذا الهاتف.");
                }
                later(next, 600);
                break;
            }
            case DND: {
                doNotDisturb();
                later(next, 600);
                break;
            }
            case AIRPLANE_SETTINGS: {
                if (openPanel(Settings.ACTION_AIRPLANE_MODE_SETTINGS)) {
                    done("فتحت إعدادات وضع الطيران — فعّله من هناك بنفسك، "
                            + "النظام ما يسمح لي أبدّله مباشرة.");
                } else error("ما قدرت أفتح إعدادات وضع الطيران.");
                later(next, 600);
                break;
            }
            case HOTSPOT_SETTINGS: {
                if (openPanel("android.settings.TETHER_SETTINGS")
                        || openPanel(Settings.ACTION_WIRELESS_SETTINGS)) {
                    done("فتحت إعدادات نقطة الاتصال — فعّلها من هناك بنفسك.");
                } else error("ما قدرت أفتح إعدادات نقطة الاتصال.");
                later(next, 600);
                break;
            }
            case SETTINGS_PAGE: {
                if (openSettingsPage(p.arg)) done("فتحت صفحة الإعدادات.");
                else error("ما قدرت أفتح صفحة الإعدادات.");
                later(next, 600);
                break;
            }
            case TIME_NOW: {
                java.util.Calendar now = java.util.Calendar.getInstance();
                String msg = spokenTime(now.get(java.util.Calendar.HOUR_OF_DAY),
                        now.get(java.util.Calendar.MINUTE));
                done(msg + ".");
                speak(msg);
                later(next, 300);
                break;
            }
            case DATE_NOW: {
                String msg = new java.text.SimpleDateFormat(
                        "EEEE، d MMMM yyyy", new Locale("ar"))
                        .format(new java.util.Date());
                done("اليوم " + msg + ".");
                speak("اليوم " + msg);
                later(next, 300);
                break;
            }
            case CALC: {
                double value = SpokenCalc.evaluate(p.arg);
                if (Double.isNaN(value)) {
                    error("ما قدرت أحسبها. قل مثلًا: احسب خمسة زائد ثلاثة");
                } else {
                    String answer = SpokenCalc.format(value);
                    done("الناتج " + answer + ".");
                    speak("الناتج " + answer);
                }
                later(next, 300);
                break;
            }
            case FIND_ON_SCREEN: {
                AgentService service = requireService();
                if (service == null) { later(next, 300); break; }
                step("يدور على «" + p.arg + "»…");
                AgentService.Node node = service.findByLabel(p.arg);
                if (node == null) {
                    error("ما لقيت «" + p.arg + "» على الشاشة الحالية.");
                } else {
                    Overlay.showMarker(node.centerX(), node.centerY());
                    done("لقيته: «" + node.label() + "» — علّمت لك مكانه بدائرة.");
                    speak("لقيت " + node.label());
                }
                later(next, 500);
                break;
            }
            case TAP_COLOR: {
                tapColor(p.arg, gen, next);
                break;
            }
            case TAP_POSITION: {
                AgentService service = requireService();
                if (service == null) { later(next, 300); break; }
                String[] f = p.arg.split(",");
                int[] size = screenSize();
                int x = (int) (Float.parseFloat(f[0]) * size[0]);
                int y = (int) (Float.parseFloat(f[1]) * size[1]);
                if (service.tapAt(x, y)) done("ضغطت هناك.");
                else error("ما قدرت أضغط هناك.");
                later(next, 500);
                break;
            }
            case TEACH_ROUTINE: {
                startRecording();
                later(next, 300);
                break;
            }
            case RUN_ROUTINE: {
                Routines.Routine routine = Routines.match(
                        Prefs.routines(appCtx), p.arg);
                if (routine == null) {
                    error("ما عندي روتين باسم «" + p.arg + "». علّمني إياه أولًا "
                            + "بقول: علّمها روتين جديد");
                    later(next, 300);
                } else {
                    runRoutine(routine, gen);
                    later(next, 300);
                }
                break;
            }
            case SLEEP_MODE: {
                sleepMode(p);
                later(next, 800);
                break;
            }
            case WORK_MODE: {
                workMode(gen);
                later(next, 800);
                break;
            }
            default:
                error("ما فهمت هذا الأمر محليًا. جرّب: «افتح المتجر» أو فعّل الذكاء عند الحاجة.");
                later(next, 300);
        }
    }


    // ------------------------------------------- v1.4 offline strength

    private static boolean flashlightOn;

    private static boolean setFlashlight(boolean on) {
        try {
            CameraManager cm = (CameraManager)
                    appCtx.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return false;
            for (String id : cm.getCameraIdList()) {
                Boolean flash = cm.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (flash != null && flash) {
                    cm.setTorchMode(id, on);
                    flashlightOn = on;
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isFlashlightOn() { return flashlightOn; }

    private static boolean mediaKey(int keyCode) {
        try {
            AudioManager am = (AudioManager)
                    appCtx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            am.dispatchMediaKeyEvent(
                    new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            am.dispatchMediaKeyEvent(
                    new KeyEvent(KeyEvent.ACTION_UP, keyCode));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** DND: toggle when policy access is granted, else honest page. */
    private static void doNotDisturb() {
        try {
            NotificationManager nm = (NotificationManager)
                    appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.isNotificationPolicyAccessGranted()) {
                boolean on = nm.getCurrentInterruptionFilter()
                        != NotificationManager.INTERRUPTION_FILTER_ALL;
                nm.setInterruptionFilter(on
                        ? NotificationManager.INTERRUPTION_FILTER_ALL
                        : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
                done(on ? "طفيت عدم الإزعاج." : "فعّلت عدم الإزعاج.");
                return;
            }
        } catch (Exception ignored) {}
        if (openPanel(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) {
            done("فتحت صفحة صلاحية عدم الإزعاج — امنح «نفّذها» الصلاحية "
                    + "مرة وحدة وبعدها أبدّله بصوتك مباشرة.");
        } else {
            error("ما قدرت أفتح إعدادات عدم الإزعاج.");
        }
    }

    private static boolean openSettingsPage(String topic) {
        String action;
        switch (topic == null ? "" : topic) {
            case "wifi": action = Settings.ACTION_WIFI_SETTINGS; break;
            case "bluetooth": action = Settings.ACTION_BLUETOOTH_SETTINGS; break;
            case "battery": action = Settings.ACTION_BATTERY_SAVER_SETTINGS; break;
            case "storage": action = Settings.ACTION_INTERNAL_STORAGE_SETTINGS; break;
            case "display": action = Settings.ACTION_DISPLAY_SETTINGS; break;
            case "sound": action = Settings.ACTION_SOUND_SETTINGS; break;
            case "apps": action = Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS; break;
            case "accessibility": action = Settings.ACTION_ACCESSIBILITY_SETTINGS; break;
            case "security": action = Settings.ACTION_SECURITY_SETTINGS; break;
            case "location": action = Settings.ACTION_LOCATION_SOURCE_SETTINGS; break;
            case "date": action = Settings.ACTION_DATE_SETTINGS; break;
            default: action = Settings.ACTION_SETTINGS;
        }
        return openPanel(action) || openPanel(Settings.ACTION_SETTINGS);
    }

    /**
     * «اضغط على اللون الأحمر»: one accessibility screenshot, analysed
     * in memory by ColorFinder, largest cluster tapped. The frame is
     * never saved or sent.
     */
    private static void tapColor(String colorKey, int gen, Runnable next) {
        AgentService service = requireService();
        if (service == null) { later(next, 300); return; }
        step("يدور على اللون…");
        new Thread(() -> {
            boolean wasVisible = Overlay.hideForScreenshot();
            Bitmap shot = service.screenshotBlocking(4000);
            Overlay.restoreAfterScreenshot(wasVisible);
            if (!alive(gen)) return;
            if (shot == null) {
                MAIN.post(() -> {
                    error("ما قدرت ألتقط الشاشة للبحث عن اللون.");
                    later(next, 300);
                });
                return;
            }
            int w = shot.getWidth(), h = shot.getHeight();
            int[] pixels = new int[w * h];
            shot.getPixels(pixels, 0, w, 0, 0, w, h);
            shot.recycle();
            ColorFinder.Hit hit = ColorFinder.largestCluster(pixels, w, h, colorKey);
            MAIN.post(() -> {
                if (!alive(gen)) return;
                if (!hit.found()) {
                    error("ما لقيت تجمعًا واضحًا لهذا اللون على الشاشة.");
                } else {
                    Overlay.showMarker(hit.x, hit.y);
                    if (service.tapAt(hit.x, hit.y)) {
                        done("ضغطت على أكبر تجمع للون.");
                    } else {
                        error("لقيت اللون وعلّمته، بس ما قدرت أضغط.");
                    }
                }
                later(next, 600);
            });
        }, "naffidha-color").start();
    }

    private static void sleepMode(CommandParser.Parsed p) {
        step("يجهّز وضع النوم…");
        doNotDisturb();
        int hour = p.hour, minute = p.minute;
        if (hour < 0) {
            String saved = Prefs.sleepAlarm(appCtx);
            try {
                String[] f = saved.split(":");
                hour = Integer.parseInt(f[0].trim());
                minute = f.length > 1 ? Integer.parseInt(f[1].trim()) : 0;
            } catch (Exception e) {
                hour = -1;
            }
        }
        if (hour >= 0 && hour <= 23) {
            if (setAlarm(hour, minute)) {
                status("وضع النوم: عدم إزعاج + منبه "
                        + spokenTime(hour, minute) + ".", false);
                speak("تصبح على خير. المنبه " + spokenTime(hour, minute));
            }
        }
    }

    private static void workMode(int gen) {
        String raw = Prefs.workApps(appCtx);
        List<String> apps = new ArrayList<>();
        for (String part : raw.split("[،,]")) {
            if (!part.trim().isEmpty()) apps.add(part.trim());
        }
        if (apps.isEmpty()) {
            error("ما حددت تطبيقات الشغل بعد. اكتبها في بطاقة «علّمها» "
                    + "داخل التطبيق.");
            return;
        }
        step("يجهّز وضع الشغل…");
        openWorkApp(apps, 0, gen);
    }

    private static void openWorkApp(List<String> apps, int index, int gen) {
        if (!alive(gen) || index >= apps.size()) {
            if (alive(gen)) done("جهّزت وضع الشغل: فتحت " + apps.size() + " تطبيق.");
            return;
        }
        openApp(apps.get(index));
        MAIN.postDelayed(() -> openWorkApp(apps, index + 1, gen), 1600);
    }

    // ------------------------------------------------- «علّمها» routines

    private static volatile boolean recording;
    private static final List<Routines.Step> recordedSteps = new ArrayList<>();
    private static long lastRecordedAt;
    private static String lastRecordedPackage = "";

    public static boolean isRecording() { return recording; }
    public static int recordedStepCount() {
        synchronized (recordedSteps) { return recordedSteps.size(); }
    }

    /**
     * Start teaching: record the user's own taps/swipes/app opens via
     * accessibility events. Coordinates and packages only — typed
     * text and passwords are never recorded.
     */
    public static void startRecording() {
        init(appCtx);
        AgentService service = requireService();
        if (service == null) return;
        synchronized (recordedSteps) { recordedSteps.clear(); }
        lastRecordedAt = System.currentTimeMillis();
        lastRecordedPackage = "";
        recording = true;
        AgentService.setRecorder((type, pkg, bounds, dx, dy, password) -> {
            if (!recording || password) return;
            if (pkg == null || pkg.equals(appCtx.getPackageName())
                    || pkg.equals("com.android.systemui")) {
                return;
            }
            long now = System.currentTimeMillis();
            long delay = Routines.clampDelay(now - lastRecordedAt);
            int[] size = screenSize();
            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                if (pkg.isEmpty() || pkg.equals(lastRecordedPackage)) return;
                lastRecordedPackage = pkg;
                Routines.Step step = new Routines.Step(
                        Routines.OPEN, 0, 0, Math.max(delay, 900));
                step.arg = pkg;
                addRecorded(step, now);
            } else if (type == AccessibilityEvent.TYPE_VIEW_CLICKED
                    || type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED) {
                if (bounds == null || bounds.width() <= 0) return;
                Routines.Step step = new Routines.Step(
                        type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
                                ? Routines.LONG_TAP : Routines.TAP,
                        bounds.centerX() / (float) size[0],
                        bounds.centerY() / (float) size[1], delay);
                addRecorded(step, now);
            } else if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                if (Math.abs(dx) < 40 && Math.abs(dy) < 40) return;
                Routines.Step step = new Routines.Step(Routines.SWIPE,
                        0.5f, 0.5f, delay);
                step.x2 = Math.max(0.05f, Math.min(0.95f,
                        0.5f - dx / (float) size[0]));
                step.y2 = Math.max(0.05f, Math.min(0.95f,
                        0.5f - dy / (float) size[1]));
                addRecorded(step, now);
            }
        });
        Overlay.setPill("يسجّل روتين… سوّ حركاتك ثم اضغط إيقاف", true, Ui.AMBER);
        status("يسجّل روتينك: افتح التطبيقات واضغط ومرّر بنفسك، "
                + "وبعدها اضغط إيقاف في الحبة وسمّ الروتين. "
                + "ما أسجّل أي نص تكتبه ولا كلمات مرور.", true);
        speak("يسجل روتينك. سو حركاتك ثم اضغط إيقاف");
    }

    private static void addRecorded(Routines.Step step, long now) {
        int count;
        synchronized (recordedSteps) {
            // Collapse a burst of identical taps from one real tap.
            if (!recordedSteps.isEmpty()) {
                Routines.Step last = recordedSteps.get(recordedSteps.size() - 1);
                if (last.kind.equals(step.kind)
                        && Math.abs(last.x - step.x) < 0.02f
                        && Math.abs(last.y - step.y) < 0.02f
                        && now - lastRecordedAt < 350) {
                    return;
                }
            }
            recordedSteps.add(step);
            count = recordedSteps.size();
        }
        lastRecordedAt = now;
        Overlay.setPill("يسجّل روتين • خطوات " + count, true, Ui.AMBER);
        status("سجّلت " + count + " خطوة… كمّل أو اضغط إيقاف.", true);
    }

    /** Finish teaching and ask for a name inside the app. */
    public static void finishRecording() {
        recording = false;
        AgentService.setRecorder(null);
        List<Routines.Step> steps;
        synchronized (recordedSteps) {
            steps = new ArrayList<>(recordedSteps);
            recordedSteps.clear();
        }
        if (steps.isEmpty()) {
            error("ما سجّلت أي خطوة. جرّب «علّمها روتين جديد» وسوّ حركاتك "
                    + "في التطبيقات ثم اضغط إيقاف.");
            return;
        }
        Routines.Routine pending = new Routines.Routine();
        pending.name = "روتين جديد";
        pending.steps.addAll(steps);
        Prefs.setPendingRoutineRaw(appCtx,
                Routines.encode(java.util.Collections.singletonList(pending)));
        done("سجّلت " + steps.size() + " خطوة. سمّ الروتين عشان أناديه بصوتك.");
        Intent intent = new Intent(appCtx, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("teach_name", true);
        appCtx.startActivity(intent);
    }

    public static void runRoutineByName(String name) {
        Routines.Routine routine = Routines.match(Prefs.routines(appCtx), name);
        if (routine != null) runRoutine(routine, ++generation);
    }

    /** Replay a taught routine with its timings; stop button cancels. */
    private static void runRoutine(Routines.Routine routine, int gen) {
        AgentService service = requireService();
        if (service == null) return;
        stopRequested = false;
        step("ينفّذ روتين «" + routine.name + "»…");
        replayStep(routine, 0, gen);
    }

    private static void replayStep(Routines.Routine routine, int index, int gen) {
        if (!alive(gen)) return;
        if (index >= routine.steps.size()) {
            done("خلّصت روتين «" + routine.name + "» ("
                    + routine.steps.size() + " خطوة).");
            return;
        }
        Routines.Step step = routine.steps.get(index);
        Overlay.setPill("روتين " + routine.name + " • خطوة "
                + (index + 1) + "/" + routine.steps.size(), true, Ui.VIOLET);
        MAIN.postDelayed(() -> {
            if (!alive(gen)) return;
            AgentService service = AgentService.get();
            int[] size = screenSize();
            if (service != null) {
                switch (step.kind) {
                    case Routines.OPEN: {
                        Intent launch = appCtx.getPackageManager()
                                .getLaunchIntentForPackage(step.arg);
                        if (launch != null) {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            try { appCtx.startActivity(launch); }
                            catch (Exception ignored) {}
                        }
                        break;
                    }
                    case Routines.TAP:
                        service.tapAt((int) (step.x * size[0]),
                                (int) (step.y * size[1]));
                        break;
                    case Routines.LONG_TAP:
                        service.longTapAt((int) (step.x * size[0]),
                                (int) (step.y * size[1]), 650);
                        break;
                    case Routines.SWIPE:
                        service.swipePoints((int) (step.x * size[0]),
                                (int) (step.y * size[1]),
                                (int) (step.x2 * size[0]),
                                (int) (step.y2 * size[1]));
                        break;
                    case Routines.BACK:
                        service.back();
                        break;
                    case Routines.HOME:
                        service.home();
                        break;
                    default:
                        break; // WAIT: the delay itself is the step
                }
            }
            replayStep(routine, index + 1, gen);
        }, Routines.clampDelay(step.delayMs));
    }

    // --------------------------------------------------------- piano game

    /**
     * «العب لعبة البيانو»: consent first (Android asks every session),
     * then open the game, tap a confident start button if one exists,
     * and arm the local pixel engine. No AI model plays; the engine
     * reacts to pixels on-device and frames are never saved or sent.
     */
    public static void startPianoGame() {
        startPianoGame(generation);
    }

    private static void startPianoGame(int gen) {
        AgentService service = requireService();
        if (service == null) return;
        if (PianoCaptureService.isRunning() && PianoCaptureService.isArmed()) {
            step("يلعب أصلًا…");
            return;
        }
        step("وافق على التقاط الشاشة للعب…");
        status("بيطلب أندرويد موافقتك على التقاط الشاشة لهذه الجلسة فقط. "
                + "الإطارات تُحلَّل على هاتفك ولا تُحفظ ولا تُرسل.", true);
        CapturePermissionActivity.request(appCtx, PianoCaptureService.MODE_GAME);
    }

    public static void stopPiano() {
        boolean wasPiano = PianoCaptureService.isRunning();
        if (wasPiano) {
            PianoCaptureService.stopSession(appCtx);
        } else {
            done("ما في لعب شغال الآن. قل: العب لعبة البيانو");
        }
    }

    public static boolean isPianoPlaying() {
        return PianoCaptureService.isRunning() && PianoCaptureService.isArmed();
    }

    static void onCaptureReady(String mode) {
        if (PianoCaptureService.MODE_DEMO.equals(mode)) {
            PianoDemoActivity.onCaptureReady();
            return;
        }
        final int gen = generation;
        step("يفتح لعبة البيانو…");
        MAIN.postDelayed(() -> {
            if (!PianoCaptureService.isRunning()) return;
            if (!openApp("Magic Tiles")) {
                PianoCaptureService.stopSession(appCtx);
                offerStoreSearch("Magic Tiles", gen, () -> {});
                return;
            }
            step("ينتظر فتح اللعبة…");
            MAIN.postDelayed(() -> {
                if (!PianoCaptureService.isRunning()) return;
                AgentService service = AgentService.get();
                AgentService.Node start = service != null
                        ? service.findStartButton() : null;
                if (start != null && service.tapNode(start)) {
                    step("ضغطت زر البدء، يلعب…");
                    MAIN.postDelayed(() -> {
                        if (PianoCaptureService.isRunning()) {
                            PianoCaptureService.arm();
                            Overlay.setPill("يلعب • نقرات 0", true, Ui.VIOLET);
                            status("يلعب الآن. الإيقاف من الحبة أو الإشعار "
                                    + "أو قل: وقف اللعب", true);
                        }
                    }, 700);
                } else {
                    // No confident start button: give the user time to
                    // press start themselves, then play what appears.
                    Overlay.setPill("اضغط بدء بنفسك… أبدأ بعد ٦ ثوانٍ",
                            true, Ui.AMBER);
                    status("ما لقيت زر بدء واضحًا. اضغط بدء في اللعبة "
                            + "بنفسك، وسأبدأ اللعب بعد ٦ ثوانٍ.", true);
                    MAIN.postDelayed(() -> {
                        if (PianoCaptureService.isRunning()) {
                            PianoCaptureService.arm();
                            Overlay.setPill("يلعب • نقرات 0", true, Ui.VIOLET);
                            status("يلعب الآن. الإيقاف من الحبة أو الإشعار "
                                    + "أو قل: وقف اللعب", true);
                        }
                    }, 6000);
                }
            }, 2800);
        }, 400);
    }

    static void onCaptureDenied(String mode) {
        if (PianoCaptureService.MODE_DEMO.equals(mode)) {
            PianoDemoActivity.onCaptureDenied();
            return;
        }
        error("ألغيت إذن التقاط الشاشة، فما لعبت. الإطارات لا تُحفظ ولا تُرسل أبدًا.");
    }

    private static void onPianoSessionStopped(long taps, long durationMs,
                                              double fps) {
        PianoDemoActivity.onSessionStopped(taps, durationMs, fps);
        long seconds = Math.max(0, durationMs / 1000);
        String summary = "وقفت اللعب • نقرات " + taps
                + " • " + seconds + " ثانية"
                + (fps > 0 ? " • " + String.format(Locale.ROOT, "%.0f", fps)
                        + " إطار/ثانية مقاسة" : "");
        Overlay.pillDone(summary);
        status(summary, false);
    }

    private static void confirmSend(String text, Runnable action) {
        confirmSend(text, action, null);
    }

    private static void confirmSend(String text, Runnable action,
                                    Runnable onCancel) {
        if (!Prefs.confirmDangerous(appCtx)) {
            action.run();
            return;
        }
        confirmAsync("أرسل هذا؟", "«" + text + "»", confirmed -> {
            if (confirmed) action.run();
            else {
                done("ألغيت، ما أرسلت شيئًا.");
                // v1.5 fix: cancel must release the caller's next/latch;
                // before, a cancelled send stalled compound/local-model
                // sequences until their timeout.
                if (onCancel != null) onCancel.run();
            }
        });
    }

    private static void typeAndSend(String text, int gen, Runnable next) {
        AgentService service = requireService();
        if (service == null) { later(next, 300); return; }
        step("يكتب ويرسل…");
        if (!service.typeText(text)) {
            error("ما لقيت حقل كتابة على الشاشة. افتح المحادثة أولًا ثم قل: اسأله…");
            later(next, 300);
            return;
        }
        MAIN.postDelayed(() -> {
            if (!alive(gen)) return;
            AgentService.Node send = service.findSendButton();
            if (send != null && service.tapNode(send)) {
                done("أرسلت: " + text);
            } else {
                done("كتبت: «" + text + "» لكن ما لقيت زر إرسال، اضغطه بنفسك.");
            }
            later(next, 600);
        }, 700);
    }

    // --------------------------------------------------------- confirm UI

    public static void confirmAsync(String title, String message,
                                    Overlay.ConfirmCallback callback) {
        confirmAsync(title, message, "نفّذ", "إلغاء", callback);
    }

    public static void confirmAsync(String title, String message,
                                    String okLabel, String cancelLabel,
                                    Overlay.ConfirmCallback callback) {
        if (Overlay.canDraw()) {
            Overlay.showConfirm(title, message, okLabel, cancelLabel, callback);
            return;
        }
        // No overlay permission: transparent confirm activity instead.
        new Thread(() -> {
            boolean result = confirmViaActivity(title, message, 60000);
            MAIN.post(() -> callback.onResult(result));
        }).start();
    }

    private static boolean confirmBlocking(String title, String message) {
        if (Overlay.canDraw()) {
            return Overlay.confirmBlocking(title, message, 60000);
        }
        return confirmViaActivity(title, message, 60000);
    }

    private static boolean confirmViaActivity(String title, String message, long timeoutMs) {
        confirmLatch = new CountDownLatch(1);
        confirmResult = false;
        Intent intent = new Intent(appCtx, ConfirmActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("title", title);
        intent.putExtra("message", message);
        appCtx.startActivity(intent);
        try {
            confirmLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {}
        return confirmResult;
    }

    /** Called by ConfirmActivity. */
    public static void onConfirmActivityResult(boolean confirmed) {
        confirmResult = confirmed;
        CountDownLatch latch = confirmLatch;
        if (latch != null) latch.countDown();
    }

    // ------------------------------------------------------------ app open

    /** Best installed launcher app for a spoken name, with its score. */
    private static final class InstalledMatch {
        String label;
        String pkg;
        int score;
    }

    private static InstalledMatch bestInstalled(String spoken) {
        String want = Arabic.normalize(spoken);
        PackageManager pm = appCtx.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER);
        InstalledMatch best = null;
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            String label = String.valueOf(info.loadLabel(pm));
            String normLabel = Arabic.normalize(label);
            if (normLabel.isEmpty()) continue;
            int score = Arabic.similarity(want, normLabel);
            String pkg = info.activityInfo.packageName.toLowerCase(Locale.ROOT);
            if (!want.isEmpty() && pkg.contains(want.replace(" ", ""))) {
                score = Math.max(score, 80);
            }
            if (best == null || score > best.score) {
                best = new InstalledMatch();
                best.label = label;
                best.pkg = info.activityInfo.packageName;
                best.score = score;
            }
        }
        return best;
    }

    private static boolean launchAny(String[] packages) {
        PackageManager pm = appCtx.getPackageManager();
        for (String pkg : packages) {
            if (launchPackage(pm, pkg)) return true;
        }
        return false;
    }

    /** Simple open for agent steps: exact alias or confident fuzzy only. */
    public static boolean openApp(String spokenName) {
        if (spokenName == null || Arabic.normalize(spokenName).isEmpty()) return false;
        AppAliases.Entry entry = AppAliases.exact(spokenName);
        if (entry != null) {
            return entry.packages.length > 0 && launchAny(entry.packages);
        }
        InstalledMatch best = bestInstalled(spokenName);
        return best != null && best.score >= 62
                && launchPackage(appCtx.getPackageManager(), best.pkg);
    }

    /**
     * Open with conversation: known-but-not-installed offers a store
     * search; a medium-confidence match asks «هل تقصد؟» and learns.
     */
    private static void openAppSmart(String spoken, String learnPhrase,
                                     int gen, Runnable next) {
        AppAliases.Entry entry = AppAliases.exact(spoken);
        if (entry != null) {
            if (entry.packages.length > 0 && launchAny(entry.packages)) {
                done("فتحت " + entry.display);
                later(next, 1400);
                return;
            }
            if (entry.packages.length == 0) {
                error("«" + entry.display + "» ما له تطبيق يفتح مباشرة هنا.");
                later(next, 300);
                return;
            }
            offerStoreSearch(entry.display, gen, next);
            return;
        }

        InstalledMatch best = bestInstalled(spoken);
        if (best != null && best.score >= 78
                && launchPackage(appCtx.getPackageManager(), best.pkg)) {
            done("فتحت " + best.label);
            later(next, 1400);
            return;
        }

        AppAliases.Suggestion aliasGuess = AppAliases.fuzzy(spoken, 58);
        if (aliasGuess != null
                && (best == null || aliasGuess.score >= best.score)) {
            String display = aliasGuess.entry.display;
            confirmAsync("هل تقصد؟", "هل تقصد فتح " + display + "؟",
                    "نعم", "لا", confirmed -> {
                        if (!alive(gen)) return;
                        if (!confirmed) {
                            error("تمام، ما فتحت شيئًا. قل اسم التطبيق أوضح.");
                            later(next, 300);
                            return;
                        }
                        Prefs.learn(appCtx, learnPhrase, "افتح " + display);
                        if (aliasGuess.entry.packages.length > 0
                                && launchAny(aliasGuess.entry.packages)) {
                            done("فتحت " + display + " وتعلّمتها منك.");
                            later(next, 1400);
                        } else {
                            offerStoreSearch(display, gen, next);
                        }
                    });
            return;
        }

        if (best != null && best.score >= 55) {
            confirmAsync("هل تقصد؟", "هل تقصد فتح " + best.label + "؟",
                    "نعم", "لا", confirmed -> {
                        if (!alive(gen)) return;
                        if (!confirmed) {
                            error("تمام، ما فتحت شيئًا. قل اسم التطبيق أوضح.");
                            later(next, 300);
                            return;
                        }
                        Prefs.learn(appCtx, learnPhrase, "افتح " + best.label);
                        if (launchPackage(appCtx.getPackageManager(), best.pkg)) {
                            done("فتحت " + best.label + " وتعلّمتها منك.");
                        } else {
                            error("ما قدرت أفتح " + best.label + ".");
                        }
                        later(next, 1400);
                    });
            return;
        }

        offerStoreSearch(spoken, gen, next);
    }

    private static void offerStoreSearch(String appName, int gen, Runnable next) {
        confirmAsync("مو مثبت عندك",
                "«" + appName + "» مو مثبت على هاتفك. أبحث عنه في المتجر؟",
                "نعم، ابحث", "إلغاء", confirmed -> {
                    if (!alive(gen)) return;
                    if (confirmed && playSearch(appName)) {
                        done("فتحت بحث المتجر عن «" + appName + "».");
                    } else if (confirmed) {
                        error("ما قدرت أفتح متجر Play على هذا الهاتف.");
                    } else {
                        done("ألغيت، ما بحثت عن شيء.");
                    }
                    later(next, 1200);
                });
    }

    private static List<String> installedAppLabels(int max) {
        PackageManager pm = appCtx.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER);
        List<String> labels = new ArrayList<>();
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            String label = String.valueOf(info.loadLabel(pm)).trim();
            if (!label.isEmpty() && !labels.contains(label)) labels.add(label);
            if (labels.size() >= max) break;
        }
        return labels;
    }

    private static boolean launchPackage(PackageManager pm, String pkg) {
        try {
            Intent intent = pm.getLaunchIntentForPackage(pkg);
            if (intent == null) return false;
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------ intents

    private static boolean playSearch(String query) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://search?q=" + Uri.encode(query) + "&c=apps"));
            intent.setPackage("com.android.vending");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(intent);
            return true;
        } catch (Exception e) {
            return openUrl("https://play.google.com/store/search?q="
                    + Uri.encode(query) + "&c=apps");
        }
    }

    private static boolean googleSearch(String query) {
        try {
            String encoded = URLEncoder.encode(query, "UTF-8");
            return openUrl("https://www.google.com/search?q=" + encoded);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean youtubeSearch(String query) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEARCH);
            intent.setPackage("com.google.android.youtube");
            intent.putExtra("query", query);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(intent);
            return true;
        } catch (Exception e) {
            try {
                return openUrl("https://www.youtube.com/results?search_query="
                        + URLEncoder.encode(query, "UTF-8"));
            } catch (Exception e2) {
                return false;
            }
        }
    }

    private static boolean adjustVolume(CommandParser.Type type) {
        try {
            AudioManager am = (AudioManager)
                    appCtx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            int direction = type == CommandParser.Type.VOLUME_UP
                    ? AudioManager.ADJUST_RAISE
                    : type == CommandParser.Type.VOLUME_DOWN
                            ? AudioManager.ADJUST_LOWER
                            : AudioManager.ADJUST_MUTE;
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction,
                    AudioManager.FLAG_SHOW_UI);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean openPanel(String action) {
        try {
            Intent intent = new Intent(action);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean dial(String number) {
        try {
            Intent intent = new Intent(Intent.ACTION_DIAL,
                    Uri.parse("tel:" + Uri.encode(number)));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean openUrl(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }

    private static boolean setAlarm(int hour, int minute) {
        try {
            Intent intent = new Intent(AlarmClock.ACTION_SET_ALARM);
            intent.putExtra(AlarmClock.EXTRA_HOUR, hour);
            intent.putExtra(AlarmClock.EXTRA_MINUTES, minute);
            intent.putExtra(AlarmClock.EXTRA_MESSAGE, "منبه نفّذها");
            intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean setTimer(int seconds) {
        try {
            Intent intent = new Intent(AlarmClock.ACTION_SET_TIMER);
            intent.putExtra(AlarmClock.EXTRA_LENGTH, seconds);
            intent.putExtra(AlarmClock.EXTRA_MESSAGE, "مؤقّت نفّذها");
            intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String spokenTime(int hour, int minute) {
        int h12 = hour % 12;
        if (h12 == 0) h12 = 12;
        String period = hour < 12 ? "صباحًا" : "مساءً";
        if (minute == 0) return "الساعة " + h12 + " " + period;
        return "الساعة " + h12 + ":" + String.format(Locale.ROOT, "%02d", minute)
                + " " + period;
    }

    private static String spokenDuration(int seconds) {
        if (seconds < 60) return seconds + " ثانية";
        int minutes = seconds / 60;
        if (minutes == 1) return "دقيقة";
        if (minutes == 2) return "دقيقتين";
        return minutes + " دقيقة";
    }

    private static int[] screenSize() {
        android.util.DisplayMetrics dm =
                appCtx.getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    // ----------------------------------------------------------------- TTS

    private static String joinForSpeech(List<String> texts) {
        StringBuilder b = new StringBuilder();
        for (String t : texts) {
            if (b.length() > 0) b.append(". ");
            b.append(t);
            if (b.length() > 600) break;
        }
        return b.toString();
    }

    private static void speak(String text) {
        if (text == null || text.isEmpty()) return;
        if (tts == null) {
            tts = new TextToSpeech(appCtx, statusCode -> {
                if (statusCode == TextToSpeech.SUCCESS) {
                    int result = tts.setLanguage(Voice.arabicLocale());
                    ttsReady = result != TextToSpeech.LANG_MISSING_DATA
                            && result != TextToSpeech.LANG_NOT_SUPPORTED;
                    if (ttsReady) {
                        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "naffidha");
                    }
                }
            });
        } else if (ttsReady) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "naffidha");
        }
    }


    // ------------------------------------------- heavy local model (offline)

    private static volatile boolean localModelRunning;

    public static boolean isLocalModelRunning() { return localModelRunning; }

    /**
     * Rules failed; the downloaded heavy model understands the dialect
     * fully offline. Intent first (host-tested schema); if it says
     * unknown, an element plan loop (max 8 actions) on visible labels
     * only — no screenshot, no typed field text, no passwords.
     */
    private static void runLocalModel(final String command, final int gen,
                                      final Runnable next) {
        if (localModelRunning) {
            error("النموذج المحلي شغال على أمر الآن. أوقفه من الحبة أولًا.");
            later(next, 300);
            return;
        }
        localModelRunning = true;
        step("النموذج المحلي يفهم لهجتك أوفلاين…");
        new Thread(() -> {
            try {
                localModelLoop(command, gen, next);
            } finally {
                localModelRunning = false;
            }
        }, "naffidha-local-model").start();
    }

    private static void localModelLoop(String command, int gen, Runnable next) {
        LocalModelEngine engine = LocalModelEngine.get();
        if (!engine.isLoaded()) {
            step("يحمّل النموذج الثقيل أول مرة، لحظات…");
        }
        if (!engine.ensureLoaded(appCtx)) {
            error("ما قدرت أحمّل النموذج المحلي. تأكد أنه اكتمل تنزيله "
                    + "من بطاقة «النموذج المحلي الثقيل».");
            later(next, 300);
            return;
        }
        if (!alive(gen)) return;
        step("النموذج المحلي يفهم: «" + command + "»");
        String json = engine.intentJson(command);
        if (!alive(gen)) return;
        LocalIntent.Intent intent = LocalIntent.parse(json);
        java.util.List<LocalIntent.Intent> steps = LocalIntent.flatten(intent);
        if (!steps.isEmpty()) {
            step("فهمها أوفلاين: " + intent.describeAr());
            for (LocalIntent.Intent stepIntent : steps) {
                if (!alive(gen)) return;
                AgentService service = AgentService.get();
                if (service != null && service.hasPasswordField()
                        && !"read_screen".equals(stepIntent.action)) {
                    Overlay.showTextCard("توقفت لحمايتك",
                            "ظهر حقل كلمة مرور أو رمز تحقق. أدخله بنفسك، "
                                    + "ثم قل الأمر من جديد. أنا لا أكتب أسرارًا أبدًا.");
                    error("ظهر حقل كلمة مرور/رمز تحقق. أدخله بنفسك ثم قل الأمر من جديد.");
                    later(next, 300);
                    return;
                }
                if ("install_tap".equals(stepIntent.action)
                        && Prefs.confirmDangerous(appCtx)) {
                    boolean confirmed = confirmBlocking("خطوة حساسة — أنفّذ؟",
                            "الضغط على «تثبيت» في المتجر.");
                    if (!confirmed) {
                        done("ألغيت التثبيت، ما نفّذت شيئًا.");
                        later(next, 300);
                        return;
                    }
                }
                CountDownLatch latch = new CountDownLatch(1);
                CommandParser.Parsed parsed = LocalIntent.toParsed(stepIntent);
                MAIN.post(() -> runLocal(parsed, gen, latch::countDown, command));
                try {
                    latch.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    return;
                }
                sleep(600);
            }
            later(next, 400);
            return;
        }
        // Intent unknown: element plan loop, max 8 actions total.
        localPlanLoop(command, gen, next);
    }

    private static void localPlanLoop(String command, int gen, Runnable next) {
        LocalModelEngine engine = LocalModelEngine.get();
        int totalActions = 0;
        String history = "";
        while (alive(gen) && totalActions < 8) {
            AgentService service = AgentService.get();
            java.util.List<AgentService.Node> nodes = service != null
                    ? service.snapshot(40) : new ArrayList<>();
            StringBuilder prompt = new StringBuilder();
            prompt.append("مهمة المستخدم: ").append(command).append('\n');
            if (!history.isEmpty()) {
                prompt.append("خطوات نُفذت: ").append(history).append('\n');
            }
            prompt.append("عناصر الشاشة الظاهرة الآن:\n");
            for (AgentService.Node n : nodes) {
                if (n.password) continue;
                String label = n.editable ? n.desc : n.label();
                if (label.length() > 40) label = label.substring(0, 40);
                prompt.append('[').append(n.index).append("] ");
                prompt.append(label.isEmpty() ? "(بلا نص)" : "\"" + label + "\"");
                if (n.clickable) prompt.append(" قابل-للنقر");
                if (n.editable) prompt.append(" حقل-كتابة");
                prompt.append('\n');
            }
            prompt.append("تطبيقات مثبتة: ");
            java.util.List<String> apps = installedAppLabels(25);
            for (int i = 0; i < apps.size(); i++) {
                if (i > 0) prompt.append("، ");
                prompt.append(apps.get(i));
            }
            prompt.append("\nخطط الخطوة التالية ورد JSON فقط.");
            step("النموذج المحلي يخطط على عناصر الشاشة أوفلاين…");
            String out = engine.generate(LocalPrompt.PLAN_SYSTEM,
                    prompt.toString(), LocalPrompt.PLAN_GRAMMAR, 320);
            if (!alive(gen)) return;
            java.util.List<AgentJson.Action> actions = AgentJson.parseSteps(out);
            if (actions.isEmpty()) break;
            boolean finished = false;
            for (AgentJson.Action action : actions) {
                if (!alive(gen) || totalActions >= 8) break;
                totalActions++;
                if (service != null && service.hasPasswordField()
                        && !"done".equals(action.action)
                        && !"ask".equals(action.action)) {
                    Overlay.showTextCard("توقفت لحمايتك",
                            "ظهر حقل كلمة مرور أو رمز تحقق. أدخله بنفسك، "
                                    + "ثم قل الأمر من جديد.");
                    error("ظهر حقل كلمة مرور/رمز تحقق. أدخله بنفسك ثم قل الأمر من جديد.");
                    later(next, 300);
                    return;
                }
                String reason = action.reasonAr.isEmpty()
                        ? defaultReason(action) : action.reasonAr;
                step("ينفّذ أوفلاين: " + reason);
                boolean dangerous = action.dangerous
                        || AgentJson.looksDangerous(reason)
                        || ("tap".equals(action.action)
                            && AgentJson.looksDangerous(action.text));
                if (dangerous && Prefs.confirmDangerous(appCtx)
                        && !"done".equals(action.action)
                        && !"ask".equals(action.action)) {
                    boolean confirmed = confirmBlocking("خطوة حساسة — أنفّذ؟",
                            reason + "\n\nهذه الخطوة قد ترسل أو تدفع أو تحذف أو تثبّت.");
                    if (!confirmed) {
                        done("ألغيت الخطوة الحساسة، ما نفّذت شيئًا منها.");
                        later(next, 300);
                        return;
                    }
                }
                if (!alive(gen)) return;
                boolean ok = executePlannedStep(action, service, nodes);
                history += action.action + "(" + action.text + ")"
                        + (ok ? "✓ " : "✗ ");
                if ("done".equals(action.action)) {
                    done(reason.isEmpty() ? "تم، خلصت المهمة أوفلاين." : reason);
                    later(next, 400);
                    return;
                }
                if ("ask".equals(action.action)) {
                    String question = action.text.isEmpty() ? reason : action.text;
                    Overlay.showTextCard("أحتاج منك معلومة", question);
                    error(question);
                    later(next, 300);
                    return;
                }
                sleep(900);
                // Screen changed: re-plan with fresh elements.
                finished = true;
                break;
            }
            if (!finished) break;
        }
        if (!alive(gen)) return;
        String msg = "النموذج المحلي ما وصل لخطوة واضحة لـ«" + command
                + "». جرّب صياغة أبسط، أو علّمني إياه: «علّمها روتين جديد».";
        error(msg);
        if (Overlay.canDraw()) Overlay.showTextCard("النموذج المحلي", msg);
        later(next, 300);
    }

    // --------------------------------------------------------- text planner

    private static final String PLANNER_SYSTEM =
            "أنت مخطط تحكم بهاتف أندرويد. ستصلك مهمة المستخدم بالعربية، وأسماء "
            + "عناصر الشاشة الظاهرة مرقمة، وأسماء تطبيقات مثبتة. رد بعنصر JSON واحد "
            + "فقط: {\"steps\":[{\"action\":\"tap|type|swipe|back|home|open_app|"
            + "play_search|google_search|youtube_search|alarm|wait|done|ask\","
            + "\"node\":رقم العنصر أو -1,\"text\":\"نص الكتابة أو اسم التطبيق أو "
            + "نص الزر أو سؤالك\",\"hour\":0-23,\"minute\":0-59,"
            + "\"reason_ar\":\"سبب قصير بالعربية\",\"dangerous\":true/false}]} "
            + "بحد أقصى 8 خطوات. فضّل node من القائمة، واذكر نص الزر في text أيضًا. "
            + "dangerous=true لأي خطوة ترسل أو تدفع أو تشتري أو تحذف أو تثبّت. "
            + "لا تكتب كلمات مرور أو رموز تحقق أبدًا؛ استخدم ask واطلب من المستخدم "
            + "إدخالها بنفسه. إن لم تفهم المهمة استخدم ask بسؤال واضح بالعربية.";

    private static volatile boolean plannerRunning;

    private static void runPlanner(final String command, final String provider,
                                   final int gen, final Runnable next) {
        if (plannerRunning) {
            error("في مهمة ذكاء شغالة الآن. أوقفها أولًا من الزر العائم.");
            later(next, 300);
            return;
        }
        final String apiKey = Prefs.loadProviderKey(appCtx, provider);
        if (apiKey == null || apiKey.isEmpty()) {
            error("ما قدرت أقرأ مفتاح " + Prefs.providerLabel(provider)
                    + " المحفوظ. الصقه من جديد في الإعدادات.");
            later(next, 300);
            return;
        }
        final String model = Prefs.providerModel(appCtx, provider);
        plannerRunning = true;
        step("ما فهمتها محليًا، أسأل " + Prefs.providerLabel(provider) + "…");
        new Thread(() -> {
            try {
                plannerLoop(command, provider, apiKey, model, gen, next);
            } finally {
                plannerRunning = false;
            }
        }, "naffidha-planner").start();
    }

    private static void plannerLoop(String command, String provider, String apiKey,
                                    String model, int gen, Runnable next) {
        AgentService service = AgentService.get();
        List<AgentService.Node> nodes = service != null
                ? service.snapshot(80) : new ArrayList<>();
        StringBuilder prompt = new StringBuilder();
        prompt.append("مهمة المستخدم: ").append(command).append('\n');
        prompt.append("عناصر الشاشة الظاهرة الآن:\n");
        for (AgentService.Node n : nodes) {
            if (n.password) continue;
            // Editable fields: send the hint/description only, never the
            // text the user typed into them.
            String label = n.editable ? n.desc : n.label();
            prompt.append('[').append(n.index).append("] ");
            prompt.append(label.isEmpty() ? "(بلا نص)" : "\"" + label + "\"");
            if (n.clickable) prompt.append(" قابل-للنقر");
            if (n.editable) prompt.append(" حقل-كتابة");
            prompt.append('\n');
        }
        prompt.append("تطبيقات مثبتة: ");
        List<String> apps = installedAppLabels(60);
        for (int i = 0; i < apps.size(); i++) {
            if (i > 0) prompt.append("، ");
            prompt.append(apps.get(i));
        }
        prompt.append("\nخطط الخطوات ورد JSON فقط.");

        AiProviders.Result result = AiProviders.plan(appCtx, provider, apiKey, model,
                PLANNER_SYSTEM, prompt.toString());
        if (!alive(gen)) return;
        if (!result.ok) {
            error(result.error);
            Overlay.showErrorCard("خطأ من " + Prefs.providerLabel(provider),
                    result.error, result.errorDetail);
            later(next, 300);
            return;
        }
        List<AgentJson.Action> steps = AgentJson.parseSteps(result.text);
        if (steps.isEmpty()) {
            error("ما فهمت هذا الأمر، وردّ الذكاء ما كان واضحًا. جرّب صياغة أبسط: "
                    + "«افتح المتجر»، «عاير منبه سبعة الصبح»");
            later(next, 300);
            return;
        }
        boolean allOk = true;
        for (AgentJson.Action action : steps) {
            if (!alive(gen)) return;
            if (service != null && service.hasPasswordField()
                    && !"done".equals(action.action) && !"ask".equals(action.action)) {
                Overlay.showTextCard("توقفت لحمايتك",
                        "ظهر حقل كلمة مرور أو رمز تحقق. أدخله بنفسك، "
                                + "ثم قل الأمر من جديد. أنا لا أكتب أسرارًا أبدًا.");
                error("ظهر حقل كلمة مرور/رمز تحقق. أدخله بنفسك ثم قل الأمر من جديد.");
                later(next, 300);
                return;
            }
            String reason = action.reasonAr.isEmpty()
                    ? defaultReason(action) : action.reasonAr;
            step("ينفّذ: " + reason);
            boolean dangerous = action.dangerous || AgentJson.looksDangerous(reason)
                    || ("tap".equals(action.action)
                        && AgentJson.looksDangerous(action.text));
            if (dangerous && Prefs.confirmDangerous(appCtx)
                    && !"done".equals(action.action) && !"ask".equals(action.action)) {
                boolean confirmed = confirmBlocking("خطوة حساسة — أنفّذ؟",
                        reason + "\n\nهذه الخطوة قد ترسل أو تدفع أو تحذف أو تثبّت.");
                if (!confirmed) {
                    done("ألغيت الخطوة الحساسة، ما نفّذت شيئًا منها.");
                    later(next, 300);
                    return;
                }
            }
            if (!alive(gen)) return;
            boolean ok = executePlannedStep(action, service, nodes);
            if (!ok) allOk = false;
            if ("done".equals(action.action)) {
                done(reason.isEmpty() ? "تم، خلصت المهمة." : reason);
                learnSimplePlan(command, steps);
                later(next, 400);
                return;
            }
            if ("ask".equals(action.action)) {
                String question = action.text.isEmpty() ? reason : action.text;
                Overlay.showTextCard("أحتاج منك معلومة", question);
                error(question);
                later(next, 300);
                return;
            }
            sleep(1000);
        }
        if (allOk) {
            done("تم، نفّذت الخطوات.");
            learnSimplePlan(command, steps);
        } else {
            error("نفّذت ما قدرت عليه، وبعض الخطوات ما تمت. شوف الشاشة وقل لي وش باقي.");
        }
        later(next, 400);
    }

    private static boolean executePlannedStep(AgentJson.Action action,
                                              AgentService service,
                                              List<AgentService.Node> nodes) {
        switch (action.action) {
            case "tap": {
                if (service == null) return false;
                AgentService.Node node = null;
                if (!action.text.isEmpty()) node = service.findByLabel(action.text);
                if (node == null && action.node >= 0 && action.node < nodes.size()) {
                    node = nodes.get(action.node);
                }
                return node != null && service.tapNode(node);
            }
            case "type":
                return service != null && !service.hasPasswordField()
                        && service.typeText(action.text);
            case "swipe": {
                if (service == null) return false;
                String dir = Arabic.normalize(action.text);
                int[] size = screenSize();
                if (dir.contains("فوق") || dir.contains("up")) {
                    return service.swipe("up", size[0], size[1]);
                }
                if (dir.contains("يمين") || dir.contains("right")) {
                    return service.swipe("right", size[0], size[1]);
                }
                if (dir.contains("يسار") || dir.contains("left")) {
                    return service.swipe("left", size[0], size[1]);
                }
                return service.swipe("down", size[0], size[1]);
            }
            case "back":
                return service != null && service.back();
            case "home":
                return service != null && service.home();
            case "open_app":
                return openApp(action.text);
            case "play_search":
                return playSearch(action.text);
            case "google_search":
                return googleSearch(action.text);
            case "youtube_search":
                return youtubeSearch(action.text);
            case "alarm":
                return action.hour >= 0 && setAlarm(action.hour, action.minute);
            case "wait":
                sleep(2000);
                return true;
            case "done":
            case "ask":
                return true;
            default:
                return false;
        }
    }

    /** Learn a phrase when the AI plan was one simple local step. */
    private static void learnSimplePlan(String command,
                                        List<AgentJson.Action> steps) {
        List<AgentJson.Action> real = new ArrayList<>();
        for (AgentJson.Action a : steps) {
            if (!"done".equals(a.action) && !"wait".equals(a.action)) real.add(a);
        }
        if (real.size() != 1) return;
        AgentJson.Action a = real.get(0);
        String canonical = null;
        if ("open_app".equals(a.action) && !a.text.isEmpty()) {
            canonical = "افتح " + a.text;
        } else if ("play_search".equals(a.action) && !a.text.isEmpty()) {
            canonical = "ابحث عن تطبيق " + a.text;
        } else if ("alarm".equals(a.action) && a.hour >= 0) {
            canonical = "عاير منبه " + a.hour + ":"
                    + String.format(Locale.ROOT, "%02d", a.minute);
        }
        if (canonical != null) Prefs.learn(appCtx, command, canonical);
    }

    // --------------------------------------------------------- visual loop

    private static final String VISUAL_SYSTEM =
            "أنت وكيل تحكم بهاتف أندرويد. ستصلك لقطة شاشة وقائمة عناصر مرقمة "
            + "وهدف المستخدم بالعربية. رد بعنصر JSON واحد فقط دون أي شرح، بهذا الشكل: "
            + "{\"action\":\"tap|type|swipe|back|home|open_app|wait|done|ask\","
            + "\"node\":رقم العنصر أو -1,\"x\":0-1000,\"y\":0-1000,"
            + "\"x2\":0-1000,\"y2\":0-1000,\"text\":\"نص الكتابة أو اسم التطبيق أو سؤالك\","
            + "\"reason_ar\":\"سبب قصير بالعربية\",\"dangerous\":true/false}. "
            + "الإحداثيات نسبية 0-1000 من عرض الشاشة وارتفاعها. فضّل node على الإحداثيات. "
            + "dangerous=true لأي خطوة ترسل أو تدفع أو تشتري أو تحذف أو تثبّت أو تؤكد شراء. "
            + "لا تكتب كلمات مرور أو رموز تحقق أبدًا؛ إن ظهرت استخدم ask واطلب من المستخدم إدخالها بنفسه. "
            + "استخدم done فقط عندما يتحقق الهدف فعلًا، وask عندما تحتاج معلومة من المستخدم.";

    private static void runVisual(final String goal) {
        AgentService service = requireService();
        if (service == null) return;
        if (visualRunning) {
            error("في مهمة ذكاء بصري شغالة الآن. أوقفها أولًا من الزر العائم.");
            return;
        }
        final String apiKey = Prefs.loadKey(appCtx);
        if (apiKey == null || apiKey.isEmpty()) {
            error("ما قدرت أقرأ مفتاح Gemini المحفوظ. الصقه من جديد في الإعدادات.");
            return;
        }
        final String model = Prefs.model(appCtx);
        visualRunning = true;
        stopRequested = false;
        step("يفكّر بالذكاء البصري…");
        new Thread(() -> {
            try {
                visualLoop(service, goal, apiKey, model);
            } finally {
                visualRunning = false;
            }
        }, "naffidha-visual").start();
    }

    private static void visualLoop(AgentService service, String goal,
                                   String apiKey, String model) {
        List<String> history = new ArrayList<>();
        for (int stepIndex = 1; stepIndex <= 12; stepIndex++) {
            if (stopRequested) {
                done("أوقفت المهمة.");
                return;
            }
            if (service.hasPasswordField()) {
                Overlay.showTextCard("توقفت لحمايتك",
                        "ظهر حقل كلمة مرور أو رمز تحقق. أدخله بنفسك، "
                                + "ثم قل الأمر من جديد لأكمل. أنا لا أكتب أسرارًا أبدًا.");
                error("ظهر حقل كلمة مرور/رمز تحقق. أدخله بنفسك ثم قل الأمر من جديد.");
                return;
            }

            step("ينفّذ… خطوة " + stepIndex + " من ١٢");
            boolean pillWasVisible = Overlay.hideForScreenshot();
            sleep(280);
            Bitmap shot = service.screenshotBlocking(5000);
            Overlay.restoreAfterScreenshot(pillWasVisible);
            if (shot == null) {
                error("تعذّرت لقطة الشاشة. تأكد أن خدمة إمكانية الوصول مفعّلة وجرّب مجددًا.");
                return;
            }
            int screenW = shot.getWidth();
            int screenH = shot.getHeight();
            String jpegBase64 = encodeJpeg(shot);
            shot.recycle();
            if (jpegBase64 == null) {
                error("تعذّر تجهيز لقطة الشاشة للإرسال.");
                return;
            }

            List<AgentService.Node> nodes = service.snapshot(80);
            String prompt = buildVisualPrompt(goal, stepIndex, history, nodes,
                    screenW, screenH);
            AiProviders.Result result = AiProviders.visual(
                    appCtx, apiKey, model, VISUAL_SYSTEM, prompt, jpegBase64);
            if (result.ok && !result.modelUsed.isEmpty()) {
                model = result.modelUsed;
            }
            if (stopRequested) {
                done("أوقفت المهمة.");
                return;
            }
            if (!result.ok) {
                showProviderError(result);
                return;
            }
            AgentJson.Action action = AgentJson.parseAction(result.text);
            if (!action.valid) {
                history.add("خطوة " + stepIndex + ": رد غير مفهوم من النموذج");
                sleep(600);
                continue;
            }
            String reason = action.reasonAr.isEmpty()
                    ? defaultReason(action) : action.reasonAr;
            step("ينفّذ: " + reason);

            AgentService.Node targetNode = null;
            if (action.node >= 0 && action.node < nodes.size()) {
                targetNode = nodes.get(action.node);
            }
            boolean dangerous = action.dangerous
                    || AgentJson.looksDangerous(reason)
                    || (targetNode != null
                        && AgentJson.looksDangerous(targetNode.label()));
            if (dangerous && Prefs.confirmDangerous(appCtx)
                    && !"done".equals(action.action) && !"ask".equals(action.action)) {
                boolean confirmed = confirmBlocking("خطوة حساسة — أنفّذ؟",
                        reason + "\n\nهذه الخطوة قد ترسل أو تدفع أو تحذف أو تثبّت.");
                if (!confirmed) {
                    done("ألغيت الخطوة الحساسة، ما نفّذت شيئًا منها.");
                    return;
                }
            }
            if (stopRequested) {
                done("أوقفت المهمة.");
                return;
            }

            history.add("خطوة " + stepIndex + ": " + action.action + " — " + reason);
            switch (action.action) {
                case "done":
                    done(reason.isEmpty() ? "تم، خلصت المهمة." : reason);
                    return;
                case "ask": {
                    String question = action.text.isEmpty() ? reason : action.text;
                    Overlay.showTextCard("أحتاج منك معلومة", question);
                    error(question);
                    return;
                }
                case "tap":
                    if (targetNode != null) {
                        service.tapNode(targetNode);
                    } else if (action.x >= 0 && action.y >= 0) {
                        service.tapAt(action.x * screenW / 1000,
                                action.y * screenH / 1000);
                    } else {
                        history.add("نقر بلا هدف واضح");
                    }
                    break;
                case "type":
                    if (service.hasPasswordField()) {
                        error("ظهر حقل كلمة مرور/رمز تحقق. أدخله بنفسك ثم قل الأمر من جديد.");
                        return;
                    }
                    if (targetNode != null && targetNode.editable && !targetNode.password) {
                        service.typeInto(targetNode, action.text);
                    } else {
                        service.typeText(action.text);
                    }
                    break;
                case "swipe":
                    if (action.x >= 0 && action.y >= 0
                            && action.x2 >= 0 && action.y2 >= 0) {
                        service.swipePoints(action.x * screenW / 1000,
                                action.y * screenH / 1000,
                                action.x2 * screenW / 1000,
                                action.y2 * screenH / 1000);
                    } else {
                        String dir = Arabic.normalize(action.text);
                        int[] size = screenSize();
                        if (dir.contains("تحت") || dir.contains("down")) {
                            service.swipe("down", size[0], size[1]);
                        } else if (dir.contains("فوق") || dir.contains("up")) {
                            service.swipe("up", size[0], size[1]);
                        } else if (dir.contains("يمين") || dir.contains("right")) {
                            service.swipe("right", size[0], size[1]);
                        } else if (dir.contains("يسار") || dir.contains("left")) {
                            service.swipe("left", size[0], size[1]);
                        } else {
                            service.swipe("down", size[0], size[1]);
                        }
                    }
                    break;
                case "back":
                    service.back();
                    break;
                case "home":
                    service.home();
                    break;
                case "open_app":
                    if (!openApp(action.text)) {
                        history.add("ما لقيت تطبيق " + action.text);
                    }
                    break;
                case "wait":
                    sleep(2000);
                    break;
                default:
                    break;
            }
            sleep(1300);
        }
        error("وصلت لحد ١٢ خطوة وما خلصت المهمة كاملة. "
                + "جرّب تقسيمها لأمرين أبسط، أو أكمل يدويًا من هنا.");
    }

    private static String buildVisualPrompt(String goal, int stepIndex,
                                            List<String> history,
                                            List<AgentService.Node> nodes,
                                            int screenW, int screenH) {
        StringBuilder b = new StringBuilder();
        b.append("هدف المستخدم: ").append(goal).append('\n');
        b.append("هذه الخطوة ").append(stepIndex).append(" من 12 كحد أقصى.\n");
        if (!history.isEmpty()) {
            b.append("ما تم حتى الآن:\n");
            for (String h : history) b.append("- ").append(h).append('\n');
        }
        b.append("عناصر الشاشة الحالية (المركز بإحداثيات نسبية 0-1000):\n");
        for (AgentService.Node n : nodes) {
            b.append('[').append(n.index).append("] ");
            String label = n.label();
            b.append(label.isEmpty() ? "(بلا نص)" : "\"" + label + "\"");
            if (n.clickable) b.append(" قابل-للنقر");
            if (n.editable) b.append(" حقل-كتابة");
            if (n.password) b.append(" كلمة-مرور");
            if (screenW > 0 && screenH > 0) {
                b.append(" @").append(n.centerX() * 1000 / screenW)
                        .append(',').append(n.centerY() * 1000 / screenH);
            }
            b.append('\n');
        }
        b.append("اختر الخطوة التالية الواحدة فقط ورد JSON فقط.");
        return b.toString();
    }

    private static String defaultReason(AgentJson.Action action) {
        switch (action.action) {
            case "tap": return "أضغط عنصرًا على الشاشة";
            case "type": return "أكتب نصًا";
            case "swipe": return "أمرّر الشاشة";
            case "back": return "أرجع";
            case "home": return "أروح للرئيسية";
            case "open_app": return "أفتح " + action.text;
            case "play_search": return "أبحث في المتجر عن " + action.text;
            case "google_search": return "أبحث في جوجل عن " + action.text;
            case "youtube_search": return "أبحث في يوتيوب عن " + action.text;
            case "alarm": return "أعاير المنبه";
            case "wait": return "أنتظر تحميل الشاشة";
            case "done": return "تم، خلصت المهمة";
            case "ask": return "أحتاج معلومة منك";
            default: return "أنفّذ خطوة";
        }
    }

    private static String encodeJpeg(Bitmap shot) {
        try {
            Bitmap scaled = shot;
            int maxWidth = 720;
            if (shot.getWidth() > maxWidth) {
                int height = (int) ((long) shot.getHeight() * maxWidth / shot.getWidth());
                scaled = Bitmap.createScaledBitmap(shot, maxWidth, height, true);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 70, out);
            if (scaled != shot) scaled.recycle();
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    private static void showProviderError(AiProviders.Result result) {
        error(result.error);
        Overlay.showErrorCard("خطأ من مزود الذكاء", result.error, result.errorDetail);
    }

    public static void copyToClipboard(String label, String text) {
        if (appCtx == null) return;
        ClipboardManager cm = (ClipboardManager)
                appCtx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            MAIN.post(() -> Toast.makeText(appCtx,
                    "نسخت التفاصيل.", Toast.LENGTH_SHORT).show());
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {}
    }
}
