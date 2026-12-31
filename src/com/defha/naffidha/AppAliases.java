package com.defha.naffidha;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spoken app names (Arabic / English / common speech-recognition
 * mishearings) -> known packages + display name. Pure, host-tested.
 * Keys are stored normalized (Arabic.normalize form).
 */
public final class AppAliases {
    private AppAliases() {}

    public static final class Entry {
        public final String display;
        public final String[] packages;
        Entry(String display, String[] packages) {
            this.display = display;
            this.packages = packages;
        }
    }

    private static final Map<String, Entry> MAP = new LinkedHashMap<>();

    private static void put(String display, String[] packages, String... names) {
        Entry e = new Entry(display, packages);
        for (String name : names) MAP.put(Arabic.normalize(name), e);
    }

    static {
        put("Gemini", new String[]{"com.google.android.apps.bard"},
                "جيمينا", "جيميناي", "جيمناي", "جمناي", "جيمني", "جيميني",
                "gemini", "جوجل جيمينا", "ذكاء جوجل");
        put("ChatGPT", new String[]{"com.openai.chatgpt"},
                "شات جي بي تي", "تشات جي بي تي", "شات جيبيتي", "تشات جيبيتي",
                "chatgpt", "chat gpt", "جي بي تي");
        put("واتساب", new String[]{"com.whatsapp"},
                "واتساب", "واتس", "واتس اب", "whatsapp", "الواتس", "الواتساب");
        put("واتساب أعمال", new String[]{"com.whatsapp.w4b"},
                "واتساب أعمال", "واتساب الاعمال", "واتس أعمال", "whatsapp business");
        put("تيليجرام", new String[]{"org.telegram.messenger",
                        "org.telegram.messenger.web"},
                "تيليجرام", "تلغرام", "تليجرام", "telegram", "التيليجرام");
        put("انستقرام", new String[]{"com.instagram.android"},
                "انستقرام", "انستغرام", "انستا", "انستجرام", "instagram", "الانستا");
        put("فيسبوك", new String[]{"com.facebook.katana", "com.facebook.lite"},
                "فيسبوك", "فيس بوك", "facebook", "الفيس");
        put("ماسنجر", new String[]{"com.facebook.orca"},
                "ماسنجر", "مسنجر", "messenger");
        put("يوتيوب", new String[]{"com.google.android.youtube"},
                "يوتيوب", "يوتوب", "youtube", "اليوتيوب");
        put("كروم", new String[]{"com.android.chrome"},
                "كروم", "chrome", "جوجل كروم", "قوقل كروم", "المتصفح");
        put("متجر Play", new String[]{"com.android.vending"},
                "المتجر", "متجر", "بلاي ستور", "play store", "متجر بلاي",
                "قوقل بلاي", "جوجل بلاي", "google play", "متجر التطبيقات");
        put("الخرائط", new String[]{"com.google.android.apps.maps"},
                "الخرائط", "خرائط", "خرايط", "maps", "خرائط جوجل", "قوقل ماب");
        put("جيميل", new String[]{"com.google.android.gm"},
                "جيميل", "جميل", "gmail", "البريد", "الإيميل", "الايميل");
        put("درايف", new String[]{"com.google.android.apps.docs"},
                "درايف", "drive", "جوجل درايف", "قوقل درايف");
        put("الصور", new String[]{"com.google.android.apps.photos",
                        "com.sec.android.gallery3d", "com.miui.gallery",
                        "com.coloros.gallery3d"},
                "الصور", "صور", "المعرض", "معرض", "photos", "gallery", "الاستوديو");
        put("الكاميرا", new String[]{"com.android.camera2",
                        "com.google.android.GoogleCamera", "com.sec.android.app.camera",
                        "com.miui.camera"},
                "الكاميرا", "كاميرا", "camera", "الكميرا");
        put("الساعة", new String[]{"com.google.android.deskclock",
                        "com.android.deskclock", "com.sec.android.app.clockpackage",
                        "com.oneplus.deskclock", "com.coloros.alarmclock",
                        "com.miui.clock"},
                "الساعة", "ساعة", "المنبه", "منبه", "clock", "المؤقت");
        put("الإعدادات", new String[]{"com.android.settings"},
                "الإعدادات", "اعدادات", "settings", "الضبط", "الضبطات");
        put("الملفات", new String[]{"com.google.android.documentsui",
                        "com.android.documentsui", "com.miui.filemanager",
                        "com.sec.android.app.myfiles"},
                "الملفات", "ملفات", "files", "مدير الملفات", "المستندات");
        put("الحاسبة", new String[]{"com.google.android.calculator",
                        "com.android.calculator2", "com.miui.calculator"},
                "الحاسبة", "حاسبة", "calculator", "الاله الحاسبه", "الآلة الحاسبة");
        put("جهات الاتصال", new String[]{"com.google.android.contacts",
                        "com.android.contacts", "com.samsung.android.contacts"},
                "جهات الاتصال", "الجهات", "contacts", "الأسماء", "الاسماء", "دليل الهاتف");
        put("الهاتف", new String[]{"com.google.android.dialer",
                        "com.android.dialer", "com.samsung.android.dialer"},
                "الهاتف", "الاتصال", "المكالمات", "phone", "الاتصالات", "التلفون");
        put("الرسائل", new String[]{"com.google.android.apps.messaging",
                        "com.android.mms", "com.samsung.android.messaging"},
                "الرسائل", "رسائل", "messages", "الرسايل", "المسجات");
        put("إكس", new String[]{"com.twitter.android"},
                "إكس", "اكس", "تويتر", "twitter", "x");
        put("تيك توك", new String[]{"com.zhiliaoapp.musically",
                        "com.ss.android.ugc.trill"},
                "تيك توك", "تيكتوك", "tiktok", "tik tok");
        put("سناب شات", new String[]{"com.snapchat.android"},
                "سناب شات", "سنابشات", "سناب", "snapchat");
        put("سبوتيفاي", new String[]{"com.spotify.music"},
                "سبوتيفاي", "سبوتفاي", "spotify");
        put("نتفليكس", new String[]{"com.netflix.mediaclient"},
                "نتفليكس", "نتفلكس", "netflix");
        put("التقويم", new String[]{"com.google.android.calendar",
                        "com.android.calendar"},
                "التقويم", "تقويم", "calendar", "الرزنامه");
        put("جوجل", new String[]{"com.google.android.googlequicksearchbox"},
                "جوجل", "قوقل", "google");
        put("كلود", new String[]{"com.anthropic.claude"},
                "كلود", "claude", "كلاود");
        put("ديب سيك", new String[]{"com.deepseek.chat"},
                "ديب سيك", "ديبسيك", "deepseek");
        put("كو بايلوت", new String[]{"com.microsoft.copilot"},
                "كو بايلوت", "كوبايلوت", "copilot");
        put("زووم", new String[]{"us.zoom.videomeetings"},
                "زووم", "zoom");
        put("ميت", new String[]{"com.google.android.apps.meetings",
                        "com.google.android.apps.tachyon"},
                "ميت", "meet", "جوجل ميت");
        put("أوبر", new String[]{"com.ubercab"}, "أوبر", "اوبر", "uber");
        put("أمازون", new String[]{"com.amazon.mShop.android.shopping"},
                "أمازون", "امازون", "amazon");
        put("شي إن", new String[]{"com.zzkko"}, "شي إن", "شي ان", "shein");
        put("علي إكسبريس", new String[]{"com.alibaba.aliexpresshd"},
                "علي اكسبريس", "علي إكسبريس", "aliexpress");
        put("تيمو", new String[]{"com.einnovation.temu"}, "تيمو", "temu");
        put("بينترست", new String[]{"com.pinterest"},
                "بينترست", "بنترست", "pinterest");
        put("لينكدإن", new String[]{"com.linkedin.android"},
                "لينكدإن", "لينكد ان", "linkedin");
        put("ريديت", new String[]{"com.reddit.frontpage"}, "ريديت", "reddit");
        put("ديسكورد", new String[]{"com.discord"}, "ديسكورد", "discord");
        put("سيجنال", new String[]{"org.thoughtcrime.securesms"},
                "سيجنال", "signal");
        put("شازام", new String[]{"com.shazam.android"}, "شازام", "shazam");
        put("ترجمة جوجل", new String[]{"com.google.android.apps.translate"},
                "الترجمة", "ترجمة", "translate", "المترجم", "ترجمه جوجل");
        put("المفكرة", new String[]{"com.google.android.keep",
                        "com.samsung.android.app.notes", "com.miui.notes"},
                "المفكرة", "مفكرة", "الملاحظات", "notes", "keep", "النوت");
        put("المسجل", new String[]{"com.google.android.apps.recorder",
                        "com.android.soundrecorder"},
                "المسجل", "مسجل الصوت", "recorder", "التسجيل");
        put("الراديو", new String[]{"com.android.fmradio"}, "الراديو", "راديو", "fm");
        put("البوصلة", new String[]{"com.google.android.apps.maps"},
                "البوصلة", "بوصلة", "compass");
        put("المصباح", new String[]{}, "المصباح", "الكشاف", "الفلاش", "flashlight");
        put("الطقس", new String[]{"com.google.android.apps.weather"},
                "الطقس", "طقس", "weather", "الأحوال الجوية");
        put("القرآن", new String[]{"com.quran.labs.androidquran"},
                "القرآن", "القران", "quran", "المصحف");
        put("Magic Tiles", new String[]{"com.youmusic.magictiles",
                        "com.cmplay.tiles2", "com.magictiles.magictiles3"},
                "البيانو", "لعبة البيانو", "لعبه البيانو", "بيانو",
                "ماجيك تايلز", "ماجك تايلز", "البلاطات", "بلاطات البيانو",
                "magic tiles", "piano tiles", "magictiles");
    }

