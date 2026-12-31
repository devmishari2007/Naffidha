package com.defha.naffidha;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure parsing/mapping for the heavy on-device model's intent JSON
 * (see intent-schema.json in the local-model prep). No Android imports;
 * host JVM tested. The model only understands; the existing local
 * executor executes, with the same dangerous-step confirmation and
 * password/OTP stop as every other path.
 */
public final class LocalIntent {
    private LocalIntent() {}

    public static final class Intent {
        public String action = "unknown";
        public String target = "";
        public String text = "";
        public int hour = -1;
        public int minute = -1;
        public int seconds = -1;
        public String direction = "";
        public final List<Intent> steps = new ArrayList<>();

        public boolean isUnknown() {
            return "unknown".equals(action) && steps.isEmpty();
        }

        /** Short Arabic description for the test button / status pill. */
        public String describeAr() {
            if (!steps.isEmpty()) {
                StringBuilder b = new StringBuilder("خطوات: ");
                for (int i = 0; i < steps.size(); i++) {
                    if (i > 0) b.append(" ثم ");
                    b.append(steps.get(i).describeAr());
                }
                return b.toString();
            }
            switch (action) {
                case "open_app": return "افتح تطبيق " + target;
                case "store_search": return "ابحث في المتجر عن " + text;
                case "install_tap": return "اضغط تثبيت";
                case "type": return "اكتب: " + text;
                case "ask_send": return "اكتب وأرسل: " + text;
                case "tap_text": return "اضغط على «" + target + "»";
                case "swipe": return "مرّر " + directionAr(direction);
                case "back": return "ارجع";
                case "home": return "الرئيسية";
                case "alarm": return "منبه " + hour + ":"
                        + String.format(java.util.Locale.ROOT, "%02d", Math.max(0, minute));
                case "timer": return "مؤقت " + seconds + " ثانية";
                case "web_search": return "ابحث في الويب عن " + text;
                case "youtube_search": return "ابحث في يوتيوب عن " + text;
                case "volume": return "الصوت: " + directionAr(direction);
                case "dial": return "اتصل على " + target;
                case "read_screen": return "اقرأ الشاشة";
                default: return "غير مفهوم";
            }
        }

        private static String directionAr(String d) {
            if ("down".equals(d)) return "لتحت";
            if ("up".equals(d)) return "لفوق";
            if ("left".equals(d)) return "يسار";
            if ("right".equals(d)) return "يمين";
            if ("louder".equals(d)) return "علّي";
            if ("quieter".equals(d)) return "وطّي";
            if ("mute".equals(d)) return "اكتم";
            return d;
        }
    }

    private static boolean known(String a) {
        return "open_app".equals(a) || "store_search".equals(a)
                || "install_tap".equals(a) || "type".equals(a)
                || "ask_send".equals(a) || "tap_text".equals(a)
                || "swipe".equals(a) || "back".equals(a) || "home".equals(a)
                || "alarm".equals(a) || "timer".equals(a)
                || "web_search".equals(a) || "youtube_search".equals(a)
                || "volume".equals(a) || "dial".equals(a)
                || "read_screen".equals(a) || "unknown".equals(a);
    }

