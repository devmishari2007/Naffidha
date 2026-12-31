package com.defha.naffidha;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * «نفّذها» home: hero mic, three permission cards, typed command,
 * example chips, mode switch, Gemini settings, safety toggle, history.
 * Arabic RTL, dark violet/cyan, no dead buttons.
 */
public class MainActivity extends Activity {
    private TextView statusView;
    private TextView micPermButton;
    private TextView accessPermButton;
    private TextView overlayPermButton;
    private TextView localModeButton;
    private TextView smartModeButton;
    private TextView visualModeButton;
    private TextView modeDesc;
    private EditText commandField;
    private final java.util.List<ProviderUi> providerUis = new java.util.ArrayList<>();
    private final java.util.Map<String, TextView> plannerChips =
            new java.util.LinkedHashMap<>();
    private LinearLayout learnedBox;
    private LinearLayout routinesBox;
    private TextView offlineBadge;

    private static final class ProviderUi {
        String provider;
        EditText keyField;
        EditText modelField;
        TextView state;
        TextView result;
        TextView copyError;
        String lastErrorDetail = "";
    }
    private TextView confirmToggle;
    private LinearLayout historyBox;
    private TextView pillButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Executor.init(this);
        setContentView(buildUi());
        Executor.setStatusListener((message, busy) -> runOnUiThread(() -> {
            statusView.setText(message);
            if (!busy) refreshHistory();
        }));
        handleTeachIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleTeachIntent(intent);
    }

    /** After recording, ask the routine's spoken name and save it. */
    private void handleTeachIntent(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("teach_name", false)) return;
        intent.removeExtra("teach_name");
        java.util.List<Routines.Routine> pending =
                Routines.decode(Prefs.pendingRoutineRaw(this));
        if (pending.isEmpty()) return;
        final Routines.Routine routine = pending.get(0);
        EditText nameField = field("اسم الروتين… مثل: تجهيز الصباح", false);
        new AlertDialog.Builder(this)
                .setTitle("سمّ الروتين (" + routine.steps.size() + " خطوة)")
                .setMessage("قل الاسم ذا بصوتك بعدها وأنفّذه أوفلاين دائمًا.")
                .setView(nameField)
                .setPositiveButton("احفظ", (d, w) -> {
                    String name = nameField.getText().toString().trim();
                    if (name.isEmpty()) name = "روتيني";
                    routine.name = name;
                    Prefs.saveRoutines(this,
                            Routines.upsert(Prefs.routines(this), routine));
                    Prefs.setPendingRoutineRaw(this, "");
                    refreshRoutines();
                    Toast.makeText(this, "حفظت روتين «" + name
                            + "». قله بصوتك وأنفّذه.", Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("إلغاء", (d, w) ->
                        Prefs.setPendingRoutineRaw(this, ""))
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissions();
        refreshMode();
        refreshProviders();
        refreshLearned();
        refreshRoutines();
        refreshLocalModel(null);
        refreshHistory();
        if (Settings.canDrawOverlays(this) && Prefs.pillVisible(this)) {
            Overlay.showPill();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Keep the model fields the user sees as the models actually used.
        for (ProviderUi ui : providerUis) {
            if (ui.modelField != null
                    && !ui.modelField.getText().toString().trim().isEmpty()) {
                Prefs.setProviderModel(this, ui.provider,
                        ui.modelField.getText().toString());
            }
        }
    }

    @Override
    protected void onDestroy() {
        Executor.setStatusListener(null);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshPermissions();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        root.addView(heroCard());
        root.addView(permissionsCard());
        root.addView(commandCard());
        root.addView(routinesCard());
        root.addView(pianoCard());
        root.addView(modeCard());
        root.addView(localModelCard());
        root.addView(providersCard());
        root.addView(learnedCard());
        root.addView(offlineCard());
        root.addView(safetyCard());
        root.addView(historyCard());
        // Developer credits and contact, same order as My Phone,
        // in this app's dark violet card style.
        LinearLayout devCard = Ui.card(this);
        devCard.addView(sectionTitle("معلوماتي"));
        devCard.addView(Ui.spacer(this, 10));
        devCard.addView(DevInfo.card(this, Ui.CARD, Ui.CARD_SOFT,
                Ui.TEXT, Ui.MUTED, 18));
        root.addView(devCard);

        TextView privacy = Ui.text(this,
                "خصوصيتك: وضع «أوفلاين كامل» الافتراضي لا يرسل شيئًا لأي مكان "
                        + "ولا ينزّل مكتبات أو نماذج. الوضع السحابي اختياري مطفأ "
                        + "افتراضيًا، وإن فعّلته بنفسك يرسل أمرك "
                        + "وأسماء العناصر الظاهرة فقط لمزودك وبمفتاحك، والبصري يرسل "
                        + "لقطة شاشة أيضًا. كلمات المرور ورموز التحقق لا تُكتب ولا "
                        + "تُحفظ ولا تُرسل أبدًا. لاعب البيانو يطلب موافقتك على "
                        + "التقاط الشاشة كل جلسة، ويحلّل الإطارات في الذاكرة "
                        + "فقط فلا تُحفظ ولا تُرسل.",
                13, Ui.MUTED);
        privacy.setLineSpacing(0, 1.3f);
        root.addView(privacy);
        return scroll;
    }

    private View heroCard() {
        LinearLayout card = Ui.card(this);
        card.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = Ui.text(this, "نفّذها", 34, Ui.TEXT);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(title);

        TextView subtitle = Ui.text(this,
                "قل الأمر بالعربية… وأنا أنفّذه على هاتفك", 15, Ui.MUTED);
        subtitle.setGravity(Gravity.CENTER);
        card.addView(subtitle);
        card.addView(Ui.spacer(this, 10));
        offlineBadge = Ui.text(this, "", 14, Ui.GREEN);
        offlineBadge.setGravity(Gravity.CENTER);
        offlineBadge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(offlineBadge);
        card.addView(Ui.spacer(this, 14));

        // Big mic button
        LinearLayout micWrap = new LinearLayout(this);
        micWrap.setGravity(Gravity.CENTER);
        Overlay.MicView mic = new Overlay.MicView(this);
        mic.setColor(Color.WHITE);
        LinearLayout micCircle = new LinearLayout(this);
        micCircle.setGravity(Gravity.CENTER);
        micCircle.setBackground(Ui.gradient(this, 60));
        micCircle.setElevation(Ui.dp(this, 10));
        micCircle.addView(mic, new LinearLayout.LayoutParams(
                Ui.dp(this, 54), Ui.dp(this, 54)));
        micCircle.setClickable(true);
        micCircle.setFocusable(true);
        micCircle.setContentDescription("استمع لأمري");
        micCircle.setOnClickListener(v -> Executor.listen(this));
        micWrap.addView(micCircle, new LinearLayout.LayoutParams(
                Ui.dp(this, 112), Ui.dp(this, 112)));
        card.addView(micWrap);
        card.addView(Ui.spacer(this, 14));

        statusView = Ui.text(this, "اضغط الميكروفون وقل مثلًا: افتح المتجر",
                15, Ui.CYAN);
        statusView.setGravity(Gravity.CENTER);
        statusView.setLineSpacing(0, 1.25f);
        card.addView(statusView);
        return card;
    }

    private View permissionsCard() {
        LinearLayout card = Ui.card(this);
        card.addView(sectionTitle("الصلاحيات الثلاث"));
        card.addView(Ui.spacer(this, 6));
        TextView hint = Ui.text(this,
                "بدونها لا أستطيع السماع أو لمس الشاشة أو الظهور فوق التطبيقات.",
                13, Ui.MUTED);
        card.addView(hint);
        card.addView(Ui.spacer(this, 12));

        micPermButton = permissionRow(card, "الميكروفون",
                "لسماع أوامرك الصوتية", v -> requestPermissions(
                        new String[]{Manifest.permission.RECORD_AUDIO}, 11));
        accessPermButton = permissionRow(card, "إمكانية الوصول",
                "لقراءة الشاشة والضغط والكتابة نيابة عنك", v -> {
                    Toast.makeText(this,
                            "فعّل «نفّذها» من قائمة الخدمات المثبتة",
                            Toast.LENGTH_LONG).show();
                    try {
                        startActivity(new Intent(
                                Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (Exception e) {
                        Toast.makeText(this, "افتح الإعدادات ← إمكانية الوصول يدويًا",
                                Toast.LENGTH_LONG).show();
                    }
                });
        overlayPermButton = permissionRow(card, "العرض فوق التطبيقات",
                "لإظهار الزر العائم وبطاقات التأكيد", v -> {
                    try {
                        startActivity(new Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        Toast.makeText(this,
                                "افتح الإعدادات ← التطبيقات ← نفّذها ← العرض فوق التطبيقات",
                                Toast.LENGTH_LONG).show();
                    }
                });

        pillButton = Ui.softButton(this, "إظهار الزر العائم");
        pillButton.setOnClickListener(v -> {
            if (Settings.canDrawOverlays(this)) {
                Overlay.showPill();
                Toast.makeText(this,
                        "الزر العائم ظاهر. اضغطه للاستماع، واسحبه لتحريكه، "
                                + "واضغط مطولًا لإخفائه.",
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, "امنح «العرض فوق التطبيقات» أولًا.",
                        Toast.LENGTH_LONG).show();
            }
        });
        card.addView(Ui.spacer(this, 6));
        card.addView(pillButton);
        return card;
    }

    private TextView permissionRow(LinearLayout card, String name, String desc,
                                   View.OnClickListener onOpen) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.rounded(Ui.CARD_SOFT, 14, this));
        int pad = Ui.dp(this, 12);
        row.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = Ui.dp(this, 10);
        row.setLayoutParams(rowLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView nameView = Ui.text(this, name, 16, Ui.TEXT);
        nameView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        texts.addView(nameView);
        texts.addView(Ui.text(this, desc, 13, Ui.MUTED));
        row.addView(texts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView button = Ui.primaryButton(this, "فتح");
        button.setOnClickListener(onOpen);
        row.addView(button);
        card.addView(row);
        return button;
    }

    private View commandCard() {
        LinearLayout card = Ui.card(this);
        card.addView(sectionTitle("أمر مكتوب"));
        card.addView(Ui.spacer(this, 10));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        commandField = field("اكتب أمرك هنا… مثل: عاير منبه سبعة الصبح", false);
        commandField.setImeOptions(EditorInfo.IME_ACTION_GO);
        commandField.setOnEditorActionListener((v, actionId, event) -> {
            runTypedCommand();
            return true;
        });
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        fieldLp.setMarginEnd(Ui.dp(this, 10));
        commandField.setLayoutParams(fieldLp);
        row.addView(commandField);

        TextView run = Ui.primaryButton(this, "نفّذ");
        run.setOnClickListener(v -> runTypedCommand());
        row.addView(run);
        card.addView(row);
        card.addView(Ui.spacer(this, 12));

        // Example chips from the video + essentials
        String[] examples = {
                "افتح المتجر",
                "ابحث عن تطبيق Planivo",
                "حمّل التطبيق",
                "روح ChatGPT واسأله شو الأخبار اليوم",
                "عاير منبه سبعة الصبح",
                "احتاج الى الذهاب الى جيمينا",
                "افتح المتجر وابحث عن تطبيق Planivo",
                "اقرأ الشاشة",
                "العب لعبة البيانو",
                "فوت لي على لعبة البيانو والعب",
                "شغّل الكشاف",
                "كم الساعة",
                "احسب خمسة زائد ثلاثة",
                "اضغط على اللون الأحمر",
                "علّمها روتين جديد",
                "وضع النوم",
        };
        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        for (String example : examples) {
            TextView chip = Ui.softButton(this, example);
            chip.setTextSize(13);
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            chipLp.setMarginEnd(Ui.dp(this, 8));
            chip.setLayoutParams(chipLp);
            chip.setOnClickListener(v -> {
                commandField.setText(example);
                Executor.execute(this, example);
            });
            chips.addView(chip);
        }
        chipsScroll.addView(chips);
        card.addView(chipsScroll);
        return card;
    }

    private void runTypedCommand() {
        String command = commandField.getText().toString().trim();
        if (command.isEmpty()) {
            Toast.makeText(this, "اكتب أمرًا أولًا.", Toast.LENGTH_SHORT).show();
            return;
        }
        Executor.execute(this, command);
    }

    // ---------------------------------------------------------- piano card

    private TextView pianoStatsView;
    private TextView pianoLinesToggle;
    private final java.util.Map<Integer, TextView> pianoLaneChips =
            new java.util.LinkedHashMap<>();

    private View pianoCard() {
        LinearLayout card = Ui.card(this);
        card.addView(sectionTitle("لاعب البيانو"));
        card.addView(Ui.spacer(this, 6));
        TextView hint = Ui.text(this,
                "قل «العب لعبة البيانو» أو «فوت لي على لعبة البيانو والعب»: "
                        + "أفتح اللعبة وألعبها بنفسي. اللعب لا يحتاج ذكاءً؛ "
                        + "محرك بكسلات محلي سريع يرى البلاطات وينقرها. "
                        + "بيطلب أندرويد موافقتك على التقاط الشاشة كل جلسة، "
                        + "والإطارات تُحلَّل في الذاكرة فقط فلا تُحفظ ولا تُرسل. "
                        + "الإيقاف فورًا من الحبة أو الإشعار أو بقول «وقف اللعب».",
                13, Ui.MUTED);
        hint.setLineSpacing(0, 1.3f);
        card.addView(hint);
        card.addView(Ui.spacer(this, 12));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        TextView demo = Ui.primaryButton(this, "شاشة العرض والتدريب");
        LinearLayout.LayoutParams demoLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f);
        demoLp.setMarginEnd(Ui.dp(this, 8));
        demo.setLayoutParams(demoLp);
        demo.setOnClickListener(v -> {
            requestNotificationPermission();
            startActivity(new Intent(this, PianoDemoActivity.class));
        });
        row.addView(demo);

        TextView play = Ui.softButton(this, "العب لعبة البيانو");
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        playLp.setMarginEnd(Ui.dp(this, 8));
        play.setLayoutParams(playLp);
        play.setOnClickListener(v -> {
            requestNotificationPermission();
            Executor.execute(this, "العب لعبة البيانو");
        });
        row.addView(play);

        TextView stop = Ui.softButton(this, "وقف اللعب");
        stop.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f));
        stop.setOnClickListener(v -> Executor.stopPiano());
        row.addView(stop);
        card.addView(row);
        card.addView(Ui.spacer(this, 12));

        card.addView(Ui.text(this, "المعايرة (تُحفظ على هاتفك)", 14, Ui.TEXT));
        card.addView(Ui.spacer(this, 8));

        // Lanes selector
        LinearLayout lanesRow = new LinearLayout(this);
        lanesRow.setOrientation(LinearLayout.HORIZONTAL);
        lanesRow.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        lanesRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lanesLabel = Ui.text(this, "المسارات", 13, Ui.MUTED);
        lanesRow.addView(lanesLabel, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        for (int lanes = 4; lanes <= 6; lanes++) {
            final int value = lanes;
            TextView chip = Ui.softButton(this, String.valueOf(lanes));
            chip.setTextSize(13);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    Ui.dp(this, 52), LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(Ui.dp(this, 8));
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                Prefs.setPianoLanes(this, value);
                refreshPianoCalibration();
            });
            pianoLaneChips.put(lanes, chip);
            lanesRow.addView(chip);
        }
        card.addView(lanesRow);
        card.addView(Ui.spacer(this, 10));

        card.addView(calibrationSlider("موضع خط الإصابة",
                Prefs.pianoHitPercent(this), 60, 95, "%",
                value -> Prefs.setPianoHitPercent(this, value)));
        card.addView(calibrationSlider("الحساسية",
                Prefs.pianoSensitivity(this), 0, 100, "",
                value -> Prefs.setPianoSensitivity(this, value)));
        card.addView(calibrationSlider("تأخير النقر",
                Prefs.pianoTapDelayMs(this), 0, 200, "ms",
                value -> Prefs.setPianoTapDelayMs(this, value)));

        LinearLayout linesRow = new LinearLayout(this);
        linesRow.setOrientation(LinearLayout.HORIZONTAL);
        linesRow.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        linesRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView linesLabel = Ui.text(this,
                "إظهار خطوط المسارات فوق اللعبة للمعايرة", 13, Ui.MUTED);
        linesLabel.setLineSpacing(0, 1.25f);
        linesRow.addView(linesLabel, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        pianoLinesToggle = Ui.softButton(this, "معطّل");
        pianoLinesToggle.setOnClickListener(v -> {
            boolean next = !Prefs.pianoShowLines(this);
            Prefs.setPianoShowLines(this, next);
            refreshPianoCalibration();
            if (next && Settings.canDrawOverlays(this)) {
                Overlay.showCalibrationLines(Prefs.pianoLanes(this),
                        Prefs.pianoHitPercent(this) / 100f);
                Toast.makeText(this,
                        "الخطوط ظاهرة للمعايرة. عطّلها هنا لإخفائها.",
                        Toast.LENGTH_LONG).show();
            } else {
                Overlay.hideCalibrationLines();
            }
        });
        linesRow.addView(pianoLinesToggle);
        card.addView(Ui.spacer(this, 6));
        card.addView(linesRow);
        card.addView(Ui.spacer(this, 10));

        pianoStatsView = Ui.text(this,
                "جرّب شاشة العرض أولًا: نفس المحرك يلعب بلاطاتنا من بكسلاتها.",
                13, Ui.MUTED);
        pianoStatsView.setLineSpacing(0, 1.3f);
        card.addView(pianoStatsView);
        refreshPianoCalibration();
        return card;
    }

    private interface SliderSink {
        void onValue(int value);
    }

    private View calibrationSlider(String label, int initial, int min, int max,
                                   String unit, SliderSink sink) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView valueView = Ui.text(this,
                label + ": " + initial + unit, 13, Ui.TEXT);
        box.addView(valueView);
        SeekBar bar = new SeekBar(this);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        bar.setMax(max - min);
        bar.setProgress(initial - min);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar,
                                                    int progress, boolean fromUser) {
                int value = min + progress;
                valueView.setText(label + ": " + value + unit);
                sink.onValue(value);
                if (Prefs.pianoShowLines(MainActivity.this)
                        && Settings.canDrawOverlays(MainActivity.this)) {
                    Overlay.showCalibrationLines(Prefs.pianoLanes(MainActivity.this),
                            Prefs.pianoHitPercent(MainActivity.this) / 100f);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        box.addView(bar);
        return box;
    }

    private void refreshPianoCalibration() {
        int lanes = Prefs.pianoLanes(this);
        for (java.util.Map.Entry<Integer, TextView> kv : pianoLaneChips.entrySet()) {
            boolean active = kv.getKey() == lanes;
            kv.getValue().setBackground(active
                    ? Ui.gradient(this, 12) : Ui.rounded(Ui.CARD_SOFT, 12, this));
            kv.getValue().setTextColor(active ? Color.WHITE : Ui.TEXT);
        }
        if (pianoLinesToggle != null) {
            boolean on = Prefs.pianoShowLines(this);
            pianoLinesToggle.setText(on ? "مفعّل" : "معطّل");
            pianoLinesToggle.setBackground(on
                    ? Ui.gradient(this, 12) : Ui.rounded(Ui.CARD_SOFT, 12, this));
            pianoLinesToggle.setTextColor(on ? Color.WHITE : Ui.MUTED);
        }
    }

    private void requestNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, 12);
        }
    }

    private View modeCard() {
        LinearLayout card = Ui.card(this);
        card.addView(sectionTitle("طريقة التنفيذ"));
        card.addView(Ui.spacer(this, 12));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        localModeButton = modeButton(row, "أوفلاين كامل", Prefs.MODE_LOCAL, true);
        smartModeButton = modeButton(row, "سحابي عند الحاجة", Prefs.MODE_SMART, true);
        visualModeButton = modeButton(row, "سحابي بصري", Prefs.MODE_VISUAL, false);

        card.addView(row);
        card.addView(Ui.spacer(this, 10));

        modeDesc = Ui.text(this, "", 13, Ui.MUTED);
        modeDesc.setLineSpacing(0, 1.3f);
        card.addView(modeDesc);
        return card;
    }

    private TextView modeButton(LinearLayout row, String label, String mode,
                                boolean marginEnd) {
        TextView button = Ui.softButton(this, label);
        button.setTextSize(13);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (marginEnd) lp.setMarginEnd(Ui.dp(this, 8));
        button.setLayoutParams(lp);
        button.setOnClickListener(v -> {
            Prefs.setMode(this, mode);
            refreshMode();
            if (Prefs.MODE_SMART.equals(mode) && !Prefs.hasAnyKey(this)) {
                Toast.makeText(this,
                        "أضف مفتاحًا مجانيًا من Groq أو OpenRouter في البطاقة التالية.",
                        Toast.LENGTH_LONG).show();
            }
            if (Prefs.MODE_VISUAL.equals(mode) && !Prefs.hasKey(this)) {
                Toast.makeText(this,
                        "الذكاء البصري يحتاج مفتاح Gemini في البطاقة التالية.",
                        Toast.LENGTH_LONG).show();
            }
        });
        row.addView(button);
        return button;
    }

    // ------------------------------------------------ heavy local model

    private final java.util.Map<String, TextView> modelStateViews =
            new java.util.LinkedHashMap<>();
    private final java.util.Map<String, TextView> modelActionViews =
            new java.util.LinkedHashMap<>();
    private TextView modelTestResult;

    private View localModelCard() {
        LinearLayout card = Ui.card(this);
        card.addView(sectionTitle("النموذج المحلي الثقيل — يفهم كل اللهجات أوفلاين"));
        card.addView(Ui.spacer(this, 6));
        TextView hint = Ui.text(this,
                "نموذج ذكاء حقيقي يعمل على هاتفك فقط بعد تنزيله بزرّك "
                        + "(لا ينزّل شيئًا من نفسه أبدًا). القواعد الفورية أولًا، "
                        + "وإن ما فهمت يتدخل النموذج ويفهم لهجتك أو فصحاك "
                        + "وينفّذ على عناصر الشاشة، بلا نت وبلا لقطة شاشة. "
                        + "الأمر يأخذ ثواني على هاتفك، وأول أمر بعد فتح "
                        + "التطبيق أبطأ لتحميل النموذج.",
                13, Ui.MUTED);
        hint.setLineSpacing(0, 1.35f);
        card.addView(hint);
        for (LocalModelEngine.Tier tier : LocalModelEngine.Tier.values()) {
            card.addView(Ui.spacer(this, 14));
            card.addView(modelTierBlock(tier));
        }
        card.addView(Ui.spacer(this, 16));
        TextView testLabel = Ui.text(this, "اختبر فهمه بجملة لهجة", 14, Ui.TEXT);
        card.addView(testLabel);
        card.addView(Ui.spacer(this, 8));
        final EditText testField = field("بغيت نمشي للواتساب", false);
        testField.setText("بغيت نمشي للواتساب");
        card.addView(testField);
        card.addView(Ui.spacer(this, 8));
        TextView testButton = Ui.primaryButton(this, "اختبر الفهم أوفلاين");
        testButton.setOnClickListener(v -> runModelTest(
                testField.getText().toString().trim()));
        card.addView(testButton);
        card.addView(Ui.spacer(this, 8));
        modelTestResult = Ui.text(this, "", 13, Ui.MUTED);
        modelTestResult.setLineSpacing(0, 1.35f);
        card.addView(modelTestResult);
        card.addView(Ui.spacer(this, 12));
        final TextView legal = Ui.text(this,
                "إشعارات قانونية: محرك الاستدلال llama.cpp (MIT، "
                        + "© The ggml authors). النموذجان Qwen2.5-1.5B-Instruct "
                        + "وQwen3-4B-Instruct-2507 (Apache-2.0، "
                        + "© Alibaba Cloud / Qwen Team، ملفات GGUF مكمّمة Q4_K_M "
                        + "من Hugging Face). النموذج يعمل على جهازك فقط؛ "
                        + "لا تُرسل أوامرك لأي خادم في هذا الوضع.",
                11, Ui.MUTED);
        legal.setLineSpacing(0, 1.3f);
        legal.setVisibility(View.GONE);
        TextView legalToggle = Ui.softButton(this, "الإشعارات القانونية");
        legalToggle.setOnClickListener(v -> legal.setVisibility(
                legal.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE));
        card.addView(legalToggle);
        card.addView(Ui.spacer(this, 6));
        card.addView(legal);
        ModelDownloadService.setListener((tierName, done, total, running, msg) ->
                runOnUiThread(() -> refreshLocalModel(msg)));
        return card;
    }

    private View modelTierBlock(final LocalModelEngine.Tier tier) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView title = Ui.text(this,
                "«" + tier.label + "» — " + tier.modelName, 15, Ui.TEXT);
        block.addView(title);
        block.addView(Ui.spacer(this, 4));
        TextView size = Ui.text(this,
                "الحجم الدقيق قبل التنزيل: " + tier.sizeLabel()
                        + "\nالمكان: " + LocalModelEngine.modelDir(this).getAbsolutePath(),
                12, Ui.MUTED);
        size.setLineSpacing(0, 1.3f);
        block.addView(size);
        block.addView(Ui.spacer(this, 6));
        TextView state = Ui.text(this, "", 13, Ui.MUTED);
        state.setLineSpacing(0, 1.3f);
        block.addView(state);
        modelStateViews.put(tier.name(), state);
        block.addView(Ui.spacer(this, 8));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView action = Ui.primaryButton(this, "نزّل بزرّي");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginEnd(Ui.dp(this, 8));
        action.setLayoutParams(lp);
        action.setOnClickListener(v -> onModelAction(tier));
        row.addView(action);
        modelActionViews.put(tier.name(), action);
        TextView delete = Ui.softButton(this, "حذف");
        delete.setOnClickListener(v -> {
            ModelDownloadService.cancel();
            LocalModelEngine.get().free();
            java.io.File f = LocalModelEngine.modelFile(this, tier);
            java.io.File part = LocalModelEngine.partFile(this, tier);
            boolean gone = (!f.exists() || f.delete())
                    && (!part.exists() || part.delete());
            Toast.makeText(this, gone
                    ? "حذفت نموذج «" + tier.label + "» وجزءه المنزّل."
                    : "ما قدرت أحذف الملف، جرّب من مدير الملفات.",
                    Toast.LENGTH_LONG).show();
            refreshLocalModel(null);
        });
        row.addView(delete);
        block.addView(row);
        return block;
    }

    private void onModelAction(LocalModelEngine.Tier tier) {
        if (ModelDownloadService.isRunning()
                && tier.name().equals(ModelDownloadService.runningTier())) {
            ModelDownloadService.cancel();
            return;
        }
        if (LocalModelEngine.isReady(this, tier)) {
            Toast.makeText(this, "نموذج «" + tier.label
                    + "» جاهز أوفلاين أصلًا ✓", Toast.LENGTH_LONG).show();
            return;
        }
        requestNotificationPermission();
        new AlertDialog.Builder(this)
                .setTitle("تنزيل نموذج «" + tier.label + "»؟")
                .setMessage("بينزّل " + tier.sizeLabel()
                        + " من Hugging Face إلى هاتفك، بزرّك أنت فقط. "
                        + "بعدها يشتغل أوفلاين كاملًا بلا نت. "
                        + "تقدر توقفه وتستكمله، والجزء المنزّل يبقى ظاهرًا.")
                .setPositiveButton("نزّل الآن", (d, w) -> {
                    ModelDownloadService.start(this, tier);
                    refreshLocalModel("بدأ تنزيل «" + tier.label + "»…");
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void refreshLocalModel(String message) {
        for (LocalModelEngine.Tier tier : LocalModelEngine.Tier.values()) {
            TextView state = modelStateViews.get(tier.name());
            TextView action = modelActionViews.get(tier.name());
            if (state == null || action == null) continue;
            java.io.File dest = LocalModelEngine.modelFile(this, tier);
            java.io.File part = LocalModelEngine.partFile(this, tier);
            boolean running = ModelDownloadService.isRunning()
                    && tier.name().equals(ModelDownloadService.runningTier());
            LocalIntent.DownloadState ds = LocalIntent.downloadState(
                    dest.isFile() ? dest.length() : 0,
                    part.isFile() ? part.length() : 0,
                    tier.sizeBytes, true);
            if (running) {
                long have = part.isFile() ? part.length() : 0;
                state.setText(message != null ? message
                        : "ينزّل… " + LocalIntent.percent(have, tier.sizeBytes) + "٪");
                state.setTextColor(Ui.AMBER);
                action.setText("إيقاف التنزيل");
            } else if (ds == LocalIntent.DownloadState.READY) {
                state.setText("جاهز أوفلاين ✓ اكتمل وتحققت بصمته عند التنزيل.");
                state.setTextColor(Ui.GREEN);
                action.setText("جاهز ✓");
            } else if (ds == LocalIntent.DownloadState.PARTIAL) {
                long have = part.length();
                state.setText("منزّل جزئيًا " + LocalIntent.percent(have, tier.sizeBytes)
                        + "٪ — الاستكمال من نفس البايتات.");
                state.setTextColor(Ui.AMBER);
                action.setText("استكمل التنزيل");
            } else if (ds == LocalIntent.DownloadState.CORRUPT) {
                state.setText("الملف غير مكتمل أو لا يطابق الحجم. احذفه ونزّله من جديد.");
                state.setTextColor(Ui.RED);
                action.setText("نزّل بزرّي");
            } else {
                state.setText("غير منزّل. ما بينزّل إلا بزرّك.");
                state.setTextColor(Ui.MUTED);
                action.setText("نزّل بزرّي");
            }
        }
    }

    private void runModelTest(String sentence) {
        if (sentence.isEmpty()) {
            modelTestResult.setText("اكتب جملة لهجة أولًا.");
            return;
        }
        if (LocalModelEngine.readyTier(this) == null) {
            modelTestResult.setText("النموذج غير منزّل بعد. نزّل «سريع» "
                    + "أو «أذكى» بزرّك أولًا، وبعدها الاختبار أوفلاين كامل.");
            modelTestResult.setTextColor(Ui.AMBER);
            return;
        }
        modelTestResult.setText("النموذج يفهم أوفلاين…");
        modelTestResult.setTextColor(Ui.MUTED);
        new Thread(() -> {
            long start = System.currentTimeMillis();
            LocalModelEngine engine = LocalModelEngine.get();
            boolean loaded = engine.ensureLoaded(this);
            String json = loaded ? engine.intentJson(sentence) : "";
            long sec10 = (System.currentTimeMillis() - start) / 100;
            LocalIntent.Intent intent = LocalIntent.parse(json);
            String text = loaded
                    ? "فهمها: " + intent.describeAr()
                            + "\nالنية: " + json
                            + "\nالزمن على هاتفك: " + (sec10 / 10.0) + " ثانية"
                    : "ما قدرت أحمّل النموذج على هاتفك.";
            runOnUiThread(() -> {
                modelTestResult.setText(text);
                modelTestResult.setTextColor(loaded ? Ui.GREEN : Ui.RED);
            });
        }, "naffidha-model-test").start();
    }

    private View providersCard() {
        LinearLayout card = Ui.card(this);
        card.addView(sectionTitle("مخطط الذكاء بمفاتيحك"));
        card.addView(Ui.spacer(this, 6));
        TextView hint = Ui.text(this,
                "اختياري تمامًا، والمحلي يفهم اللهجة والفصحى بدونه. المفاتيح تُحفظ "
                        + "مشفّرة على هاتفك. لا ترسل مفتاحك في المحادثة أبدًا — "
                        + "الصقه هنا فقط.",
                13, Ui.MUTED);
        hint.setLineSpacing(0, 1.3f);
        card.addView(hint);
        card.addView(Ui.spacer(this, 12));

        TextView plannerLabel = Ui.text(this, "المزود المفضّل عند الحاجة", 14, Ui.TEXT);
        card.addView(plannerLabel);
        card.addView(Ui.spacer(this, 8));
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        for (String provider : Prefs.PROVIDERS) {
            TextView chip = Ui.softButton(this, Prefs.providerLabel(provider));
            chip.setTextSize(13);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMarginEnd(Ui.dp(this, 8));
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                Prefs.setPlannerProvider(this, provider);
                refreshProviders();
            });
            plannerChips.put(provider, chip);
            chips.addView(chip);
        }
        card.addView(chips);

        for (String provider : Prefs.PROVIDERS) {
            card.addView(Ui.spacer(this, 16));
            card.addView(providerBlock(provider));
        }
        return card;
    }

    private View providerBlock(String provider) {
        ProviderUi ui = new ProviderUi();
        ui.provider = provider;
        providerUis.add(ui);

        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        block.setBackground(Ui.rounded(Ui.CARD_SOFT, 14, this));
        int pad = Ui.dp(this, 14);
        block.setPadding(pad, pad, pad, pad);

        TextView title = Ui.text(this, Prefs.providerLabel(provider)
                + (Prefs.PROVIDER_GEMINI.equals(provider)
                        ? " — نصي وبصري" : " — مجاني، سريع"), 16, Ui.TEXT);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        block.addView(title);
        block.addView(Ui.spacer(this, 10));

        ui.keyField = field("الصق مفتاح " + Prefs.providerLabel(provider) + " هنا", true);
        block.addView(ui.keyField);
        block.addView(Ui.spacer(this, 8));

        ui.state = Ui.text(this, "", 13, Ui.MUTED);
        block.addView(ui.state);
        block.addView(Ui.spacer(this, 10));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        TextView save = Ui.primaryButton(this, "حفظ");
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        saveLp.setMarginEnd(Ui.dp(this, 8));
        save.setLayoutParams(saveLp);
        save.setOnClickListener(v -> {
            String key = ui.keyField.getText().toString().trim();
            if (key.isEmpty()) {
                Toast.makeText(this, "الصق المفتاح أولًا.", Toast.LENGTH_LONG).show();
                return;
            }
            if (Prefs.saveProviderKey(this, provider, key)) {
                ui.keyField.setText("");
                Toast.makeText(this, "حفظت مفتاح " + Prefs.providerLabel(provider)
                        + " مشفّرًا. افحصه الآن.", Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, "تعذّر حفظ المفتاح على هذا الهاتف.",
                        Toast.LENGTH_LONG).show();
            }
            refreshProviders();
            refreshMode();
        });

        TextView clear = Ui.softButton(this, "مسح");
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        clearLp.setMarginEnd(Ui.dp(this, 8));
        clear.setLayoutParams(clearLp);
        clear.setOnClickListener(v -> {
            Prefs.saveProviderKey(this, provider, "");
            ui.keyField.setText("");
            ui.result.setText("");
            ui.copyError.setVisibility(View.GONE);
            refreshProviders();
            Toast.makeText(this, "مسحت المفتاح المحفوظ.", Toast.LENGTH_SHORT).show();
        });

        TextView getKey = Ui.softButton(this, "مفتاح مجاني");
        getKey.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        getKey.setOnClickListener(v -> openUrl(keyPageUrl(provider)));

        row.addView(save);
        row.addView(clear);
        row.addView(getKey);
        block.addView(row);
        block.addView(Ui.spacer(this, 12));

        block.addView(Ui.text(this, "النموذج", 14, Ui.TEXT));
        block.addView(Ui.spacer(this, 6));
        ui.modelField = field("تلقائي", false);
        ui.modelField.setText(Prefs.providerModel(this, provider));
        ui.modelField.setTextDirection(View.TEXT_DIRECTION_LTR);
        ui.modelField.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        block.addView(ui.modelField);
        block.addView(Ui.spacer(this, 6));
        TextView modelHint = Ui.text(this,
                "اكتب «تلقائي» وأختار نموذجًا يعمل من قائمة "
                        + Prefs.providerLabel(provider)
                        + " الحية، وإن أُوقف نموذجك أبدّله تلقائيًا وأحفظ البديل.",
                12, Ui.MUTED);
        modelHint.setLineSpacing(0, 1.25f);
        block.addView(modelHint);
        block.addView(Ui.spacer(this, 12));

        TextView test = Ui.primaryButton(this, "فحص المفتاح فعليًا");
        test.setOnClickListener(v -> testProvider(ui, test));
        block.addView(test);
        block.addView(Ui.spacer(this, 10));

        ui.result = Ui.text(this, "", 14, Ui.MUTED);
        ui.result.setLineSpacing(0, 1.3f);
        block.addView(ui.result);

        ui.copyError = Ui.softButton(this, "نسخ تفاصيل الخطأ");
        ui.copyError.setVisibility(View.GONE);
        ui.copyError.setOnClickListener(v -> Executor.copyToClipboard(
                "تفاصيل خطأ " + Prefs.providerLabel(provider), ui.lastErrorDetail));
        block.addView(Ui.spacer(this, 8));
        block.addView(ui.copyError);
        return block;
    }

    private String keyPageUrl(String provider) {
        if (Prefs.PROVIDER_GROQ.equals(provider)) return "https://console.groq.com/keys";
        if (Prefs.PROVIDER_OPENROUTER.equals(provider)) return "https://openrouter.ai/keys";
        return "https://aistudio.google.com/apikey";
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "ما قدرت أفتح الرابط: " + url,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void testProvider(ProviderUi ui, TextView testButton) {
        Prefs.setProviderModel(this, ui.provider, ui.modelField.getText().toString());
        final String key = Prefs.loadProviderKey(this, ui.provider);
        if (key == null || key.isEmpty()) {
            ui.result.setTextColor(Ui.RED);
            ui.result.setText("لا يوجد مفتاح محفوظ بعد. الصقه واضغط «حفظ» أولًا.");
            ui.copyError.setVisibility(View.GONE);
            return;
        }
        final String model = Prefs.providerModel(this, ui.provider);
        testButton.setEnabled(false);
        testButton.setText("يفحص… يولّد نصًا حقيقيًا");
        ui.result.setTextColor(Ui.MUTED);
        ui.result.setText("أرسلت طلب توليد فعليًا إلى "
                + Prefs.providerLabel(ui.provider) + "…");
        ui.copyError.setVisibility(View.GONE);
        new Thread(() -> {
            AiProviders.Result result = AiProviders.testKey(this, ui.provider, key, model);
            runOnUiThread(() -> {
                testButton.setEnabled(true);
                testButton.setText("فحص المفتاح فعليًا");
                if (result.ok) {
                    ui.result.setTextColor(Ui.GREEN);
                    StringBuilder msg = new StringBuilder();
                    msg.append("المفتاح يعمل فعلًا بنموذج ")
                            .append(result.modelUsed)
                            .append(". ردّ النموذج: «").append(result.text).append("»");
                    if (!result.note.isEmpty()) {
                        msg.append("\n").append(result.note)
                                .append(" — حفظته لك في حقل النموذج.");
                    }
                    ui.result.setText(msg.toString());
                    ui.modelField.setText(Prefs.providerModel(this, ui.provider));
                    ui.copyError.setVisibility(View.GONE);
                } else {
                    // Partial: list reachable, generation failed — amber,
                    // not green and not a plain red failure.
                    ui.result.setTextColor(result.partial ? Ui.AMBER : Ui.RED);
                    ui.result.setText((result.partial ? "حالة جزئية: " : "")
                            + result.error);
                    ui.lastErrorDetail = result.errorDetail;
                    ui.copyError.setVisibility(View.VISIBLE);
                }
            });
        }, "naffidha-key-test").start();
    }

    private View learnedCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(sectionTitle("تعلّمتها منك"), new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView clear = Ui.softButton(this, "مسح الكل");
        clear.setTextSize(13);
        clear.setOnClickListener(v -> {
            Prefs.clearLearned(this);
            refreshLearned();
        });
        header.addView(clear);
        card.addView(header);
        card.addView(Ui.spacer(this, 6));
        TextView hint = Ui.text(this,
                "عبارات أكّدتها بـ«هل تقصد؟» أو نجح فيها مخطط الذكاء بخطوة بسيطة، "
                        + "أنفّذها محليًا فورًا بعدها بلا نت.",
                13, Ui.MUTED);
        hint.setLineSpacing(0, 1.3f);
        card.addView(hint);
        card.addView(Ui.spacer(this, 10));
        learnedBox = new LinearLayout(this);
        learnedBox.setOrientation(LinearLayout.VERTICAL);
        learnedBox.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.addView(learnedBox);
        return card;
    }

    private void refreshLearned() {
        if (learnedBox == null) return;
        learnedBox.removeAllViews();
        java.util.List<String[]> items = Learned.entries(Prefs.learnedRaw(this));
        if (items.isEmpty()) {
            learnedBox.addView(Ui.text(this,
                    "لسا ما تعلّمت شيئًا. أكّد «هل تقصد؟» مرة وحدة وأحفظها لك.",
                    13, Ui.MUTED));
            return;
        }
        for (String[] item : items) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.rounded(Ui.CARD_SOFT, 12, this));
            int pad = Ui.dp(this, 10);
            row.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = Ui.dp(this, 8);
            row.setLayoutParams(rowLp);

            TextView label = Ui.text(this,
                    "«" + item[0] + "» ← " + item[1], 13, Ui.TEXT);
            label.setLineSpacing(0, 1.25f);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView delete = Ui.softButton(this, "حذف");
            delete.setTextSize(13);
            delete.setOnClickListener(v -> {
                Prefs.forgetLearned(this, item[0]);
                refreshLearned();
            });
            row.addView(delete);
            learnedBox.addView(row);
        }
    }

    private View offlineCard() {
        LinearLayout card = Ui.card(this);
        card.addView(sectionTitle("قوة أوفلاين"));
        card.addView(Ui.spacer(this, 8));
        TextView body = Ui.text(this,
                "كل شيء داخل التطبيق نفسه: فهم لهجة وفصحى، روتينات تعلّمها "
                        + "بنفسك، رؤية بكسلات (بيانو وألوان)، كشاف وموسيقى "
                        + "وحساب ووقت وإعدادات، ونموذج ثقيل اختياري ينزّل بزرّك فقط. "
                        + "والسحابي مطفأ افتراضيًا خلف اختيارك الصريح.\n"
                        + Voice.engineLabel(this),
                13, Ui.MUTED);
        body.setLineSpacing(0, 1.35f);
        card.addView(body);
        return card;
    }

    // ------------------------------------------------------ «علّمها»

    private View routinesCard() {
        LinearLayout card = Ui.card(this);
        card.addView(sectionTitle("علّمها — روتيناتك"));
        card.addView(Ui.spacer(this, 6));
        TextView hint = Ui.text(this,
                "ما لا يعرفه المحرك علّمه مرة: اضغط «علّمها روتين جديد»، "
                        + "سوّ حركاتك في التطبيقات (فتح، ضغط، تمرير)، اضغط "
                        + "إيقاف في الحبة وسمّ الروتين. بعدها قل اسمه بصوتك "
                        + "وأنفّذه أوفلاين دائمًا. ما أسجّل نصوصًا تكتبها ولا "
                        + "كلمات مرور أبدًا.",
                13, Ui.MUTED);
        hint.setLineSpacing(0, 1.35f);
        card.addView(hint);
        card.addView(Ui.spacer(this, 12));

        TextView teach = Ui.primaryButton(this, "علّمها روتين جديد");
        teach.setOnClickListener(v -> Executor.startRecording());
        card.addView(teach);
        card.addView(Ui.spacer(this, 12));

        routinesBox = new LinearLayout(this);
        routinesBox.setOrientation(LinearLayout.VERTICAL);
        routinesBox.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.addView(routinesBox);
        card.addView(Ui.spacer(this, 6));

        TextView workLabel = Ui.text(this,
                "تطبيقات «وضع الشغل» (افصل بفاصلة)", 14, Ui.TEXT);
        card.addView(workLabel);
        card.addView(Ui.spacer(this, 6));
        EditText workField = field("واتساب، تيليجرام", false);
        workField.setText(Prefs.workApps(this));
        workField.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                Prefs.setWorkApps(this, workField.getText().toString());
            }
        });
        card.addView(workField);
        card.addView(Ui.spacer(this, 10));

        TextView sleepLabel = Ui.text(this,
                "منبه «وضع النوم» (ساعة:دقيقة، فارغ = بلا منبه)", 14, Ui.TEXT);
        card.addView(sleepLabel);
        card.addView(Ui.spacer(this, 6));
        EditText sleepField = field("7:00", false);
        sleepField.setText(Prefs.sleepAlarm(this));
        sleepField.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                Prefs.setSleepAlarm(this, sleepField.getText().toString());
            }
        });
        card.addView(sleepField);
        refreshRoutines();
        return card;
    }

    private void refreshRoutines() {
        if (routinesBox == null) return;
        routinesBox.removeAllViews();
        java.util.List<Routines.Routine> routines = Prefs.routines(this);
        if (routines.isEmpty()) {
            routinesBox.addView(Ui.text(this,
                    "لسا ما علّمتني روتينًا. أول روتين تعلّمه يصير يستجيب "
                            + "لصوتك أوفلاين على طول.",
                    13, Ui.MUTED));
            return;
        }
        for (Routines.Routine routine : routines) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.rounded(Ui.CARD_SOFT, 12, this));
            int pad = Ui.dp(this, 10);
            row.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = Ui.dp(this, 8);
            row.setLayoutParams(rowLp);

            TextView label = Ui.text(this,
                    "«" + routine.name + "» — " + routine.steps.size() + " خطوة",
                    14, Ui.TEXT);
            label.setLineSpacing(0, 1.25f);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView run = Ui.softButton(this, "تشغيل");
            run.setTextSize(13);
            run.setOnClickListener(v -> Executor.runRoutineByName(routine.name));
            row.addView(run);

            TextView rename = Ui.softButton(this, "تسمية");
            rename.setTextSize(13);
            rename.setOnClickListener(v -> {
                EditText nameField = field("اسم جديد", false);
                nameField.setText(routine.name);
                new AlertDialog.Builder(this)
                        .setTitle("إعادة تسمية الروتين")
                        .setView(nameField)
                        .setPositiveButton("احفظ", (d, w) -> {
                            Prefs.saveRoutines(this, Routines.rename(
                                    Prefs.routines(this), routine.name,
                                    nameField.getText().toString()));
                            refreshRoutines();
                        })
                        .setNegativeButton("إلغاء", null)
                        .show();
            });
            row.addView(rename);

            TextView delete = Ui.softButton(this, "حذف");
            delete.setTextSize(13);
            delete.setOnClickListener(v -> {
                Prefs.saveRoutines(this,
                        Routines.remove(Prefs.routines(this), routine.name));
                refreshRoutines();
            });
            row.addView(delete);
            routinesBox.addView(row);
        }
    }

    private View safetyCard() {
        LinearLayout card = Ui.card(this);
        card.addView(sectionTitle("الأمان"));
        card.addView(Ui.spacer(this, 12));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView name = Ui.text(this, "تأكيد قبل الإرسال/الدفع/الحذف", 15, Ui.TEXT);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        texts.addView(name);
        texts.addView(Ui.text(this,
                "بطاقة «نفّذ / إلغاء» قبل أي خطوة حساسة", 13, Ui.MUTED));
        row.addView(texts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        confirmToggle = Ui.softButton(this, "مفعّل");
        confirmToggle.setOnClickListener(v -> {
            Prefs.setConfirmDangerous(this, !Prefs.confirmDangerous(this));
            refreshConfirmToggle();
        });
        row.addView(confirmToggle);
        card.addView(row);
        refreshConfirmToggle();
        return card;
    }

    private View historyCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = sectionTitle("أوامر أخيرة");
        header.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView clear = Ui.softButton(this, "مسح");
        clear.setTextSize(13);
        clear.setOnClickListener(v -> {
            Prefs.clearHistory(this);
            refreshHistory();
        });
        header.addView(clear);
        card.addView(header);
        card.addView(Ui.spacer(this, 10));

        historyBox = new LinearLayout(this);
        historyBox.setOrientation(LinearLayout.VERTICAL);
        historyBox.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.addView(historyBox);
        return card;
    }

    // -------------------------------------------------------------- helpers

    private TextView sectionTitle(String value) {
        TextView t = Ui.text(this, value, 18, Ui.TEXT);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    private EditText field(String hint, boolean password) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setHintTextColor(Ui.MUTED);
        field.setTextColor(Ui.TEXT);
        field.setTextSize(15);
        field.setBackground(Ui.rounded(Ui.CARD_SOFT, 14, this));
        int pad = Ui.dp(this, 14);
        field.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 12));
        field.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        field.setSingleLine(true);
        if (password) {
            field.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            field.setTextDirection(View.TEXT_DIRECTION_LTR);
        }
        return field;
    }

    private void refreshPermissions() {
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        setPermButton(micPermButton, mic);
        setPermButton(accessPermButton, accessibilityEnabled());
        setPermButton(overlayPermButton, Settings.canDrawOverlays(this));
    }

    private void setPermButton(TextView button, boolean granted) {
        if (button == null) return;
        if (granted) {
            button.setText("مفعّلة ✓");
            button.setBackground(Ui.rounded(Ui.GREEN, 14, this));
            button.setTextColor(Color.rgb(6, 40, 28));
            button.setEnabled(false);
        } else {
            button.setText("فتح");
            button.setBackground(Ui.gradient(this, 14));
            button.setTextColor(Color.WHITE);
            button.setEnabled(true);
        }
    }

    private boolean accessibilityEnabled() {
        if (AgentService.isRunning()) return true;
        String enabled = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(getPackageName());
    }

    private void refreshMode() {
        String mode = Prefs.mode(this);
        styleModeButton(localModeButton, Prefs.MODE_LOCAL.equals(mode));
        styleModeButton(smartModeButton, Prefs.MODE_SMART.equals(mode));
        styleModeButton(visualModeButton, Prefs.MODE_VISUAL.equals(mode));
        if (Prefs.MODE_VISUAL.equals(mode)) {
            modeDesc.setText("الأوامر البسيطة فورية محليًا. الأمر المعقد يلتقط لقطة "
                    + "شاشة ويرسلها مع العناصر إلى Gemini بمفتاحك، وينفّذ خطوة "
                    + "خطوة (حتى ١٢) مع تأكيد قبل أي خطوة حساسة.");
        } else if (Prefs.MODE_SMART.equals(mode)) {
            modeDesc.setText("المحلي أولًا فورًا ويفهم اللهجة والفصحى. إن لم يفهم، "
                    + "يرسل أمرك وأسماء العناصر الظاهرة فقط (بلا لقطة) لمزودك "
                    + "المختار بمفتاحك المجاني ويخطط الخطوات، مع تأكيد الخطر.");
        } else {
            modeDesc.setText("الافتراضي: أوفلاين كامل. يفهم اللهجة والفصحى "
                    + "وينفّذ على هاتفك فقط — بلا مفتاح، والنموذج الثقيل إن نزّلته "
                    + "بزرّك يفهم لهجتك أوفلاين، ولا طلب شبكة واحد من التطبيق. الأمر اللي ما يعرفه "
                    + "يعلّمك «علّمها» بدل ما يرسله لأي مكان.\n"
                    + Voice.engineLabel(this));
        }
        if (offlineBadge != null) {
            boolean offline = Prefs.isOffline(this);
            offlineBadge.setText(offline
                    ? "● أوفلاين كامل — لا شيء يغادر هاتفك"
                    : "● وضع سحابي اخترته بنفسك");
            offlineBadge.setTextColor(offline ? Ui.GREEN : Ui.AMBER);
        }
    }

    private void styleModeButton(TextView button, boolean active) {
        if (button == null) return;
        button.setBackground(active
                ? Ui.gradient(this, 14) : Ui.rounded(Ui.CARD_SOFT, 14, this));
        button.setTextColor(active ? Color.WHITE : Ui.TEXT);
    }

    private void refreshProviders() {
        String chosen = Prefs.plannerProvider(this);
        for (java.util.Map.Entry<String, TextView> kv : plannerChips.entrySet()) {
            boolean active = kv.getKey().equals(chosen);
            kv.getValue().setBackground(active
                    ? Ui.gradient(this, 14) : Ui.rounded(Ui.CARD_SOFT, 14, this));
            kv.getValue().setTextColor(active ? Color.WHITE : Ui.TEXT);
        }
        for (ProviderUi ui : providerUis) {
            boolean has = Prefs.hasProviderKey(this, ui.provider);
            ui.state.setText(has
                    ? "يوجد مفتاح محفوظ مشفّرًا على هذا الهاتف."
                    : "لا يوجد مفتاح محفوظ. المحلي يعمل بدونه كاملًا.");
            ui.state.setTextColor(has ? Ui.GREEN : Ui.MUTED);
        }
    }

    private void refreshConfirmToggle() {
        boolean on = Prefs.confirmDangerous(this);
        confirmToggle.setText(on ? "مفعّل" : "معطّل");
        confirmToggle.setBackground(on
                ? Ui.gradient(this, 14) : Ui.rounded(Ui.CARD_SOFT, 14, this));
        confirmToggle.setTextColor(on ? Color.WHITE : Ui.MUTED);
    }

    private void refreshHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        java.util.List<String> items = Prefs.history(this);
        if (items.isEmpty()) {
            historyBox.addView(Ui.text(this,
                    "لسا ما في أوامر. جرّب مثالًا من الأعلى أو قل أمرك صوتيًا.",
                    13, Ui.MUTED));
            return;
        }
        for (String item : items) {
            TextView row = Ui.softButton(this, item);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setTextSize(14);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(this, 8);
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> Executor.execute(this, item));
            historyBox.addView(row);
        }
    }
}
