package com.defha.naffidha;

import java.util.ArrayList;
import java.util.List;

/** Pure local command parser: natural spoken Arabic (dialect + Fusha)
 *  -> structured command. No Android imports; host JVM tested. */
public final class CommandParser {
    private CommandParser() {}

    public enum Type {
        OPEN_APP, PLAY_SEARCH, INSTALL, TYPE, ASK, TAP, SWIPE,
        BACK, HOME, RECENTS, NOTIFICATIONS, ALARM, TIMER,
        GOOGLE_SEARCH, YOUTUBE_SEARCH, OPEN_LINK, READ_SCREEN, STOP,
        OPEN_THEN_ASK, VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE,
        WIFI_PANEL, BLUETOOTH_PANEL, DIAL, PLAY_PIANO, STOP_PIANO, UNKNOWN
    }

    public static final class Parsed {
        public Type type = Type.UNKNOWN;
        public String arg = "";
        public String arg2 = "";
        public int hour = -1;
        public int minute = 0;
        public int seconds = -1;
        public String direction = "";
        public String original = "";
        public String normalized = "";
    }

    // ------------------------------------------------------------ sequence

    private static final String[] SEQUENCE_VERBS = {
        "ابحث", "دور", "افتح", "روح", "شغل", "ادخل", "اذهب", "عاير", "اضبط",
        "اضغط", "اكتب", "مرر", "نزل", "حمل", "ثبت", "ارجع", "اقرا", "اتصل",
        "زيد", "نقص", "اكتم", "اسال", "قل", "انزل", "اطلع", "وديني", "خذني",
    };

    /**
     * Split a compound command into ordered segments:
     * "افتح المتجر وابحث عن تطبيق Planivo" -> [افتح المتجر, ابحث عن تطبيق Planivo]
     * Splits on ثم/وبعدين/بعدها and on و attached to a known verb.
     * "روح ChatGPT واسأله…" stays one segment (OPEN_THEN_ASK handles it).
     */
    public static List<String> splitSequence(String raw) {
        List<String> segments = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return segments;
        String[] tokens = raw.trim().split("\\s+");
        StringBuilder current = new StringBuilder();
        for (String token : tokens) {
            String norm = Arabic.normalize(token);
            boolean separator = norm.equals("ثم") || norm.equals("وبعدين")
                    || norm.equals("بعدها") || norm.equals("بعدين")
                    || norm.equals("وبعدها");
            String attachedVerb = null;
            if (!separator && norm.length() > 2 && norm.startsWith("و")
                    && current.length() > 0) {
                String rest = norm.substring(1);
                for (String verb : SEQUENCE_VERBS) {
                    if (rest.equals(verb)) { attachedVerb = verb; break; }
                }
            }
            if ((separator || attachedVerb != null) && current.length() > 0) {
                segments.add(current.toString().trim());
                current.setLength(0);
                if (attachedVerb != null) current.append(attachedVerb);
                continue;
            }
            if (current.length() > 0) current.append(' ');
            current.append(token);
        }
        if (current.length() > 0) segments.add(current.toString().trim());
        if (segments.isEmpty()) segments.add(raw.trim());
        return segments;
    }

    // ---------------------------------------------------------------- parse

