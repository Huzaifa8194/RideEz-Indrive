package com.rideez.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure matching logic for one InDrive ride card or ride screen (no Android types, unit-tested).
 *
 * Real InDrive layout (driver list and the "Ride request" sheet), in reading order:
 *   [~477 m] [PKR2,452] [Fair price] [Pickup (Area, City)] [Drop-off (Area, City)] [Ride A/C] [comment]
 * So: the first fare, then the first two address lines after it are pickup (A) and drop-off (B).
 */
public final class RideMatcher {

    /** Where keywords are searched. Values are stored in prefs, keep them stable. */
    public static final int MODE_BOTH = 0;     // pickup or drop-off
    public static final int MODE_DROPOFF = 1;
    public static final int MODE_PICKUP = 2;

    private static final Pattern FARE_PREFIX =
            Pattern.compile("(?:pkr|rs\\.?|₨|روپے)\\s*([0-9][0-9,]{1,6})", Pattern.CASE_INSENSITIVE);
    private static final Pattern FARE_SUFFIX =
            Pattern.compile("([0-9][0-9,]{1,6})\\s*(?:pkr|rs\\b|₨|روپے)", Pattern.CASE_INSENSITIVE);
    private static final Pattern META_LINE = Pattern.compile(
            "^[~≈]?\\s*\\d+([.,]\\d+)?\\s*(km|m|min|mins|minute|minutes|h|hr|sec|s)\\b.*|^\\d([.,]\\d+)?$|^\\(\\d+\\)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ID_LIKE = Pattern.compile("^[\\w.]+:id/.*");

    public enum Verdict { MATCH, NO_KEYWORD, EXCLUDED, FARE_TOO_LOW }

    public static final String WHERE_PICKUP = "pickup", WHERE_DROPOFF = "drop-off", WHERE_CARD = "card";

    /** The card split into what a driver reads. Any field may be null. */
    public static final class Parsed {
        public int fare = -1;
        public String pickup, dropoff, meta;
        /** True when both addresses look like InDrive addresses ("Place (Area, City)"). */
        public boolean confident;
    }

    public static final class Result {
        public final Verdict verdict;
        public final String keyword;   // normalised keyword that hit (null if none)
        public final String where;     // WHERE_* the keyword was found
        public final Parsed card;
        public final String reason;    // short human reason, for the overlay

        Result(Verdict v, String k, String w, Parsed p, String r) {
            verdict = v; keyword = k; where = w; card = p; reason = r;
        }

        public boolean isMatch() { return verdict == Verdict.MATCH; }
        public int fare() { return card.fare; }
    }

    public static final class Rules {
        public List<String> keywords = new ArrayList<>();
        public List<String> exclude = new ArrayList<>();
        public int mode = MODE_BOTH;
        public int minFare = 0;
    }

    private RideMatcher() {}

    // ------------------------------------------------------------------ parsing

    public static Parsed parse(List<String> lines) {
        Parsed p = new Parsed();
        int start = 0;
        for (int i = 0; i < lines.size(); i++) {
            int f = fareIn(lines.get(i));
            if (f >= 0) { p.fare = f; start = i + 1; break; }
        }
        List<String> cands = new ArrayList<>(), strong = new ArrayList<>();
        for (int i = start; i < lines.size(); i++) {
            String t = lines.get(i).trim();
            if (!isAddress(t)) continue;
            cands.add(t);
            if (t.contains("(") || t.contains(",")) strong.add(t);
        }
        p.confident = strong.size() >= 2;
        List<String> use = p.confident ? strong : cands;
        if (use.size() >= 1) p.pickup = use.get(0);
        if (use.size() >= 2) p.dropoff = use.get(1);

        StringBuilder meta = new StringBuilder();
        for (String l : lines) {
            String t = l.trim();
            if (META_LINE.matcher(t.toLowerCase(Locale.ROOT)).matches() && t.matches(".*[a-zA-Z].*")) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(t);
            }
        }
        p.meta = meta.length() == 0 ? null : meta.toString();
        return p;
    }

    static boolean isAddress(String t) {
        if (t.length() < 3) return false;
        if (fareIn(t) >= 0) return false;
        String low = t.toLowerCase(Locale.ROOT);
        if (META_LINE.matcher(low).matches()) return false;
        if (ID_LIKE.matcher(t).matches()) return false;
        if (low.endsWith(" price") || low.equals("price")) return false; // "Fair price" badge
        for (int i = 0; i < t.length(); i++) if (Character.isLetter(t.charAt(i))) return true;
        return false;
    }

