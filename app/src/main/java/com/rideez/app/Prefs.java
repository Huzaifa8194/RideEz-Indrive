package com.rideez.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** All user settings, stored in SharedPreferences. */
public final class Prefs {
    public static final String FILE = "rideez";

    public static final String K_ENABLED = "enabled";
    public static final String K_KEYWORDS = "keywords";
    public static final String K_EXCLUDE = "exclude";
    public static final String K_MATCH_MODE = "match_mode";          // 0 whole card, 1 destination line
    public static final String K_MIN_FARE = "min_fare";
    public static final String K_OPEN = "open_ride";
    public static final String K_AUTO_ACCEPT = "auto_accept";
    public static final String K_VERIFY = "verify_on_sheet";
    public static final String K_BACK_ON_VANISH = "back_on_vanish";
    public static final String K_ACCEPT_TEXTS = "accept_texts";
    public static final String K_STOP_AFTER_ACCEPT = "stop_after_accept";
    public static final String K_ALERT = "alert";
    public static final String K_OVERLAY = "overlay";
    public static final String K_KEEP_AWAKE = "keep_awake";
    public static final String K_SPEED = "speed";                    // 0 fast, 1 normal, 2 saver
    public static final String K_PACKAGES = "packages";
    public static final String K_HUD_EXPANDED = "hud_expanded";
    public static final String K_DEPTH = "read_depth";          // rides to read: 0 = on screen only
    public static final String K_LOUD = "loud_beep";            // extra beep on the alarm stream

    public static final String DEFAULT_KEYWORDS = "Wah Cantt\nWah";
    public static final String DEFAULT_ACCEPT = "Accept\nقبول";
    public static final String DEFAULT_PACKAGES = "sinet.startup.inDriver";

    private Prefs() {}

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) { return sp(c).getBoolean(K_ENABLED, false); }
    public static void setEnabled(Context c, boolean v) { sp(c).edit().putBoolean(K_ENABLED, v).apply(); }

    public static boolean bool(Context c, String k) { return sp(c).getBoolean(k, defBool(k)); }
    public static void setBool(Context c, String k, boolean v) { sp(c).edit().putBoolean(k, v).apply(); }

    public static boolean defBool(String k) {
        switch (k) {
            case K_ENABLED:
            case K_BACK_ON_VANISH:
            case K_LOUD:
                return false;
            default:
                return true; // open, accept, verify, stop-after, alert, overlay, keep awake
        }
    }

    public static int matchMode(Context c) { return sp(c).getInt(K_MATCH_MODE, 0); }
    public static int minFare(Context c) { return Math.max(0, sp(c).getInt(K_MIN_FARE, 0)); }
    /** How many rides to read by scrolling the list (0 = only what's on screen). */
    public static int depth(Context c) { return Math.max(0, sp(c).getInt(K_DEPTH, 10)); }

    public static int speed(Context c) { return sp(c).getInt(K_SPEED, 1); }

    public static int scanMs(Context c) {
        switch (speed(c)) {
            case 0: return 120;
            case 2: return 500;
            default: return 250;
        }
    }

    public static void setInt(Context c, String k, int v) { sp(c).edit().putInt(k, v).apply(); }
    public static void setString(Context c, String k, String v) { sp(c).edit().putString(k, v).apply(); }

    public static String keywordsRaw(Context c) { return sp(c).getString(K_KEYWORDS, DEFAULT_KEYWORDS); }
    public static String excludeRaw(Context c) { return sp(c).getString(K_EXCLUDE, ""); }
    public static String acceptRaw(Context c) { return sp(c).getString(K_ACCEPT_TEXTS, DEFAULT_ACCEPT); }
    public static String packagesRaw(Context c) { return sp(c).getString(K_PACKAGES, DEFAULT_PACKAGES); }

    /** Display versions (original casing), one per entry. */
    public static List<String> keywordsDisplay(Context c) { return splitRaw(keywordsRaw(c)); }

    public static List<String> keywords(Context c) { return splitNorm(keywordsRaw(c)); }
    public static List<String> exclude(Context c) { return splitNorm(excludeRaw(c)); }
    public static List<String> acceptTexts(Context c) { return splitNorm(acceptRaw(c)); }
    public static List<String> packages(Context c) { return splitRaw(packagesRaw(c)); }

    public static List<String> splitRaw(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String s : raw.split("[,\\n]")) {
            s = s.trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }

    public static String joinRaw(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String s : items) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(s.trim());
        }
        return sb.toString();
    }

    public static List<String> splitNorm(String raw) {
        List<String> out = new ArrayList<>();
        for (String s : splitRaw(raw)) {
            String n = norm(s);
            if (!n.isEmpty() && !out.contains(n)) out.add(n);
        }
        return out;
    }

    /** Lower-case, punctuation to spaces, collapse whitespace. Keeps Urdu letters. */
    public static String norm(CharSequence cs) {
        if (cs == null) return "";
        String s = cs.toString().toLowerCase(Locale.ROOT);
        s = s.replaceAll("[\\p{Punct}\\u00A0\\u200E\\u200F\\u060C\\u06D4]", " ");
        s = s.replaceAll("\\s+", " ").trim();
        // Sector names: "F-10", "F 10" and "F10" all become "f10" (also I-8, G-11 ...).
        s = s.replaceAll("(?<![\\p{L}\\d])(\\p{L}) (\\d)", "$1$2");
        return s;
    }

    /** "wah cantt" -> "Wah Cantt" for the sign when the user typed lower-case. */
    public static String titleCase(String s) {
        StringBuilder sb = new StringBuilder();
        for (String w : s.trim().split("\\s+")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            boolean allLower = w.equals(w.toLowerCase(Locale.ROOT));
            sb.append(allLower ? Character.toUpperCase(w.charAt(0)) + w.substring(1) : w);
        }
        return sb.toString();
    }
}