    public static Parsed parse(String raw) {
        Parsed p = new Parsed();
        p.original = raw == null ? "" : raw.trim();
        String n = stripFiller(Arabic.normalize(p.original));
        p.normalized = n;
        if (n.isEmpty()) return p;
        String padded = " " + n + " ";

        if (n.equals("وقف") || n.equals("وقفي") || n.equals("الغاء") || n.equals("الغي")
                || n.equals("اوقف") || n.equals("stop") || n.equals("cancel")
                || n.equals("خلاص وقف") || n.equals("توقف")) {
            p.type = Type.STOP;
            return p;
        }

        // ---- piano game: play it for me / stop playing
        Parsed piano = parsePiano(p.original);
        if (piano != null) return piano;

        // ---- compound open-then-ask
        String[] askMarkers = {" واساله ", " واسالها ", " واسال ", " وقل له ", " وقله ",
                " وقل لها ", " وكلمه ", " واسالو ", " ثم اساله ", " ثم اسال "};
        for (String marker : askMarkers) {
            int idx = padded.indexOf(marker);
            if (idx > 0) {
                String head = padded.substring(1, idx).trim();
                String tailNorm = padded.substring(idx + marker.length()).trim();
                String app = stripOpenVerb(head);
                if (app == null) app = head;
                if (!app.isEmpty() && !tailNorm.isEmpty()) {
                    p.type = Type.OPEN_THEN_ASK;
                    p.arg = app;
                    p.arg2 = originalTail(p.original, Arabic.normalize(p.original), tailNorm);
                    return p;
                }
            }
        }

        // ---- masdar navigation: الذهاب إلى جيمينا / الدخول على واتساب / فتح المتجر
        String masdarTarget = masdarTarget(n);
        if (masdarTarget != null) {
            p.type = Type.OPEN_APP;
            p.arg = masdarTarget;
            return p;
        }

        // ---- volume
        if (padded.contains(" الصوت") || padded.contains(" صوت ")) {
            if (Arabic.containsAny(padded, " زيد ", " ارفع ", " علي ", " عللي ",
                    " كبر ", " رفع ")) { p.type = Type.VOLUME_UP; return p; }
            if (Arabic.containsAny(padded, " نقص ", " اخفض ", " وطي ", " صغر ",
                    " خفض ", " قلل ")) { p.type = Type.VOLUME_DOWN; return p; }
            if (Arabic.containsAny(padded, " اكتم ", " اسكت ", " كتم ", " صامت ")) {
                p.type = Type.VOLUME_MUTE; return p;
            }
        }

        // ---- wifi / bluetooth panels
        if (Arabic.containsAny(padded, " الواي فاي ", " الوايفاي ", " wifi ",
                " الواي ")) {
            p.type = Type.WIFI_PANEL; return p;
        }
        if (Arabic.containsAny(padded, " البلوتوث ", " بلوتوث ", " bluetooth ")) {
            p.type = Type.BLUETOOTH_PANEL; return p;
        }

        // ---- dial a number
        String dial = matchDial(n);
        if (dial != null) {
            p.type = Type.DIAL;
            p.arg = dial;
            return p;
        }

        // ---- alarm
        if (padded.contains(" منبه ") || padded.contains(" المنبه ")
                || n.startsWith("منبه")) {
            Arabic.Clock c = Arabic.parseClock(n);
            if (c != null) {
                p.type = Type.ALARM;
                p.hour = c.hour;
                p.minute = c.minute;
                return p;
            }
            if (isOpenVerb(firstToken(n))) {
                p.type = Type.OPEN_APP;
                p.arg = "الساعة";
                return p;
            }
            p.type = Type.ALARM;
            return p;
        }

        // ---- timer
        if (padded.contains(" مؤقت ") || padded.contains(" موقت ")
                || n.startsWith("مؤقت") || n.startsWith("موقت")
                || padded.contains(" تايمر ")) {
            p.type = Type.TIMER;
            p.seconds = Arabic.parseDurationSeconds(n);
            return p;
        }

        // ---- read screen
        if (Arabic.containsAny(padded, " اقرا الشاشه ", " اقرأ الشاشه ",
                " اقرا لي الشاشه ", " اقرالي الشاشه ", " شو مكتوب ",
                " ايش مكتوب ", " ما المكتوب ", " وش في الشاشه ",
                " ايش في الشاشه ", " شو في الشاشه ", " وش بالشاشه ",
                " اقرا وش مكتوب ")) {
            p.type = Type.READ_SCREEN;
            return p;
        }

        // ---- navigation
        if (n.equals("ارجع") || n.equals("رجوع") || n.equals("ارجعي")
                || n.equals("back") || n.equals("رجعني")) {
            p.type = Type.BACK; return p;
        }
        if (n.equals("الرئيسيه") || n.equals("روح الرئيسيه")
                || n.equals("الشاشه الرئيسيه") || n.equals("home")
                || n.equals("اذهب للرئيسيه") || n.equals("روح للرئيسيه")) {
            p.type = Type.HOME; return p;
        }
        if (Arabic.containsAny(padded, " التطبيقات الاخيره ", " التطبيقات المفتوحه ")
                && n.split(" ").length <= 5) {
            p.type = Type.RECENTS; return p;
        }
        if (n.equals("الاشعارات") || n.equals("افتح الاشعارات")
                || n.equals("نزل الاشعارات") || n.equals("اسحب الاشعارات")
                || n.equals("اظهر الاشعارات")) {
            p.type = Type.NOTIFICATIONS; return p;
        }

        // ---- swipe / scroll (incl. انزل تحت شوي / اطلع فوق)
        if (firstTokenIn(n, "مرر", "اسحب", "نزل", "طلع", "انزل", "اطلع",
                "نزلني", "طلعني", "scroll", "swipe")
                || padded.contains(" مرر ")) {
            String dir = swipeDirection(n);
            if (dir != null) {
                p.type = Type.SWIPE;
                p.direction = dir;
                return p;
            }
            if (firstTokenIn(n, "انزل", "نزلني")) {
                p.type = Type.SWIPE; p.direction = "down"; return p;
            }
            if (firstTokenIn(n, "اطلع", "طلعني")) {
                p.type = Type.SWIPE; p.direction = "up"; return p;
            }
        }
        if (n.equals("لتحت") || n.equals("انزل")) {
            p.type = Type.SWIPE; p.direction = "down"; return p;
        }
        if (n.equals("لفوق") || n.equals("اطلع")) {
            p.type = Type.SWIPE; p.direction = "up"; return p;
        }

        // ---- YouTube search: شغّل فيديو/أغنية X ، ابحث في يوتيوب عن X
        String yt = matchYouTube(n);
        if (yt != null) {
            p.type = Type.YOUTUBE_SEARCH;
            p.arg = originalTail(p.original, Arabic.normalize(p.original), yt);
            return p;
        }

        // ---- install current app vs download named app
        if (firstTokenIn(n, "حمل", "نزل", "ثبت", "install", "download")) {
            String rest = afterFirstToken(n);
            String dir = swipeDirection(n);
            if (dir != null && !padded.contains(" التطبيق") && rest.split(" ").length <= 3
                    && !rest.startsWith("تطبيق")) {
                p.type = Type.SWIPE; p.direction = dir; return p;
            }
            String named = namedDownload(rest);
            if (named != null) {
                p.type = Type.PLAY_SEARCH;
                p.arg = originalTail(p.original, Arabic.normalize(p.original), named);
                return p;
            }
            if (n.split(" ").length <= 3 || padded.contains(" التطبيق")) {
                p.type = Type.INSTALL;
                return p;
            }
        }

        // ---- Play Store search
        String playArg = matchPlaySearch(n);
        if (playArg != null) {
            p.type = Type.PLAY_SEARCH;
            p.arg = originalTail(p.original, Arabic.normalize(p.original), playArg);
            return p;
        }

        // ---- Google search
        String googleArg = matchGoogleSearch(n);
        if (googleArg != null) {
            p.type = Type.GOOGLE_SEARCH;
            p.arg = originalTail(p.original, Arabic.normalize(p.original), googleArg);
            return p;
        }

        // ---- open a spoken link
        String link = extractLink(n);
        if (link != null && (isOpenVerb(firstToken(n)) || n.split(" ").length <= 2)) {
            p.type = Type.OPEN_LINK;
            p.arg = link;
            return p;
        }

        // ---- ask / tell in current app
        String askArg = matchAsk(n);
        if (askArg != null) {
            p.type = Type.ASK;
            p.arg = originalTail(p.original, Arabic.normalize(p.original), askArg);
            return p;
        }

        // ---- type
        if (firstTokenIn(n, "اكتب", "اكتبي", "type", "write")) {
            String rest = afterFirstToken(n);
            if (!rest.isEmpty()) {
                p.type = Type.TYPE;
                p.arg = originalTail(p.original, Arabic.normalize(p.original), rest);
                return p;
            }
        }

        // ---- tap: اضغط على X / اضغط الزر اللي يقول X
        if (firstTokenIn(n, "اضغط", "اضغطي", "انقر", "دوس", "tap", "click", "اضغظ")) {
            String rest = afterFirstToken(n);
            rest = stripTapFiller(rest);
            if (!rest.isEmpty()) {
                p.type = Type.TAP;
                p.arg = originalTail(p.original, Arabic.normalize(p.original), rest);
                return p;
            }
        }

        // ---- open app with any navigation verb
        String app = stripOpenVerb(n);
        if (app != null && !app.isEmpty()) {
            p.type = Type.OPEN_APP;
            p.arg = originalTail(p.original, Arabic.normalize(p.original), app);
            return p;
        }

        // ---- bare app name (short phrase) -> try opening it
        if (n.split(" ").length <= 3) {
            p.type = Type.OPEN_APP;
            p.arg = n;
            return p;
        }

        // ---- known app mentioned inside a longer sentence
        String mentioned = mentionedApp(n);
        if (mentioned != null) {
            p.type = Type.OPEN_APP;
            p.arg = mentioned;
            return p;
        }

        p.type = Type.UNKNOWN;
        return p;
    }