    /** Exact alias lookup for a spoken name, or null. */
    public static Entry exact(String spoken) {
        String want = Arabic.normalize(spoken);
        if (want.isEmpty()) return null;
        Entry e = MAP.get(want);
        if (e != null) return e;
        if (want.startsWith("ال") && want.length() > 3) {
            e = MAP.get(want.substring(2));
            if (e != null) return e;
        } else {
            e = MAP.get("ال" + want);
            if (e != null) return e;
        }
        // Attached preposition: لواتساب / بجيمينا
        if ((want.startsWith("ل") || want.startsWith("ب")) && want.length() > 3) {
            e = MAP.get(want.substring(1));
            if (e != null) return e;
        }
        return null;
    }

    /** Best fuzzy alias candidate at/above minScore, or null. */
    public static Suggestion fuzzy(String spoken, int minScore) {
        String want = Arabic.normalize(spoken);
        if (want.isEmpty()) return null;
        Entry best = null;
        int bestScore = 0;
        for (Map.Entry<String, Entry> kv : MAP.entrySet()) {
            int score = Arabic.similarity(want, kv.getKey());
            if (score > bestScore) {
                bestScore = score;
                best = kv.getValue();
            }
        }
        if (best != null && bestScore >= minScore) {
            return new Suggestion(best, bestScore);
        }
        return null;
    }

    public static final class Suggestion {
        public final Entry entry;
        public final int score;
        Suggestion(Entry entry, int score) {
            this.entry = entry;
            this.score = score;
        }
    }

    public static int size() { return MAP.size(); }
}
