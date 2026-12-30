package com.defha.naffidha;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Locally learned phrases: normalized phrase -> canonical command that
 * the local planner can replay. Stored as "phrase\tcommand" lines.
 * Pure, host-tested.
 */
public final class Learned {
    private Learned() {}

    public static Map<String, String> decode(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null) return out;
        for (String line : raw.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            String phrase = line.substring(0, tab).trim();
            String command = line.substring(tab + 1).trim();
            if (!phrase.isEmpty() && !command.isEmpty()) out.put(phrase, command);
        }
        return out;
    }

    public static String encode(Map<String, String> map) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> kv : map.entrySet()) {
            if (b.length() > 0) b.append('\n');
            b.append(kv.getKey().replace('\t', ' ').replace('\n', ' '))
                    .append('\t')
                    .append(kv.getValue().replace('\t', ' ').replace('\n', ' '));
        }
        return b.toString();
    }

    /** Canonical command for a spoken phrase, or null. */
    public static String lookup(String raw, String spoken) {
        String key = Arabic.normalize(spoken);
        if (key.isEmpty()) return null;
        String command = decode(raw).get(key);
        // Never learn a phrase into itself (would loop forever).
        if (command != null && Arabic.normalize(command).equals(key)) return null;
        return command;
    }

    /** Add/replace one learned phrase; returns the new stored form. */
    public static String learn(String raw, String spoken, String canonicalCommand) {
        String key = Arabic.normalize(spoken);
        if (key.isEmpty() || canonicalCommand == null
                || canonicalCommand.trim().isEmpty()
                || Arabic.normalize(canonicalCommand).equals(key)) {
            return raw == null ? "" : raw;
        }
        Map<String, String> map = decode(raw);
        map.remove(key);
        // Newest first, capped so the list stays reviewable.
        Map<String, String> out = new LinkedHashMap<>();
        out.put(key, canonicalCommand.trim());
        out.putAll(map);
        while (out.size() > 60) {
            String last = null;
            for (String k : out.keySet()) last = k;
            out.remove(last);
        }
        return encode(out);
    }

    public static String forget(String raw, String phraseKey) {
        Map<String, String> map = decode(raw);
        map.remove(phraseKey);
        return encode(map);
    }

    public static List<String[]> entries(String raw) {
        List<String[]> out = new ArrayList<>();
        for (Map.Entry<String, String> kv : decode(raw).entrySet()) {
            out.add(new String[]{kv.getKey(), kv.getValue()});
        }
        return out;
    }
}