    // ---------------------------------------------------------- piano game

    private static final String[] PIANO_NAMES = {
        "لعبه البيانو", "لعبة البيانو", "البيانو", "بيانو", "ماجيك تايلز",
        "ماجك تايلز", "البلاطات", "بلاطات البيانو", "magic tiles",
        "piano tiles", "magictiles",
    };

    /**
     * «العب لعبة البيانو» / «فوت لي على لعبة البيانو» / «شغّل البيانو
     * والعب عني» / «وقف اللعب» — dialect and Fusha. Callable on the
     * whole compound command before sequence splitting, because
     * «فوت على البيانو والعب» is one intention, not two commands.
     * Returns null when the command is not about the piano game.
     */
    public static Parsed parsePiano(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String n = stripFiller(Arabic.normalize(raw.trim()));
        String padded = " " + n + " ";

        boolean mentionsPiano = false;
        for (String name : PIANO_NAMES) {
            if (padded.contains(" " + Arabic.normalize(name) + " ")
                    || padded.contains(" " + Arabic.normalize(name))) {
                mentionsPiano = true;
                break;
            }
        }

        boolean stopWord = Arabic.containsAny(padded,
                " وقف ", " اوقف ", " وقفي ", " توقف ", " خلاص ", " بكفي ",
                " يكفي ", " stop ");
        boolean playWord = Arabic.containsAny(padded,
                " العب ", " العبها ", " العبلي ", " العب لي ", " تلعب ",
                " لعب ", " والعب ", " فوت ", " ادخل ", " شغل ", " افتح ",
                " روح ", " اذهب ", " play ");
        boolean playForMe = Arabic.containsAny(padded,
                " العب عني ", " العب بدالي ", " العب مكاني ",
                " العبها عني ", " والعب عني ");

        if ((mentionsPiano || padded.contains(" اللعب ")
                || padded.contains(" لعب ")) && stopWord && !playForMe) {
            Parsed p = new Parsed();
            p.original = raw.trim();
            p.normalized = n;
            p.type = Type.STOP_PIANO;
            return p;
        }
        boolean bareName = false;
        for (String name : PIANO_NAMES) {
            String nn = Arabic.normalize(name);
            if (n.equals(nn) || n.startsWith(nn + " ")) { bareName = true; break; }
        }
        if (mentionsPiano && (playWord || playForMe || bareName)) {
            Parsed p = new Parsed();
            p.original = raw.trim();
            p.normalized = n;
            p.type = Type.PLAY_PIANO;
            p.arg = "Magic Tiles";
            return p;
        }
        if (playForMe) {
            Parsed p = new Parsed();
            p.original = raw.trim();
            p.normalized = n;
            p.type = Type.PLAY_PIANO;
            p.arg = "Magic Tiles";
            return p;
        }
        return null;
    }

