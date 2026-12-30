import com.defha.naffidha.AgentJson;
import com.defha.naffidha.Arabic;
import com.defha.naffidha.CommandParser;
import com.defha.naffidha.CommandParser.Parsed;
import com.defha.naffidha.CommandParser.Type;
import com.defha.naffidha.AppAliases;
import com.defha.naffidha.Learned;
import com.defha.naffidha.ModelSelect;
import com.defha.naffidha.GeminiRequest;

/** Host JVM tests for the pure classes. Run: see README. */
public class TestMain {
    static int passed = 0;
    static int failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; }
        else { failed++; System.out.println("FAIL: " + name); }
    }

    static void eq(String name, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (ok) { passed++; }
        else {
            failed++;
            System.out.println("FAIL: " + name + " expected=<" + expected
                    + "> actual=<" + actual + ">");
        }
    }

    public static void main(String[] args) {
        // ---------- normalization ----------
        eq("norm diacritics", "افتح المتجر", Arabic.normalize("اِفْتَح المتجر"));
        eq("norm taa marbuta", "الساعه", Arabic.normalize("الساعة"));
        eq("norm alef maksura", "علي", Arabic.normalize("على"));
        eq("norm hamza alef", "اساله", Arabic.normalize("اسأله"));
        eq("norm arabic-indic digits", "7:30", Arabic.normalize("٧:٣٠"));
        eq("norm eastern digits", "12", Arabic.normalize("۱۲"));
        eq("norm latin lower", "chatgpt", Arabic.normalize("ChatGPT"));
        eq("norm punctuation", "شو الاخبار اليوم", Arabic.normalize("شو الأخبار اليوم؟"));

        // ---------- number words ----------
        eq("num سبعة", 7, Arabic.numberWord(Arabic.normalize("سبعة")));
        eq("num اثنا عشر", 12, Arabic.numberWord(Arabic.normalize("اثنا عشر")));
        eq("num واحد", 1, Arabic.numberWord(Arabic.normalize("واحد")));
        eq("num digits", 9, Arabic.numberWord("9"));
        eq("num invalid", -1, Arabic.numberWord("واتساب"));

        // ---------- clock parsing ----------
        Arabic.Clock c1 = Arabic.parseClock(Arabic.normalize("سبعة الصبح"));
        check("clock سبعة الصبح", c1 != null && c1.hour == 7 && c1.minute == 0);
        Arabic.Clock c2 = Arabic.parseClock(Arabic.normalize("٧:٣٠ مساء"));
        check("clock ٧:٣٠ مساء", c2 != null && c2.hour == 19 && c2.minute == 30);
        Arabic.Clock c3 = Arabic.parseClock(Arabic.normalize("الساعة سبعة ونص الصباح"));
        check("clock سبعة ونص", c3 != null && c3.hour == 7 && c3.minute == 30);
        Arabic.Clock c4 = Arabic.parseClock(Arabic.normalize("اثنا عشر الظهر"));
        check("clock اثنا عشر الظهر", c4 != null && c4.hour == 12 && c4.minute == 0);
        Arabic.Clock c5 = Arabic.parseClock(Arabic.normalize("تسعة بالليل"));
        check("clock تسعة بالليل", c5 != null && c5.hour == 21);
        Arabic.Clock c6 = Arabic.parseClock(Arabic.normalize("ستة وربع المغرب"));
        check("clock ستة وربع المغرب", c6 != null && c6.hour == 18 && c6.minute == 15);
        Arabic.Clock c7 = Arabic.parseClock(Arabic.normalize("12 صباحا"));
        check("clock 12 صباحا = 0", c7 != null && c7.hour == 0);
        check("clock none", Arabic.parseClock(Arabic.normalize("افتح واتساب")) == null);

        // ---------- duration parsing ----------
        eq("timer خمس دقائق", 300, Arabic.parseDurationSeconds(Arabic.normalize("خمس دقائق")));
        eq("timer ٥ دقائق", 300, Arabic.parseDurationSeconds(Arabic.normalize("٥ دقائق")));
        eq("timer دقيقتين", 120, Arabic.parseDurationSeconds(Arabic.normalize("دقيقتين")));
        eq("timer ثلاثين ثانية bare-min", 1800,
                Arabic.parseDurationSeconds(Arabic.normalize("ثلاثين")));
        eq("timer نص ساعة", 1800, Arabic.parseDurationSeconds(Arabic.normalize("نص ساعة")));
        eq("timer دقيقة واحدة", 60, Arabic.parseDurationSeconds(Arabic.normalize("دقيقة")));

        // ---------- similarity ----------
        check("sim equal", Arabic.similarity("واتساب", "واتساب") == 100);
        check("sim contains", Arabic.similarity("متجر", "متجر بلاي") >= 80);
        check("sim far", Arabic.similarity("واتساب", "يوتيوب") < 60);

        // ---------- command parsing: video commands ----------
        Parsed p1 = CommandParser.parse("افتح Play Store");
        eq("cmd افتح Play Store type", Type.OPEN_APP, p1.type);
        eq("cmd افتح Play Store arg", "Play Store", p1.arg);

        Parsed p2 = CommandParser.parse("ابحث عن تطبيق Planivo");
        eq("cmd ابحث عن تطبيق type", Type.PLAY_SEARCH, p2.type);
        eq("cmd ابحث عن تطبيق arg", "Planivo", p2.arg);

        Parsed p3 = CommandParser.parse("حمّل التطبيق");
        eq("cmd حمّل التطبيق", Type.INSTALL, p3.type);

        Parsed p4 = CommandParser.parse("روح ChatGPT واسأله شو الأخبار اليوم");
        eq("cmd compound type", Type.OPEN_THEN_ASK, p4.type);
        eq("cmd compound app", "chatgpt", p4.arg);
        eq("cmd compound question", "شو الأخبار اليوم", p4.arg2);

        Parsed p5 = CommandParser.parse("روح الساعة وعاير منبه سبعة الصبح");
        eq("cmd alarm type", Type.ALARM, p5.type);
        check("cmd alarm 7:00", p5.hour == 7 && p5.minute == 0);

        Parsed p6 = CommandParser.parse("عاير منبه ٧:٣٠ مساء");
        eq("cmd alarm2 type", Type.ALARM, p6.type);
        check("cmd alarm2 19:30", p6.hour == 19 && p6.minute == 30);

        // ---------- command parsing: more ----------
        eq("cmd افتح المتجر", Type.OPEN_APP, CommandParser.parse("افتح المتجر").type);
        eq("cmd روح على واتساب arg", "واتساب",
                CommandParser.parse("روح على واتساب").arg);
        eq("cmd شغّل يوتيوب", Type.OPEN_APP, CommandParser.parse("شغّل يوتيوب").type);
        eq("cmd ابحث في المتجر عن", Type.PLAY_SEARCH,
                CommandParser.parse("ابحث في المتجر عن لعبة شطرنج").type);
        eq("cmd ثبّت التطبيق", Type.INSTALL, CommandParser.parse("ثبّت التطبيق").type);
        Parsed pt = CommandParser.parse("اكتب مرحبا بالعالم");
        eq("cmd اكتب type", Type.TYPE, pt.type);
        eq("cmd اكتب arg keeps ة", "مرحبا بالعالم", pt.arg);
        Parsed pa = CommandParser.parse("اسأله شو الأخبار اليوم");
        eq("cmd اسأله type", Type.ASK, pa.type);
        eq("cmd اسأله arg", "شو الأخبار اليوم", pa.arg);
        Parsed ptap = CommandParser.parse("اضغط على الإعدادات");
        eq("cmd اضغط type", Type.TAP, ptap.type);
        eq("cmd اضغط arg", "الإعدادات", ptap.arg);
        Parsed psw = CommandParser.parse("مرّر لتحت");
        eq("cmd مرّر لتحت", Type.SWIPE, psw.type);
        eq("cmd مرّر لتحت dir", "down", psw.direction);
        eq("cmd مرّر لفوق dir", "up", CommandParser.parse("مرر لفوق").direction);
        eq("cmd مرّر يمين dir", "right", CommandParser.parse("مرر يمين").direction);
        eq("cmd ارجع", Type.BACK, CommandParser.parse("ارجع").type);
        eq("cmd الرئيسية", Type.HOME, CommandParser.parse("الرئيسية").type);
        eq("cmd الإشعارات", Type.NOTIFICATIONS,
                CommandParser.parse("افتح الإشعارات").type);
        Parsed ptimer = CommandParser.parse("مؤقّت خمس دقائق");
        eq("cmd مؤقت type", Type.TIMER, ptimer.type);
        eq("cmd مؤقت seconds", 300, ptimer.seconds);
        Parsed pg = CommandParser.parse("ابحث في جوجل عن طقس صنعاء");
        eq("cmd جوجل type", Type.GOOGLE_SEARCH, pg.type);
        eq("cmd جوجل arg", "طقس صنعاء", pg.arg);
        Parsed pl = CommandParser.parse("افتح youtube.com");
        eq("cmd رابط type", Type.OPEN_LINK, pl.type);
        eq("cmd رابط arg", "https://youtube.com", pl.arg);
        eq("cmd اقرأ الشاشة", Type.READ_SCREEN,
                CommandParser.parse("اقرأ الشاشة").type);
        eq("cmd وقّف", Type.STOP, CommandParser.parse("وقّف").type);
        eq("cmd إلغاء", Type.STOP, CommandParser.parse("إلغاء").type);
        eq("cmd unknown long", Type.UNKNOWN,
                CommandParser.parse("يا صديقي العزيز كيف حالك اليوم ان شاء الله بخير").type);
        eq("cmd empty", Type.UNKNOWN, CommandParser.parse("").type);
        eq("cmd bare app", Type.OPEN_APP, CommandParser.parse("واتساب").type);

        // ---------- agent JSON ----------
        AgentJson.Action a1 = AgentJson.parseAction(
                "{\"action\":\"tap\",\"node\":5,\"reason_ar\":\"أضغط زر البحث\",\"dangerous\":false}");
        check("json tap valid", a1.valid && "tap".equals(a1.action) && a1.node == 5);
        eq("json reason", "أضغط زر البحث", a1.reasonAr);
        check("json not dangerous", !a1.dangerous);

        AgentJson.Action a2 = AgentJson.parseAction(
                "```json\n{\"action\":\"tap\",\"x\":500,\"y\":820,\"dangerous\":true}\n```");
        check("json fenced xy", a2.valid && a2.x == 500 && a2.y == 820 && a2.dangerous);

        AgentJson.Action a3 = AgentJson.parseAction(
                "{\"action\":\"type\",\"text\":\"شو الأخبار \\\"اليوم\\\"\",\"node\":2}");
        eq("json type text unescaped", "شو الأخبار \"اليوم\"", a3.text);

        AgentJson.Action a4 = AgentJson.parseAction("لا يوجد JSON هنا");
        check("json invalid", !a4.valid);

        AgentJson.Action a5 = AgentJson.parseAction(
                "{\"action\":\"explode\",\"node\":1}");
        check("json unknown action invalid", !a5.valid);

        AgentJson.Action a6 = AgentJson.parseAction(
                "{\"action\":\"swipe\",\"x\":500,\"y\":800,\"x2\":500,\"y2\":300}");
        check("json swipe coords", a6.valid && a6.y2 == 300);

        // ---------- danger detection ----------
        check("danger إرسال", AgentJson.looksDangerous("زر الإرسال"));
        check("danger دفع", AgentJson.looksDangerous("تأكيد الدفع"));
        check("danger حذف", AgentJson.looksDangerous("حذف الحساب"));
        check("danger install", AgentJson.looksDangerous("Install"));
        check("danger buy", AgentJson.looksDangerous("Buy now"));
        check("safe بحث", !AgentJson.looksDangerous("زر البحث"));
        check("safe فتح", !AgentJson.looksDangerous("فتح الإعدادات"));
        check("safe empty", !AgentJson.looksDangerous(""));

        // ---------- gemini payload helpers ----------
        eq("escape quotes", "a\\\"b\\nc", AgentJson.escape("a\"b\nc"));
        eq("unescape unicode", "سلام", AgentJson.unescape("\\u0633\\u0644\\u0627\\u0645"));
        String resp = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"جاهز\"}]}}]}";
        eq("gemini text", "جاهز", AgentJson.geminiText(resp));
        String respAction = "{\"candidates\":[{\"content\":{\"parts\":["
                + "{\"text\":\"{\\\"action\\\":\\\"done\\\",\\\"reason_ar\\\":\\\"تم\\\"}\"}]}}]}";
        check("gemini action text", AgentJson.geminiText(respAction).contains("\"done\""));
        String err = "{\"error\":{\"code\":403,\"message\":\"API key not valid.\","
                + "\"status\":\"PERMISSION_DENIED\"}}";
        eq("gemini error", "PERMISSION_DENIED: API key not valid.",
                AgentJson.geminiError(err));
        eq("short error", "abc…", AgentJson.shortError("abcdef", 4));


        // ---------- v1.1: natural dialect + Fusha ----------
        Parsed g1 = CommandParser.parse("احتاج الى الذهاب الى جيمينا");
        eq("v11 جملته الحرفية type", Type.OPEN_APP, g1.type);
        eq("v11 جملته الحرفية arg", "جيمينا", g1.arg);
        check("v11 جيمينا alias Gemini",
                AppAliases.exact("جيمينا") != null
                        && "Gemini".equals(AppAliases.exact("جيمينا").display));
        eq("v11 أريد الذهاب إلى واتساب", "واتساب",
                CommandParser.parse("أريد الذهاب إلى واتساب").arg);
        eq("v11 ابي اروح تيليجرام", "تيليجرام",
                CommandParser.parse("ابي اروح تيليجرام").arg);
        eq("v11 بدي ادخل على انستا", "انستا",
                CommandParser.parse("بدي ادخل على انستا").arg);
        eq("v11 عايز افتح يوتيوب", "يوتيوب",
                CommandParser.parse("عايز افتح يوتيوب").arg);
        eq("v11 ممكن تفتح كروم", "كروم",
                CommandParser.parse("ممكن تفتح كروم").arg);
        eq("v11 لو سمحت وديني للخرائط", "الخرائط",
                CommandParser.parse("لو سمحت وديني للخرائط").arg);
        eq("v11 قم بفتح الإعدادات", Type.OPEN_APP,
                CommandParser.parse("قم بفتح الإعدادات").type);
        eq("v11 هل يمكنك فتح جيميل", "جيميل",
                CommandParser.parse("هل يمكنك فتح جيميل").arg);
        eq("v11 من فضلك اذهب إلى سبوتيفاي", "سبوتيفاي",
                CommandParser.parse("من فضلك اذهب إلى سبوتيفاي").arg);
        eq("v11 خذني على نتفليكس", "نتفليكس",
                CommandParser.parse("خذني على نتفليكس").arg);
        eq("v11 الدخول إلى فيسبوك", "فيسبوك",
                CommandParser.parse("الدخول إلى فيسبوك").arg);
        check("v11 alias جيمناي", AppAliases.exact("جيمناي") != null);
        check("v11 alias واتس", AppAliases.exact("واتس") != null);
        check("v11 alias تلغرام", AppAliases.exact("تلغرام") != null);
        check("v11 alias قوقل بلاي", AppAliases.exact("قوقل بلاي") != null);
        check("v11 alias سناب", AppAliases.exact("سناب") != null);
        check("v11 alias fuzzy جيمنا",
                AppAliases.fuzzy("جيمنا", 58) != null
                        && "Gemini".equals(AppAliases.fuzzy("جيمنا", 58).entry.display));
        check("v11 alias dictionary big", AppAliases.size() > 120);

        // natural intents
        Parsed dl = CommandParser.parse("نزّل لي تطبيق Planivo");
        eq("v11 نزّل لي تطبيق type", Type.PLAY_SEARCH, dl.type);
        eq("v11 نزّل لي تطبيق arg", "Planivo", dl.arg);
        eq("v11 دور على شطرنج في المتجر", Type.PLAY_SEARCH,
                CommandParser.parse("دور على شطرنج في المتجر").type);
        eq("v11 ابحث لي عن طقس صنعاء", Type.GOOGLE_SEARCH,
                CommandParser.parse("ابحث لي عن طقس صنعاء").type);
        Parsed yt = CommandParser.parse("شغّل أغنية فيروز");
        eq("v11 شغّل أغنية type", Type.YOUTUBE_SEARCH, yt.type);
        eq("v11 شغّل فيديو", Type.YOUTUBE_SEARCH,
                CommandParser.parse("شغل فيديو طبخ").type);
        eq("v11 شغّل يوتيوب يبقى فتح", Type.OPEN_APP,
                CommandParser.parse("شغّل يوتيوب").type);
        eq("v11 زيد الصوت", Type.VOLUME_UP,
                CommandParser.parse("زيد الصوت").type);
        eq("v11 ارفع الصوت", Type.VOLUME_UP,
                CommandParser.parse("ارفع الصوت شوي").type);
        eq("v11 نقص الصوت", Type.VOLUME_DOWN,
                CommandParser.parse("نقص الصوت").type);
        eq("v11 اكتم الصوت", Type.VOLUME_MUTE,
                CommandParser.parse("اكتم الصوت").type);
        eq("v11 افتح الواي فاي", Type.WIFI_PANEL,
                CommandParser.parse("افتح لوحة الواي فاي").type);
        eq("v11 البلوتوث", Type.BLUETOOTH_PANEL,
                CommandParser.parse("افتح البلوتوث").type);
        Parsed dial = CommandParser.parse("اتصل على رقم ٧٧٧١٢٣٤٥٦");
        eq("v11 اتصل type", Type.DIAL, dial.type);
        eq("v11 اتصل arg", "777123456", dial.arg);
        eq("v11 وش في الشاشة", Type.READ_SCREEN,
                CommandParser.parse("وش في الشاشة").type);
        Parsed sw2 = CommandParser.parse("انزل تحت شوي");
        eq("v11 انزل تحت شوي", "down", sw2.direction);
        eq("v11 اطلع فوق", "up", CommandParser.parse("اطلع فوق").direction);
        Parsed tap2 = CommandParser.parse("اضغط الزر اللي يقول حفظ");
        eq("v11 اضغط الزر اللي يقول type", Type.TAP, tap2.type);
        eq("v11 اضغط الزر اللي يقول arg", "حفظ", tap2.arg);
        eq("v11 حمّل التطبيق يبقى تثبيت", Type.INSTALL,
                CommandParser.parse("حمّل التطبيق").type);

        // sequences
        java.util.List<String> seq1 = CommandParser.splitSequence(
                "افتح المتجر وابحث عن تطبيق Planivo");
        eq("v11 seq size", 2, seq1.size());
        eq("v11 seq first", "افتح المتجر", seq1.get(0));
        check("v11 seq second verb", seq1.get(1).startsWith("ابحث"));
        java.util.List<String> seq2 = CommandParser.splitSequence(
                "روح جيمينا واسأله شو الأخبار");
        eq("v11 seq ask stays compound", 1, seq2.size());
        eq("v11 seq ask type", Type.OPEN_THEN_ASK,
                CommandParser.parse(seq2.get(0)).type);
        java.util.List<String> seq3 = CommandParser.splitSequence(
                "افتح واتساب ثم ارجع وبعدين افتح يوتيوب");
        eq("v11 seq ثم size", 3, seq3.size());
        eq("v11 seq single", 1,
                CommandParser.splitSequence("عاير منبه سبعة الصبح").size());

        // learned phrases
        String learned = Learned.learn("", "وديني عند جيمينا", "افتح Gemini");
        eq("v11 learned lookup", "افتح Gemini",
                Learned.lookup(learned, "وديني عند جيمينا"));
        eq("v11 learned lookup normalized", "افتح Gemini",
                Learned.lookup(learned, "ودّيني عند جيمينا"));
        check("v11 learned miss", Learned.lookup(learned, "افتح واتساب") == null);
        String learned2 = Learned.learn(learned, "ابي المنبه", "عاير منبه 07:00");
        eq("v11 learned entries", 2, Learned.entries(learned2).size());
        eq("v11 learned forget", 1,
                Learned.entries(Learned.forget(learned2,
                        Arabic.normalize("ابي المنبه"))).size());
        eq("v11 learned self-loop refused", "",
                Learned.learn("", "افتح واتساب", "افتح واتساب"));

        // planner JSON
        java.util.List<AgentJson.Action> steps = AgentJson.parseSteps(
                "{\"steps\":[{\"action\":\"open_app\",\"text\":\"واتساب\","
                        + "\"reason_ar\":\"أفتح واتساب\"},"
                        + "{\"action\":\"tap\",\"node\":3,\"text\":\"إرسال\","
                        + "\"dangerous\":true},{\"action\":\"done\"}]}");
        eq("v11 steps count", 3, steps.size());
        eq("v11 steps first", "open_app", steps.get(0).action);
        check("v11 steps dangerous", steps.get(1).dangerous && steps.get(1).node == 3);
        java.util.List<AgentJson.Action> alarmStep = AgentJson.parseSteps(
                "```json {\"steps\":[{\"action\":\"alarm\",\"hour\":7,\"minute\":30}]} ```");
        check("v11 steps alarm", alarmStep.size() == 1
                && alarmStep.get(0).hour == 7 && alarmStep.get(0).minute == 30);
        eq("v11 steps empty", 0, AgentJson.parseSteps("لا شيء").size());
        eq("v11 openai text", "جاهز", AgentJson.openAiText(
                "{\"choices\":[{\"message\":{\"role\":\"assistant\","
                        + "\"content\":\"جاهز\"}}]}"));
        eq("v11 openai error msg", "bad key", AgentJson.stringField(
                "{\"error\":{\"message\":\"bad key\"}}", "message"));


        // ---- v1.1.1 model auto-discovery (ModelSelect) ----
        String geminiList = "{\"models\":["
                + "{\"name\":\"models/gemini-2.5-flash\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-3.5-flash-lite\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-3.5-flash\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-embedding-001\",\"supportedGenerationMethods\":[\"embedContent\"]},"
                + "{\"name\":\"models/imagen-4\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-3.1-flash-lite\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-2.5-pro\",\"supportedGenerationMethods\":[\"generateContent\"]}]}";
        java.util.List<String> geminiRanked = ModelSelect.rankGeminiCandidates(geminiList);
        eq("v111 gemini rank first flash-lite newest", "gemini-3.5-flash-lite", geminiRanked.get(0));
        eq("v111 gemini rank second flash-lite older", "gemini-3.1-flash-lite", geminiRanked.get(1));
        eq("v111 gemini rank flash before pro", "gemini-3.5-flash", geminiRanked.get(2));
        check("v111 gemini embedding excluded", !geminiRanked.contains("gemini-embedding-001"));
        check("v111 gemini imagen excluded", !geminiRanked.contains("imagen-4"));
        eq("v111 gemini rank empty list", 0, ModelSelect.rankGeminiCandidates("{}").size());

        String groqList = "{\"data\":["
                + "{\"id\":\"whisper-large-v3\"},{\"id\":\"llama-3.1-8b-instant\"},"
                + "{\"id\":\"llama-3.3-70b-versatile\"},{\"id\":\"meta-llama/llama-guard-4-12b\"}]}";
        java.util.List<String> groqRanked = ModelSelect.rankGroqCandidates(groqList);
        eq("v111 groq rank first", "llama-3.3-70b-versatile", groqRanked.get(0));
        check("v111 groq whisper excluded", !groqRanked.contains("whisper-large-v3"));
        check("v111 groq guard excluded", !groqRanked.contains("meta-llama/llama-guard-4-12b"));

        String orList = "{\"data\":["
                + "{\"id\":\"openai/gpt-5\",\"pricing\":{\"prompt\":\"0.000001\",\"completion\":\"0.000002\"}},"
                + "{\"id\":\"meta-llama/llama-3.3-70b-instruct:free\",\"pricing\":{\"prompt\":\"0\",\"completion\":\"0\"}},"
                + "{\"id\":\"some/zero-priced\",\"pricing\":{\"prompt\":\"0\",\"completion\":\"0.0\"}},"
                + "{\"id\":\"openrouter/free\"},"
                + "{\"id\":\"half/free-ish\",\"pricing\":{\"prompt\":\"0\",\"completion\":\"0.000001\"}}]}";
        java.util.List<String> orRanked = ModelSelect.rankOpenRouterCandidates(orList);
        eq("v111 openrouter rank router first", "openrouter/free", orRanked.get(0));
        check("v111 openrouter paid never chosen", !orRanked.contains("openai/gpt-5"));
        check("v111 openrouter half-paid excluded", !orRanked.contains("half/free-ish"));
        check("v111 openrouter zero-priced included", orRanked.contains("some/zero-priced"));
        check("v111 openrouter :free included",
                orRanked.contains("meta-llama/llama-3.3-70b-instruct:free"));

        String notFound = "HTTP 404\n{\"error\":{\"code\":404,\"message\":\"This model "
                + "models/gemini-2.5-flash is no longer available to new users. "
                + "Please update your code to use models/gemini-3.5-flash-lite "
                + "for the latest features.\",\"status\":\"NOT_FOUND\"}}";
        eq("v111 suggested from 404", "gemini-3.5-flash-lite",
                ModelSelect.suggestedModelFromError(notFound));
        check("v111 isModelNotFound 404", ModelSelect.isModelNotFound(404, notFound));
        check("v111 isModelNotFound body", ModelSelect.isModelNotFound(400, "model_not_found"));
        check("v111 quota is not model-not-found",
                !ModelSelect.isModelNotFound(429, "quota exceeded"));
        eq("v111 suggested none", "", ModelSelect.suggestedModelFromError("quota exceeded"));

        eq("v111 migrate old default", "gemini-3.5-flash-lite",
                ModelSelect.migrateGeminiModel("gemini-2.5-flash"));
        eq("v111 migrate models/ old default", "gemini-3.5-flash-lite",
                ModelSelect.migrateGeminiModel("models/gemini-2.5-flash"));
        eq("v111 migrate keeps user choice", "gemini-2.5-pro",
                ModelSelect.migrateGeminiModel("gemini-2.5-pro"));
        eq("v111 migrate keeps auto", "تلقائي",
                ModelSelect.migrateGeminiModel("تلقائي"));
        eq("v111 migrate empty to new default", "gemini-3.5-flash-lite",
                ModelSelect.migrateGeminiModel(""));
        check("v111 isAuto arabic", ModelSelect.isAuto("تلقائي"));
        check("v111 isAuto empty", ModelSelect.isAuto(""));
        check("v111 isAuto model name false", !ModelSelect.isAuto("gemini-3.5-flash-lite"));

        // ---- v1.1.1 Gemini request shape (thinking / ladder) ----
        check("v111 gemini3plus 3.5 lite", GeminiRequest.isGemini3Plus("gemini-3.5-flash-lite"));
        check("v111 gemini3plus models/ prefix", GeminiRequest.isGemini3Plus("models/gemini-3-flash"));
        check("v111 gemini3plus 2.5 false", !GeminiRequest.isGemini3Plus("gemini-2.5-flash"));
        check("v111 gemini3plus unknown false", !GeminiRequest.isGemini3Plus("llama-3.3-70b"));
        eq("v111 thinking gemini3 level", "{\"thinkingLevel\":\"minimal\"}",
                GeminiRequest.thinkingConfigJson("gemini-3.5-flash-lite"));
        eq("v111 thinking gemini25 budget", "{\"thinkingBudget\":0}",
                GeminiRequest.thinkingConfigJson("gemini-2.5-flash"));
        eq("v111 thinking unknown empty", "",
                GeminiRequest.thinkingConfigJson("some-other-model"));
        String cfg0 = GeminiRequest.generationConfigJson(
                "gemini-3.5-flash-lite", 0, GeminiRequest.TEST_MAX_TOKENS, 0, false);
        check("v111 cfg0 thinkingLevel not budget",
                cfg0.contains("thinkingLevel") && !cfg0.contains("thinkingBudget"));
        check("v111 cfg0 test tokens headroom", cfg0.contains("\"maxOutputTokens\":512"));
        String cfg1 = GeminiRequest.generationConfigJson(
                "gemini-3.5-flash-lite", 1, GeminiRequest.STEP_MAX_TOKENS, 0.2, true);
        check("v111 cfg1 no thinking", !cfg1.contains("thinking"));
        check("v111 cfg1 step tokens + json mime",
                cfg1.contains("\"maxOutputTokens\":1024")
                        && cfg1.contains("application/json"));
        String cfg2 = GeminiRequest.generationConfigJson(
                "gemini-3.5-flash-lite", 2, 1024, 0.2, true);
        eq("v111 cfg2 minimal only tokens", "{\"maxOutputTokens\":1024}", cfg2);
        eq("v111 ladder 0->1", 1, GeminiRequest.nextVariant(0));
        eq("v111 ladder 1->2", 2, GeminiRequest.nextVariant(1));
        eq("v111 ladder 2->done", -1, GeminiRequest.nextVariant(2));
        eq("v111 clamp variant high", 2, GeminiRequest.clampVariant(9));
        eq("v111 clamp variant low", 0, GeminiRequest.clampVariant(-3));

        System.out.println("Tests: " + passed + " passed, " + failed + " failed, "
                + (passed + failed) + " total");
        if (failed > 0) System.exit(1);
    }
}