    // ------------------------------------------------------------------ matching

    public static Result evaluate(List<String> lines, Rules r) {
        Parsed p = parse(lines);
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append(" | ");
        String all = Prefs.norm(sb);

        if (r.keywords.isEmpty()) return new Result(Verdict.NO_KEYWORD, null, null, p, "no area set");
        String ex = firstWordMatch(all, r.exclude);
        if (ex != null) return new Result(Verdict.EXCLUDED, null, null, p, "mentions " + Prefs.titleCase(ex));

        String inPick = p.pickup == null ? null : firstWordMatch(Prefs.norm(p.pickup), r.keywords);
        String inDrop = p.dropoff == null ? null : firstWordMatch(Prefs.norm(p.dropoff), r.keywords);
        boolean parsed = p.pickup != null && p.dropoff != null;

        String hit = null, where = null;
        switch (r.mode) {
            case MODE_PICKUP:
                if (inPick != null) { hit = inPick; where = WHERE_PICKUP; }
                break;
            case MODE_DROPOFF:
                if (inDrop != null) { hit = inDrop; where = WHERE_DROPOFF; }
                break;
            default:
                if (inDrop != null) { hit = inDrop; where = WHERE_DROPOFF; }
                else if (inPick != null) { hit = inPick; where = WHERE_PICKUP; }
                else if (!p.confident) {
                    // Layout not recognised: fall back to the whole card (also catches split nodes).
                    hit = firstWordMatch(all, r.keywords);
                    if (hit != null) where = WHERE_CARD;
                }
        }

        if (hit == null) {
            String reason;
            if (r.mode == MODE_DROPOFF && inPick != null) reason = Prefs.titleCase(inPick) + " is the pickup";
            else if (r.mode == MODE_PICKUP && inDrop != null) reason = Prefs.titleCase(inDrop) + " is the drop-off";
            else if (r.mode != MODE_BOTH && !parsed) reason = "couldn't read pickup/drop-off";
            else reason = "not your area";
            return new Result(Verdict.NO_KEYWORD, null, null, p, reason);
        }
        if (r.minFare > 0 && p.fare >= 0 && p.fare < r.minFare) {
            return new Result(Verdict.FARE_TOO_LOW, hit, where, p, "under PKR " + r.minFare);
        }
        return new Result(Verdict.MATCH, hit, where, p, Prefs.titleCase(hit) + " in " + where);
    }

    /** Stable identity for a ride: fare + addresses. Ignores "Just now", "~477 m" and other ticking text. */
    public static String identity(List<String> lines) {
        Parsed p = parse(lines);
        if (p.pickup != null || p.dropoff != null) {
            return p.fare + "|" + Prefs.norm(p.pickup) + "|" + Prefs.norm(p.dropoff);
        }
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            String t = l.trim();
            if (META_LINE.matcher(t.toLowerCase(Locale.ROOT)).matches()) continue;
            if (t.toLowerCase(Locale.ROOT).contains("ago") || t.equalsIgnoreCase("just now")) continue;
            sb.append(Prefs.norm(t)).append('|');
        }
        String s = sb.toString();
        return s.length() > 240 ? s.substring(0, 240) : s;
    }

    /** "Galleria Islamabad (I-8 Markaz, Islamabad)" -> "Galleria Islamabad". */
    public static String shortPlace(String address) {
        if (address == null) return null;
        int i = address.indexOf(" (");
        return (i > 0 ? address.substring(0, i) : address).trim();
    }

    // ------------------------------------------------------------------ primitives

    /** First fare-looking number on the card, e.g. "PKR2,452", "Rs. 1,200", "650 PKR". */
    public static int extractFare(List<String> lines) {
        for (String l : lines) {
            int f = fareIn(l);
            if (f >= 0) return f;
        }
        return -1;
    }

    public static int fareIn(String s) {
        if (s == null) return -1;
        Matcher m = FARE_PREFIX.matcher(s);
        if (!m.find()) {
            m = FARE_SUFFIX.matcher(s);
            if (!m.find()) return -1;
        }
        try {
            return Integer.parseInt(m.group(1).replace(",", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Whole-word, normalised: "wah" hits "near wah cantt" but not "wahdat road". */
    public static String firstWordMatch(String normText, List<String> kws) {
        if (normText == null || normText.isEmpty() || kws == null) return null;
        String padded = " " + normText + " ";
        for (String k : kws) {
            if (!k.isEmpty() && padded.contains(" " + k + " ")) return k;
        }
        return null;
    }
}