    // ------------------------------------------------------------- filler

    private static final String[] FILLER_PREFIXES = {
        "احتاج الى ", "احتاج ان ", "احتاج ", "محتاج ", "ابي ", "ابغي ",
        "ابغى ", "بدي ", "عايز ", "عاوز ", "ودي ", "ممكن ", "تقدر ",
        "لو سمحت ", "من فضلك ", "فضلا ", "يلا ", "خلينا ", "اريد ان ",
        "اريد ", "نفسي ", "اتمنى ", "هل يمكنك ", "يمكنك ", "قم ب",
        "يا نفذها ", "نفذها ", "يا مساعد ", "اسمع ", "شوف ",
        "انا عايز ", "انا ابي ", "انا بدي ", "انا محتاج ",
    };

    /** Strip polite/dialect filler so the real verb leads the sentence. */
    static String stripFiller(String n) {
        String s = n;
        boolean changed = true;
        int guard = 0;
        while (changed && guard++ < 6) {
            changed = false;
            for (String pre : FILLER_PREFIXES) {
                String p = Arabic.normalize(pre);
                if (s.startsWith(p + " ") || s.equals(p)) {
                    s = s.substring(p.length()).trim();
                    changed = true;
                } else if (pre.endsWith("ب") && s.startsWith(p)) {
                    // قم بفتح -> فتح
                    s = s.substring(p.length()).trim();
                    changed = true;
                }
            }
            // Leading و / ف connectors: وافتح -> افتح handled by sequence,
            // but a lone leading "و" before a verb is filler here.
            if (s.startsWith("و") && s.length() > 2) {
                String rest = s.substring(1);
                if (isOpenVerb(firstToken(rest)) || firstTokenIn(rest,
                        "ابحث", "اضغط", "اكتب", "مرر", "عاير")) {
                    s = rest;
                    changed = true;
                }
            }
        }
        return s;
    }

