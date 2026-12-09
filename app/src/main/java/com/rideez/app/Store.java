package com.rideez.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** Today's counters, ride history, the live log, and a tiny event bus for the UI. */
public final class Store {

    // ---------- event bus ----------
    public static final int EV_LOG = 1, EV_STATS = 2, EV_STATE = 3, EV_MATCH = 4;

    public interface Listener { void onStoreEvent(int type, Object payload); }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void listen(Listener l) { LISTENERS.addIfAbsent(l); }
    public static void unlisten(Listener l) { LISTENERS.remove(l); }

    public static void emit(int type, Object payload) {
        MAIN.post(() -> { for (Listener l : LISTENERS) l.onStoreEvent(type, payload); });
    }

    // ---------- live log ----------
    private static final ArrayDeque<String> LOG = new ArrayDeque<>();
    private static final int LOG_MAX = 300;

    public static void log(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        synchronized (LOG) {
            LOG.addLast(ts + "  " + msg);
            while (LOG.size() > LOG_MAX) LOG.removeFirst();
        }
        emit(EV_LOG, msg);
    }

    public static String logText() {
        StringBuilder sb = new StringBuilder();
        synchronized (LOG) {
            Iterator<String> it = LOG.descendingIterator();
            while (it.hasNext()) sb.append(it.next()).append('\n');
        }
        return sb.toString();
    }

    public static void clearLog() {
        synchronized (LOG) { LOG.clear(); }
        emit(EV_LOG, null);
    }

    // ---------- today's stats ----------
    private static final String SP = "rideez_stats";

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    private static String today() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }

    private static void rollDay(Context c) {
        SharedPreferences s = sp(c);
        if (!today().equals(s.getString("day", ""))) {
            s.edit().putString("day", today()).putInt("seen", 0).putInt("matched", 0).putInt("taken", 0).apply();
        }
    }

    public static int stat(Context c, String key) {
        rollDay(c);
        return sp(c).getInt(key, 0);
    }

    public static void bump(Context c, String key, int by) {
        rollDay(c);
        SharedPreferences s = sp(c);
        s.edit().putInt(key, s.getInt(key, 0) + by).apply();
        emit(EV_STATS, key);
    }

    // ---------- ride history ----------
    public static final class Ride {
        public long time;
        public String area;
        public int fare;
        public String summary;
        public boolean taken;
    }

    public static void addRide(Context c, String area, int fare, String summary, boolean taken) {
        try {
            JSONArray arr = new JSONArray(sp(c).getString("history", "[]"));
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis());
            o.put("a", area);
            o.put("f", fare);
            o.put("s", summary);
            o.put("k", taken);
            JSONArray out = new JSONArray();
            out.put(o);
            for (int i = 0; i < arr.length() && i < 59; i++) out.put(arr.get(i));
            sp(c).edit().putString("history", out.toString()).apply();
        } catch (Exception ignored) {}
        emit(EV_STATS, "history");
    }

    public static List<Ride> history(Context c) {
        List<Ride> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString("history", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Ride r = new Ride();
                r.time = o.optLong("t");
                r.area = o.optString("a");
                r.fare = o.optInt("f", -1);
                r.summary = o.optString("s");
                r.taken = o.optBoolean("k");
                out.add(r);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static void clearHistory(Context c) {
        sp(c).edit().putString("history", "[]").apply();
        emit(EV_STATS, "history");
    }

    private Store() {}
}