    /** Parse the grammar-forced intent JSON; never throws. */
    public static Intent parse(String raw) {
        Intent out = new Intent();
        if (raw == null) return out;
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) return out;
        String s = raw.substring(start, end + 1);
        fill(out, s);
        // Steps: objects inside the steps array, parsed one by one.
        int stepsIdx = s.indexOf("\"steps\"");
        if (stepsIdx >= 0) {
            int i = s.indexOf('[', stepsIdx);
            if (i >= 0) {
                while (i < s.length() && out.steps.size() < 8) {
                    int objStart = s.indexOf('{', i);
                    if (objStart < 0) break;
                    int objEnd = matchingBrace(s, objStart);
                    if (objEnd < 0) break;
                    Intent step = new Intent();
                    fill(step, s.substring(objStart, objEnd + 1));
                    if (!"unknown".equals(step.action)) out.steps.add(step);
                    i = objEnd + 1;
                }
            }
        }
        return out;
    }

    private static void fill(Intent in, String obj) {
        String a = AgentJson.stringField(obj, "action").trim().toLowerCase();
        in.action = known(a) ? a : "unknown";
        in.target = AgentJson.stringField(obj, "target").trim();
        in.text = AgentJson.stringField(obj, "text").trim();
        in.hour = AgentJson.intField(obj, "hour", -1);
        in.minute = AgentJson.intField(obj, "minute", -1);
        in.seconds = AgentJson.intField(obj, "seconds", -1);
        in.direction = AgentJson.stringField(obj, "direction").trim().toLowerCase();
    }

    private static int matchingBrace(String s, int start) {
        int depth = 0;
        boolean inString = false, escaped = false;
        for (int j = start; j < s.length(); j++) {
            char c = s.charAt(j);
            if (escaped) { escaped = false; continue; }
            if (c == '\\' && inString) { escaped = true; continue; }
            if (c == '"') inString = !inString;
            if (inString) continue;
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return j;
        }
        return -1;
    }

    /**
     * Flatten to executable intents: compound steps win; a root action
     * plus steps means root first, then the steps.
     */
    public static List<Intent> flatten(Intent in) {
        List<Intent> out = new ArrayList<>();
        if (in == null) return out;
        if (!"unknown".equals(in.action)) out.add(in);
        out.addAll(in.steps);
        return out;
    }

    /** Map one intent onto the existing local executor's Parsed form. */
    public static CommandParser.Parsed toParsed(Intent in) {
        CommandParser.Parsed p = new CommandParser.Parsed();
        if (in == null) return p;
        switch (in.action) {
            case "open_app":
                p.type = CommandParser.Type.OPEN_APP; p.arg = in.target; break;
            case "store_search":
                p.type = CommandParser.Type.PLAY_SEARCH;
                p.arg = in.text.isEmpty() ? in.target : in.text; break;
            case "install_tap":
                p.type = CommandParser.Type.INSTALL; break;
            case "type":
                p.type = CommandParser.Type.TYPE; p.arg = in.text; break;
            case "ask_send":
                p.type = CommandParser.Type.ASK; p.arg = in.text; break;
            case "tap_text":
                p.type = CommandParser.Type.TAP;
                p.arg = in.target.isEmpty() ? in.text : in.target; break;
            case "swipe":
                p.type = CommandParser.Type.SWIPE; p.direction = in.direction; break;
            case "back":
                p.type = CommandParser.Type.BACK; break;
            case "home":
                p.type = CommandParser.Type.HOME; break;
            case "alarm":
                p.type = CommandParser.Type.ALARM;
                p.hour = in.hour; p.minute = Math.max(0, in.minute); break;
            case "timer":
                p.type = CommandParser.Type.TIMER; p.seconds = in.seconds; break;
            case "web_search":
                p.type = CommandParser.Type.GOOGLE_SEARCH; p.arg = in.text; break;
            case "youtube_search":
                p.type = CommandParser.Type.YOUTUBE_SEARCH; p.arg = in.text; break;
            case "volume":
                p.type = "louder".equals(in.direction)
                        ? CommandParser.Type.VOLUME_UP
                        : "mute".equals(in.direction)
                        ? CommandParser.Type.VOLUME_MUTE
                        : CommandParser.Type.VOLUME_DOWN;
                break;
            case "dial":
                p.type = CommandParser.Type.DIAL; p.arg = in.target; break;
            case "read_screen":
                p.type = CommandParser.Type.READ_SCREEN; break;
            default:
                p.type = CommandParser.Type.UNKNOWN; break;
        }
        return p;
    }

    /** Decision chain: rules first, then local model, then cloud. */
    public enum Chain { RULES, LOCAL_MODEL, CLOUD, TEACH }

    public static Chain decideChain(boolean rulesKnown, boolean modelReady,
                                    boolean cloudAllowed, boolean hasKey) {
        if (rulesKnown) return Chain.RULES;
        if (modelReady) return Chain.LOCAL_MODEL;
        if (cloudAllowed && hasKey) return Chain.CLOUD;
        return Chain.TEACH;
    }

    /** Download state from file facts only; never guesses progress. */
    public enum DownloadState { NOT_DOWNLOADED, PARTIAL, READY, CORRUPT }

    public static DownloadState downloadState(long destBytes, long partBytes,
                                              long expectedBytes,
                                              boolean hashVerified) {
        if (destBytes == expectedBytes && expectedBytes > 0) {
            return hashVerified ? DownloadState.READY : DownloadState.CORRUPT;
        }
        if (destBytes > 0 && destBytes != expectedBytes) {
            return DownloadState.CORRUPT;
        }
        if (partBytes > 0 && partBytes < expectedBytes) {
            return DownloadState.PARTIAL;
        }
        if (partBytes >= expectedBytes && expectedBytes > 0) {
            return DownloadState.CORRUPT;
        }
        return DownloadState.NOT_DOWNLOADED;
    }

    public static int percent(long done, long total) {
        if (total <= 0) return 0;
        long pct = done * 100 / total;
        return (int) Math.max(0, Math.min(100, pct));
    }
}