    /** الذهاب إلى X / الدخول على X / الانتقال لـ X / فتح X / تشغيل X -> X */
    private static String masdarTarget(String n) {
        String[] masdars = {"الذهاب", "الدخول", "الانتقال", "الرجوع", "التوجه",
                "فتح", "تشغيل", "زياره", "زيارة"};
        String f = firstToken(n);
        for (String m : masdars) {
            if (f.equals(Arabic.normalize(m))) {
                String rest = afterFirstToken(n);
                rest = stripPreposition(rest);
                if (!rest.isEmpty()) return stripAppWord(rest);
            }
        }
        return null;
    }

    private static String stripPreposition(String s) {
        String[] pres = {"الى ", "الي ", "ل ", "على ", "علي ", "عند ", "نحو ",
                "باتجاه ", "في "};
        for (String pre : pres) {
            if (s.startsWith(pre)) return s.substring(pre.length()).trim();
        }
        // Attached preposition: للخرائط / لواتساب when the rest is a known app.
        if (s.startsWith("لل") && s.length() > 4
                && AppAliases.exact("ال" + s.substring(2)) != null) {
            return ("ال" + s.substring(2)).trim();
        }
        if ((s.startsWith("ل") || s.startsWith("ب")) && s.length() > 3
                && AppAliases.exact(s.substring(1)) != null) {
            return s.substring(1).trim();
        }
        return s;
    }

    private static String stripAppWord(String s) {
        if (s.startsWith("تطبيق ")) return s.substring(6).trim();
        if (s.startsWith("برنامج ")) return s.substring(7).trim();
        return s;
    }

    // ------------------------------------------------------------- helpers

    private static String firstToken(String n) {
        int i = n.indexOf(' ');
        return i < 0 ? n : n.substring(0, i);
    }

    private static String afterFirstToken(String n) {
        int i = n.indexOf(' ');
        return i < 0 ? "" : n.substring(i + 1).trim();
    }

    private static boolean firstTokenIn(String n, String... words) {
        String f = firstToken(n);
        for (String w : words) if (f.equals(Arabic.normalize(w))) return true;
        return false;
    }

    static boolean isOpenVerb(String token) {
        String[] verbs = {"افتح", "افتحي", "تفتح", "روح", "روحي", "تروح", "اروح",
                "شغل", "شغلي", "تشغل", "ادخل", "تدخل", "اذهب", "تذهب", "انتقل",
                "وديني", "خذني", "رجعني", "وصلني", "حولني", "انقلني", "زر",
                "open", "launch", "go"};
        for (String v : verbs) if (token.equals(Arabic.normalize(v))) return true;
        return false;
    }

