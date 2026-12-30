package com.defha.naffidha;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure helpers for the visual-agent JSON protocol and Gemini payloads.
 *  No Android imports; covered by host JVM tests. */
public final class AgentJson {
    private AgentJson() {}

    public static final class Action {
        public String action = "";      // tap|type|swipe|back|home|open_app|wait|done|ask
        public int node = -1;           // node index, or -1
        public int x = -1;              // 0..1000 relative
        public int y = -1;
        public int x2 = -1;
        public int y2 = -1;
        public String text = "";        // type text / app name / question / direction
        public String reasonAr = "";
        public boolean dangerous = false;
        public boolean valid = false;
        public int hour = -1;           // alarm steps
        public int minute = 0;
    }

    /** Parse one agent action JSON object, tolerating code fences/prose. */
    public static Action parseAction(String raw) {
        Action a = new Action();
        if (raw == null) return a;
        String s = raw.trim();
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start < 0 || end <= start) return a;
        s = s.substring(start, end + 1);
        a.action = stringField(s, "action").trim().toLowerCase();
        a.node = intField(s, "node", -1);
        a.x = intField(s, "x", -1);
        a.y = intField(s, "y", -1);
        a.x2 = intField(s, "x2", -1);
        a.y2 = intField(s, "y2", -1);
        a.text = stringField(s, "text");
        a.reasonAr = stringField(s, "reason_ar");
        if (a.reasonAr.isEmpty()) a.reasonAr = stringField(s, "reason");
        a.dangerous = boolField(s, "dangerous");
        a.hour = intField(s, "hour", -1);
        a.minute = intField(s, "minute", 0);
        a.valid = isKnownAction(a.action);
        return a;
    }

    public static boolean isKnownAction(String action) {
        return "tap".equals(action) || "type".equals(action) || "swipe".equals(action)
                || "back".equals(action) || "home".equals(action)
                || "open_app".equals(action) || "wait".equals(action)
                || "done".equals(action) || "ask".equals(action)
                || "play_search".equals(action) || "google_search".equals(action)
                || "youtube_search".equals(action) || "alarm".equals(action);
    }

    /**
     * Danger detection beyond the model's own flag: send / pay / delete /
     * install / confirm-purchase wording in Arabic or English.
     * Input may be any text (reason, typed text, tapped node label).
     */
    public static boolean looksDangerous(String text) {
        if (text == null || text.isEmpty()) return false;
        String n = " " + Arabic.normalize(text) + " ";
        String[] words = {
            "ارسال", "ارسل", "ابعت", "ابعث", "send",
            "دفع", "ادفع", "شراء", "اشتري", "تاكيد الشراء", "pay", "buy",
            "purchase", "checkout",
            "حذف", "احذف", "مسح", "delete", "remove",
            "تثبيت", "ثبت", "install",
            "تحويل", "حواله", "transfer",
            "تاكيد", "confirm",
        };
        for (String w : words) {
            if (n.contains(" " + Arabic.normalize(w) + " ")
                    || n.contains(Arabic.normalize(w))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Parse a planner reply {"steps":[{...},{...}]} into actions,
     * tolerating code fences/prose and a single bare action object.
     */
    public static java.util.List<Action> parseSteps(String raw) {
        java.util.List<Action> out = new java.util.ArrayList<>();
        if (raw == null) return out;
        int stepsIdx = raw.indexOf("\"steps\"");
        String scope = stepsIdx >= 0 ? raw.substring(stepsIdx) : raw;
        int i = 0;
        while (i < scope.length() && out.size() < 12) {
            int start = scope.indexOf('{', i);
            if (start < 0) break;
            int depth = 0;
            boolean inString = false;
            boolean escaped = false;
            int end = -1;
            for (int j = start; j < scope.length(); j++) {
                char c = scope.charAt(j);
                if (escaped) { escaped = false; continue; }
                if (c == '\\' && inString) { escaped = true; continue; }
                if (c == '"') inString = !inString;
                if (inString) continue;
                if (c == '{') depth++;
                else if (c == '}') {
                    depth--;
                    if (depth == 0) { end = j; break; }
                }
            }
            if (end < 0) break;
            String obj = scope.substring(start, end + 1);
            if (obj.contains("\"action\"")) {
                Action a = parseAction(obj);
                if (a.valid) out.add(a);
                i = end + 1;
            } else {
                i = start + 1;
            }
        }
        return out;
    }

    /** Extract generated text from an OpenAI-compatible chat response. */
    public static String openAiText(String responseJson) {
        if (responseJson == null) return "";
        int choices = responseJson.indexOf("\"choices\"");
        String scope = choices >= 0 ? responseJson.substring(choices) : responseJson;
        return stringField(scope, "content");
    }

    /** Escape a string for embedding in a JSON string literal. */
    public static String escape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.toString();
    }

    /** Unescape a JSON string literal body. */
    public static String unescape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char e = s.charAt(++i);
                switch (e) {
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case '/': b.append('/'); break;
                    case '\\': b.append('\\'); break;
                    case '"': b.append('"'); break;
                    case 'u':
                        if (i + 4 < s.length()) {
                            try {
                                b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException ex) {
                                b.append('u');
                            }
                        } else b.append('u');
                        break;
                    default: b.append(e);
                }
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static final Pattern STRING_FIELD = Pattern.compile(
            "\"%s\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");

    public static String stringField(String json, String field) {
        Matcher m = Pattern.compile(String.format(STRING_FIELD.pattern(), Pattern.quote(field)))
                .matcher(json);
        return m.find() ? unescape(m.group(1)) : "";
    }

    public static int intField(String json, String field, int fallback) {
        Matcher m = Pattern.compile(
                "\"" + Pattern.quote(field) + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        if (!m.find()) return fallback;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static boolean boolField(String json, String field) {
        Matcher m = Pattern.compile(
                "\"" + Pattern.quote(field) + "\"\\s*:\\s*(true|false)").matcher(json);
        return m.find() && "true".equals(m.group(1));
    }

    /** Extract generated text from a Gemini generateContent response. */
    public static String geminiText(String responseJson) {
        if (responseJson == null) return "";
        // First "text" inside candidates parts. Thought parts carry
        // "thought": true before their text; skip those when present.
        Matcher m = Pattern.compile("\"text\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
                .matcher(responseJson);
        String first = "";
        while (m.find()) {
            String value = unescape(m.group(1));
            int windowStart = Math.max(0, m.start() - 120);
            String before = responseJson.substring(windowStart, m.start());
            if (before.contains("\"thought\"")) continue;
            if (first.isEmpty()) first = value;
            // Prefer a part that looks like our action JSON.
            if (value.contains("\"action\"")) return value;
        }
        return first;
    }

    /** Extract the provider's real error message, or "" when none. */
    public static String geminiError(String responseJson) {
        if (responseJson == null) return "";
        String message = stringField(responseJson, "message");
        String status = stringField(responseJson, "status");
        if (!message.isEmpty()) {
            return status.isEmpty() ? message : status + ": " + message;
        }
        return "";
    }

    /** Shorten a provider error for display while keeping its meaning. */
    public static String shortError(String error, int maxLen) {
        if (error == null) return "";
        String s = error.replaceAll("\\s+", " ").trim();
        if (s.length() <= maxLen) return s;
        return s.substring(0, Math.max(0, maxLen - 1)).trim() + "…";
    }
}