    /** Navigation verb + optional preposition -> target, or null. */
    private static String stripOpenVerb(String n) {
        String f = firstToken(n);
        if (!isOpenVerb(f)) return null;
        String rest = afterFirstToken(n);
        rest = stripPreposition(rest);
        rest = stripAppWord(rest);
        return rest;
    }

    private static String stripTapFiller(String rest) {
        String s = stripPreposition(rest);
        String[] fillers = {"الزر اللي يقول ", "الزر الذي يقول ", "زر يقول ",
                "الزر المكتوب عليه ", "المكتوب عليه ", "الزر ", "زر ",
                "اللي يقول ", "الذي يقول ", "على زر "};
        for (String f : fillers) {
            String nf = Arabic.normalize(f);
            if (s.startsWith(nf)) {
                s = s.substring(nf.length()).trim();
                break;
            }
        }
        return stripPreposition(s);
    }

    private static String swipeDirection(String n) {
        String padded = " " + n + " ";
        if (Arabic.containsAny(padded, " لتحت ", " تحت ", " لاسفل ", " اسفل ",
                " down ")) return "down";
        if (Arabic.containsAny(padded, " لفوق ", " فوق ", " لاعلى ", " اعلى ",
                " up ")) return "up";
        if (Arabic.containsAny(padded, " يمين ", " لليمين ", " right ")) return "right";
        if (Arabic.containsAny(padded, " يسار ", " لليسار ", " شمال ", " left "))
            return "left";
        return null;
    }

    /** حمّل تطبيق X / نزّل لي تطبيق X -> X (named download = store search). */
    private static String namedDownload(String rest) {
        String s = rest;
        if (s.startsWith("لي ")) s = s.substring(3).trim();
        if (s.startsWith("تطبيق ")) {
            String name = s.substring(6).trim();
            if (!name.isEmpty() && !name.equals("التطبيق")) return name;
        }
        if (s.startsWith("برنامج ")) {
            String name = s.substring(7).trim();
            if (!name.isEmpty()) return name;
        }
        return null;
    }

    private static String matchPlaySearch(String n) {
        String padded = " " + n + " ";
        String[] prefixes = {
            "ابحث في المتجر عن ", "ابحث بالمتجر عن ", "ابحث في بلاي ستور عن ",
            "دور في المتجر عن ", "دور بالمتجر عن ", "دور على تطبيق ",
            "ابحث عن تطبيق ", "ابحث عن برنامج ", "دور عن تطبيق ",
            "ابحث لي عن تطبيق ", "دور لي عن تطبيق ", "ابحث في المتجر ",
            "ابحث بالمتجر ", "نزل لي تطبيق ", "حمل لي تطبيق ",
        };
        for (String pre : prefixes) {
            String np = Arabic.normalize(pre);
            if (n.startsWith(np + " ")) {
                String rest = n.substring(np.length()).trim();
                rest = stripStoreTail(rest);
                if (!rest.isEmpty()) return rest;
            }
        }
        // دور على X في المتجر
        if (padded.contains(" في المتجر ") || padded.contains(" بالمتجر ")) {
            if (firstTokenIn(n, "ابحث", "دور")) {
                String rest = afterFirstToken(n)
                        .replace("في المتجر", "").replace("بالمتجر", "")
                        .replace("على", "").replace("عن", "").trim()
                        .replaceAll("\\s+", " ");
                if (!rest.isEmpty()) return rest;
            }
        }
        return null;
    }

    private static String stripStoreTail(String s) {
        String out = s;
        if (out.endsWith(" في المتجر")) out = out.substring(0, out.length() - 10).trim();
        if (out.endsWith(" بالمتجر")) out = out.substring(0, out.length() - 9).trim();
        return out;
    }

    private static String matchGoogleSearch(String n) {
        String[] prefixes = {
            "ابحث في جوجل عن ", "ابحث بجوجل عن ", "ابحث في قوقل عن ",
            "دور في جوجل عن ", "ابحث لي عن ", "دور لي على ", "دور لي عن ",
            "ابحث عن ", "دور عن ", "دور على ", "ابحث ", "دور ",
        };
        for (String pre : prefixes) {
            String np = Arabic.normalize(pre);
            if (n.startsWith(np + " ")) {
                String rest = n.substring(np.length()).trim();
                if (!rest.isEmpty()) return rest;
            }
        }
        return null;
    }

    private static String matchYouTube(String n) {
        String[] prefixes = {
            "ابحث في يوتيوب عن ", "ابحث باليوتيوب عن ", "دور في يوتيوب عن ",
            "شغل فيديو ", "شغل اغنيه ", "شغل أغنية ", "شغل لي فيديو ",
            "شغل لي اغنيه ", "افتح فيديو ", "حط فيديو ", "حط اغنيه ",
        };
        for (String pre : prefixes) {
            String np = Arabic.normalize(pre);
            if (n.startsWith(np + " ")) {
                String rest = n.substring(np.length()).trim();
                if (!rest.isEmpty()) return rest;
            }
        }
        return null;
    }

    private static String matchDial(String n) {
        if (!firstTokenIn(n, "اتصل", "كلم", "dial", "call")) return null;
        String rest = afterFirstToken(n);
        rest = stripPreposition(rest);
        if (rest.startsWith("رقم ")) rest = rest.substring(4).trim();
        if (rest.startsWith("على رقم ")) rest = rest.substring(8).trim();
        String digits = rest.replaceAll("[^0-9+]", "");
        // A phone number is mostly digits; a name is not a dial target.
        if (digits.replace("+", "").length() >= 5
                && digits.length() >= rest.replace(" ", "").length() - 1) {
            return digits;
        }
        return null;
    }

    private static String matchAsk(String n) {
        String[] prefixes = {
            "اساله ", "اسالها ", "اسال ", "قل له ", "قله ", "قل لها ",
            "كلمه ", "ابعت له ", "ابعث له ", "ارسل له ", "اسأله ",
        };
        for (String pre : prefixes) {
            String p = Arabic.normalize(pre);
            if (n.startsWith(p + " ")) {
                String rest = n.substring(p.length()).trim();
                if (!rest.isEmpty()) return rest;
            }
        }
        return null;
    }

    /** A known app alias appearing inside a longer sentence. */
    private static String mentionedApp(String n) {
        String[] tokens = n.split(" ");
        // Try 3-, 2-, then 1-token windows against the alias dictionary.
        for (int len = 3; len >= 1; len--) {
            for (int i = 0; i + len <= tokens.length; i++) {
                StringBuilder b = new StringBuilder();
                for (int j = i; j < i + len; j++) {
                    if (b.length() > 0) b.append(' ');
                    b.append(tokens[j]);
                }
                AppAliases.Entry e = AppAliases.exact(b.toString());
                if (e != null && e.packages.length > 0) return b.toString();
            }
        }
        return null;
    }

    private static String extractLink(String n) {
        for (String token : n.split(" ")) {
            String t = token.trim();
            if (t.matches("^(www\\.)?[a-z0-9][a-z0-9\\-]*(\\.[a-z0-9\\-]+)+(/[a-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]*)?$")
                    && t.contains(".")) {
                String tld = t.substring(t.lastIndexOf('.') + 1).split("/")[0];
                if (tld.length() >= 2 && tld.length() <= 10
                        && tld.matches("[a-z]+")) {
                    return t.startsWith("http") ? t : "https://" + t;
                }
            }
        }
        return null;
    }

    /**
     * Recover the user's original wording for the normalized tail:
     * drop as many leading tokens from the original as the normalized
     * prefix had. Falls back to the normalized tail itself.
     */
    private static String originalTail(String original, String normalized, String normTail) {
        if (normTail == null || normTail.isEmpty()) return "";
        int idx = normalized.lastIndexOf(normTail);
        if (idx <= 0) return normTail;
        String prefix = normalized.substring(0, idx).trim();
        int drop = prefix.isEmpty() ? 0 : prefix.split(" ").length;
        String[] origTokens = original.trim().split("\\s+");
        if (drop >= origTokens.length) return normTail;
        StringBuilder b = new StringBuilder();
        for (int i = drop; i < origTokens.length; i++) {
            if (b.length() > 0) b.append(' ');
            b.append(origTokens[i]);
        }
        String result = b.toString().trim();
        result = result.replaceAll("[.،؟!]+$", "").trim();
        return result.isEmpty() ? normTail : result;
    }
}
