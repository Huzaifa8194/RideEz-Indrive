package com.rideez.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.graphics.Rect;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The engine. A small state machine over the InDrive driver screens:
 *
 *   WATCH ──match + tap card──▶ AWAIT_SHEET ──Accept pressed──▶ stop / COOLDOWN ──▶ WATCH
 *                                   │ timeout (optionally Back)
 *                                   ▼
 *                                 WATCH
 *
 * While paused it still reads the list (never taps) so the overlay shows what it would do.
 */
public class RideWatcherService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static volatile RideWatcherService instance;
    public static final String DUMP_FILE = "last_dump.txt";

    public static boolean isRunning() { return instance != null; }

    /** One matched ride, for the overlay, the notification and the sign flip in the app. */
    public static final class MatchInfo {
        public final String area, pickup, destination, meta, summary;
        public final int fare;

        MatchInfo(String area, RideMatcher.Parsed p, String summary) {
            this.area = area; this.fare = p.fare; this.summary = summary;
            this.pickup = p.pickup; this.destination = p.dropoff; this.meta = p.meta;
        }
    }

    public static boolean requestDump(long delayMs) {
        RideWatcherService s = instance;
        if (s == null) return false;
        s.handler.postDelayed(s::dumpNow, delayMs);
        return true;
    }

    // ---------- state ----------
    private enum Stage { WATCH, AWAIT_SHEET, COOLDOWN }

    private static final long SHEET_WINDOW_MS = 7000;
    private static final long SAME_RIDE_COOLDOWN_MS = 90_000;
    private static final long AFTER_ACCEPT_PAUSE_MS = 20_000;
    private static final long AFTER_OPEN_PAUSE_MS = 15_000;
    private static final long HEARTBEAT_MS = 600;
    private static final long PREVIEW_SCAN_MS = 700;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Long> tapped = new HashMap<>();
    private final Map<String, Long> seen = new HashMap<>();
    private final Map<String, Long> skippedLogged = new HashMap<>();

    private Stage stage = Stage.WATCH;
    private long deadline = 0;
    private MatchInfo pending;
    private String pendingKeyword, pendingCardHead;

    private long lastScan = 0;
    private boolean scanPosted = false;
    private boolean hudShowing = false;
    private ToneGenerator tone, loudTone;
    private OverlayHud hud;

    private final Runnable scanRunnable = () -> {
        scanPosted = false;
        lastScan = SystemClock.uptimeMillis();
        try { scan(); } catch (Throwable t) { Store.log("scan error: " + t); }
    };

    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            try { refreshOverlay(); } catch (Throwable ignored) {}
            if (Prefs.enabled(RideWatcherService.this) || hudShowing) requestScan();
            handler.postDelayed(this, HEARTBEAT_MS);
        }
    };

    // ---------- lifecycle ----------

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        try { tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90); } catch (Throwable ignored) {}
        try { loudTone = new ToneGenerator(AudioManager.STREAM_ALARM, 100); } catch (Throwable ignored) {}
        hud = new OverlayHud(this);
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(this);
        Store.log("Service connected. Watching " + (Prefs.enabled(this) ? "ON" : "OFF"));
        Store.emit(Store.EV_STATE, null);
        Notifier.status(this, true);
        ToggleTileService.refresh(this);
        handler.post(heartbeat);
    }

    @Override
    public void onDestroy() {
        instance = null;
        handler.removeCallbacksAndMessages(null);
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(this);
        if (hud != null) hud.detach();
        if (tone != null) tone.release();
        if (loudTone != null) loudTone.release();
        Notifier.status(this, false);
        Store.emit(Store.EV_STATE, null);
        super.onDestroy();
    }

    @Override public void onInterrupt() {}

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
        if (key == null) return;
        if (Prefs.K_ENABLED.equals(key)) {
            stage = Stage.WATCH;
            sweep = Sweep.IDLE;
            needTop = true;
            nextSweepAt = 0;
            Notifier.status(this, true);
            ToggleTileService.refresh(this);
            if (hud != null) {
                boolean on = Prefs.enabled(this);
                hud.setPhase(on ? OverlayHud.Phase.WATCHING : OverlayHud.Phase.PAUSED);
                if (on) hud.setAction("Started. Looking at the list…", false);
            }
            refreshOverlay();
            return;
        }
        if (Prefs.K_KEYWORDS.equals(key)) {
            Notifier.status(this, true);
            tapped.clear();
        }
        if (hud != null) hud.refreshRules();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        if (!isTarget(event.getPackageName())) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) refreshOverlay();
        if (Prefs.enabled(this) || hudShowing) requestScan();
    }

    private void requestScan() {
        if (scanPosted) return;
        scanPosted = true;
        long interval = Prefs.enabled(this) ? Prefs.scanMs(this) : PREVIEW_SCAN_MS;
        long wait = Math.max(0, interval - (SystemClock.uptimeMillis() - lastScan));
        handler.postDelayed(scanRunnable, wait);
    }

    // ---------- targets ----------

    private boolean isTarget(CharSequence pkg) {
        if (pkg == null) return false;
        String p = pkg.toString();
        if (p.equals(getPackageName())) return TestDriveActivity.active;
        return Prefs.packages(this).contains(p);
    }

    private List<AccessibilityNodeInfo> targetRoots() {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null && isTarget(r.getPackageName())) out.add(r);
            }
        } catch (Throwable ignored) {}
        if (out.isEmpty()) {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null && isTarget(r.getPackageName())) out.add(r);
        }
        return out;
    }

    /** InDrive's app window if it is on screen at all: full screen, split screen or a floating window. */
    private AccessibilityWindowInfo targetWindow() {
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null && isTarget(r.getPackageName())) return w;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static volatile boolean targetVisible = false;
    private static volatile boolean targetSplit = false;
    private Boolean lastVisible = null;
    private final Rect targetBounds = new Rect();

    /** For the app and the notification: is InDrive on screen (so it can be watched)? */
    public static boolean inDriveVisible() { return targetVisible; }
    public static boolean inDriveSplit() { return targetSplit; }

    private void refreshOverlay() {
        if (hud == null) return;
        AccessibilityWindowInfo tw = targetWindow();
        boolean visible = tw != null;
        boolean split = false;
        if (visible) {
            tw.getBoundsInScreen(targetBounds);
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            // Smaller than the screen = split screen or a floating window, sharing with another app.
            split = targetBounds.height() < dm.heightPixels * 0.8f || targetBounds.width() < dm.widthPixels * 0.9f;
        }
        targetVisible = visible;
        targetSplit = split;
        if (lastVisible == null || lastVisible != visible) {
            lastVisible = visible;
            Notifier.status(this, true);
            Store.emit(Store.EV_STATE, null);
            if (!visible && Prefs.enabled(this)) {
                Store.log("InDrive isn't on screen, so Ride Ez can't read it. Use split screen to keep watching.");
            }
        }
        boolean wantPanel = Prefs.bool(this, Prefs.K_OVERLAY);
        boolean wantAwake = Prefs.bool(this, Prefs.K_KEEP_AWAKE);
        boolean show = (wantPanel || wantAwake) && visible;
        hudShowing = show && wantPanel;
        hud.update(show, wantPanel, wantAwake, Prefs.enabled(this), split, targetBounds);
    }

    /**
     * Open InDrive and dock it in split screen, so another app (Instagram, YouTube…) can use
     * the other half while Ride Ez keeps watching InDrive's half.
     */
    public static boolean splitWithInDrive(Context c) {
        RideWatcherService s = instance;
        Context ctx = s != null ? s : c;
        Intent launch = null;
        for (String p : Prefs.packages(ctx)) {
            launch = ctx.getPackageManager().getLaunchIntentForPackage(p);
            if (launch != null) break;
        }
        if (launch == null) return false;
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(launch);
        if (s != null) {
            s.handler.postDelayed(() -> {
                boolean ok = s.performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN);
                Store.log(ok ? "Split screen: InDrive docked. Pick the other app for the second half."
                        : "This phone didn't allow automatic split screen. Open Recents, tap InDrive's icon, then Split screen.");
            }, 1300);
        }
        return true;
    }

    // ---------- core ----------

    private void scan() {
        boolean acting = Prefs.enabled(this);
        if (!acting && !hudShowing) return;
        long now = SystemClock.uptimeMillis();
        List<AccessibilityNodeInfo> roots = targetRoots();
        if (roots.isEmpty()) return;

        if (acting) {
            switch (stage) {
                case AWAIT_SHEET:
                    for (AccessibilityNodeInfo r : roots) if (tryAccept(r)) return;
                    long left = Math.max(0, (deadline - now + 999) / 1000);
                    if (hud != null) hud.setAction("Looking for the Accept button… " + left + " s", true);
                    if (now > deadline) {
                        Store.log("No Accept button within " + SHEET_WINDOW_MS / 1000 + " s.");
                        if (pending != null) Notifier.ride(this, Notifier.STAGE_NO_ACCEPT, pending, true);
                        if (hud != null) {
                            hud.setPhase(OverlayHud.Phase.WATCHING);
                            hud.setAction("No Accept button showed up. Back to watching.", false);
                        }
                        maybeGoBack(roots);
                        stage = Stage.WATCH;
                    }
                    return;
                case COOLDOWN:
                    if (now < deadline) {
                        scanList(roots, now, false); // keep the overlay live, don't act
                        return;
                    }
                    stage = Stage.WATCH;
                    if (hud != null) hud.setPhase(OverlayHud.Phase.WATCHING);
                    // fall through
                case WATCH:
                    scanList(roots, now, true);
            }
        } else {
            scanList(roots, now, false);
        }
    }

    private RideMatcher.Rules rules() {
        RideMatcher.Rules r = new RideMatcher.Rules();
        r.keywords = Prefs.keywords(this);
        r.exclude = Prefs.exclude(this);
        r.mode = Prefs.matchMode(this);
        r.minFare = Prefs.minFare(this);
        return r;
    }

    private int verdictOf(RideMatcher.Result res, String id) {
        if (res == null) return OverlayHud.V_NO;
        switch (res.verdict) {
            case MATCH: return tapped.containsKey(id) ? OverlayHud.V_SEEN : OverlayHud.V_MATCH;
            case EXCLUDED: return OverlayHud.V_SKIP;
            case FARE_TOO_LOW: return OverlayHud.V_LOW;
            default: return OverlayHud.V_NO;
        }
    }

    private OverlayHud.Row rowOf(RideMatcher.Result res, int verdict) {
        String reason = verdict == OverlayHud.V_SEEN ? "already opened" : res.reason;
        return new OverlayHud.Row(verdict, res.card.fare, res.card.pickup, res.card.dropoff, res.where, reason);
    }

    /** The root whose screen shows an Accept button (the "Ride request" sheet), or null. */
    private AccessibilityNodeInfo sheetRoot(List<AccessibilityNodeInfo> roots) {
        List<String> accepts = Prefs.acceptTexts(this);
        for (AccessibilityNodeInfo r : roots) {
            List<AccessibilityNodeInfo> nodes = new ArrayList<>();
            collectTextNodes(r, nodes, 0);
            for (AccessibilityNodeInfo n : nodes) {
                String t = Prefs.norm(nodeText(n));
                for (String a : accepts) if (!a.isEmpty() && t.startsWith(a)) return r;
            }
        }
        return null;
    }

    private void scanList(List<AccessibilityNodeInfo> roots, long now, boolean act) {
        RideMatcher.Rules rules = rules();
        boolean haveRules = !rules.keywords.isEmpty();
        prune(tapped, now, SAME_RIDE_COOLDOWN_MS);
        prune(seen, now, 10 * 60_000);
        prune(skippedLogged, now, SAME_RIDE_COOLDOWN_MS);

        // A ride screen is open (opened by us earlier, or by hand): show it, never tap the list behind it.
        AccessibilityNodeInfo sheet = sheetRoot(roots);
        if (sheet != null) {
            needTop = true;
            sweep = Sweep.IDLE;
            if (hud != null && haveRules) {
                List<String> lines = allLines(sheet);
                RideMatcher.Result res = RideMatcher.evaluate(lines, rules);
                hud.showSheet(rowOf(res, verdictOf(res, RideMatcher.identity(lines))));
                if (stage == Stage.WATCH) {
                    hud.setAction(res.isMatch()
                            ? "This ride matches. Accept it yourself, or close it."
                            : "Not a ride for you. Tap Close in InDrive.", res.isMatch());
                }
            }
            return;
        }

        // Group into cards. InDrive cards always show a fare; the avatar column, tags and
        // comments are separate nodes and are ignored once we know fares are readable.
        List<List<String>> rideLines = new ArrayList<>();
        List<AccessibilityNodeInfo> rideNodes = new ArrayList<>();
        List<List<String>> fallbackLines = new ArrayList<>();
        List<AccessibilityNodeInfo> fallbackNodes = new ArrayList<>();
        for (AccessibilityNodeInfo root : roots) {
            for (Map.Entry<AccessibilityNodeInfo, List<String>> card : cards(root).entrySet()) {
                List<String> lines = card.getValue();
                if (RideMatcher.extractFare(lines) >= 0) { rideLines.add(lines); rideNodes.add(card.getKey()); }
                else if (lines.size() >= 3) { fallbackLines.add(lines); fallbackNodes.add(card.getKey()); }
            }
        }
        if (rideLines.isEmpty()) { rideLines = fallbackLines; rideNodes = fallbackNodes; }

        // Evaluate what's on screen now. Rows are keyed by ride identity so pages don't double-count.
        LinkedHashMap<String, OverlayHud.Row> screenRows = new LinkedHashMap<>();
        AccessibilityNodeInfo targetCard = null;
        List<String> targetLines = null;
        RideMatcher.Result targetRes = null;
        String targetId = null;

        for (int i = 0; i < rideLines.size(); i++) {
            List<String> lines = rideLines.get(i);
            String id = RideMatcher.identity(lines);
            if (!seen.containsKey(id)) {
                seen.put(id, now);
                Store.bump(this, "seen", 1);
            }
            if (!haveRules) continue;
            RideMatcher.Result res = RideMatcher.evaluate(lines, rules);
            int verdict = verdictOf(res, id);
            if (act && res.verdict == RideMatcher.Verdict.FARE_TOO_LOW && !skippedLogged.containsKey(id)) {
                skippedLogged.put(id, now);
                Store.log("Skipped " + Prefs.titleCase(res.keyword) + ": PKR " + res.card.fare + " is under PKR " + rules.minFare);
            }
            screenRows.put(id, rowOf(res, verdict));
            if (targetCard == null && res.isMatch() && !tapped.containsKey(id)) {
                targetCard = rideNodes.get(i); targetLines = lines; targetRes = res; targetId = id;
            }
        }

        // Reading deeper than one screen: scroll the list down page by page, then back to the top.
        int depth = Prefs.depth(this);
        boolean sweeping = act && depth > 0 && stage == Stage.WATCH && haveRules;
        if (sweeping) {
            sweepRows.putAll(screenRows);
            if (sweep == Sweep.IDLE) lastSweepRows.putAll(screenRows); // keep the top fresh between sweeps
        }

        if (hud != null) {
            LinkedHashMap<String, OverlayHud.Row> display = new LinkedHashMap<>(screenRows);
            String label;
            if (sweeping) {
                LinkedHashMap<String, OverlayHud.Row> src = sweep == Sweep.IDLE ? lastSweepRows : sweepRows;
                for (Map.Entry<String, OverlayHud.Row> e : src.entrySet()) {
                    if (display.size() >= depth) break;
                    if (!display.containsKey(e.getKey())) display.put(e.getKey(), e.getValue());
                }
                if (sweep == Sweep.DOWN) label = "Scrolling down · read " + Math.min(sweepRows.size(), depth) + " of " + depth;
                else if (sweep == Sweep.UP) label = "Back to the top · read " + Math.min(sweepRows.size(), depth) + " rides";
                else label = "Top " + display.size() + " rides read · watching the top";
            } else {
                label = rideLines.size() + (rideLines.size() == 1 ? " ride" : " rides") + " on screen";
            }
            List<OverlayHud.Row> rows = new ArrayList<>(), others = new ArrayList<>();
            int matches = 0;
            for (OverlayHud.Row r : display.values()) {
                if (r.verdict == OverlayHud.V_MATCH || r.verdict == OverlayHud.V_SEEN) { rows.add(r); matches++; }
                else others.add(r);
            }
            rows.addAll(others);
            hud.showList(display.size(), rows, label);
            if (!act && !Prefs.enabled(this)) {
                hud.setAction(matches == 0 ? "Paused. Nothing matches right now."
                        : "Paused. Tap START and it will open the MATCH ride.", matches > 0);
            } else if (act && targetCard == null && stage == Stage.WATCH) {
                hud.setAction(rideLines.isEmpty() ? "Open the Ride requests list in InDrive."
                        : display.size() + " read, none match yet. Waiting…", false);
            }
        }

        if (act && targetCard != null) {
            tapped.put(targetId, now);
            needTop = true;            // after the ride screen closes, start again from the top
            sweep = Sweep.IDLE;
            onMatch(targetCard, targetLines, targetRes, now);
            return;
        }
        if (sweeping) sweepStep(roots, now, depth, screenRows);
    }

    // ---------- scroll sweep ----------

    private enum Sweep { IDLE, DOWN, UP }

    private static final long SETTLE_MS = 450, SWEEP_PAUSE_MS = 2500;
    private static final int MAX_PAGES = 10;

    private Sweep sweep = Sweep.IDLE;
    private boolean needTop = false;
    private int sweepPages = 0, upSteps = 0, upLimit = 0, sizeBeforeScroll = 0;
    private long settleAt = 0, nextSweepAt = 0;
    private final LinkedHashMap<String, OverlayHud.Row> sweepRows = new LinkedHashMap<>();
    private final LinkedHashMap<String, OverlayHud.Row> lastSweepRows = new LinkedHashMap<>();

    /**
     * One step of the sweep, run after each scan while watching:
     * IDLE (pause at the top) → DOWN one page per step until `depth` rides are read or the list
     * ends → UP until it can't go further → IDLE. Matches anywhere are tapped by scanList first.
     */
    private void sweepStep(List<AccessibilityNodeInfo> roots, long now, int depth,
                           Map<String, OverlayHud.Row> screenRows) {
        if (now < settleAt) return;
        if (sweep == Sweep.IDLE) {
            if (needTop) {
                sweep = Sweep.UP; upSteps = 0; upLimit = MAX_PAGES + 2;
            } else {
                if (now < nextSweepAt) return;
                sweep = Sweep.DOWN;
                sweepPages = 0;
                sweepRows.clear();
                sweepRows.putAll(screenRows); // this scan's screen is page one
            }
        }
        if (sweep == Sweep.DOWN) {
            boolean noNew = sweepPages > 0 && sweepRows.size() <= sizeBeforeScroll;
            if (sweepRows.size() >= depth || sweepPages >= MAX_PAGES || noNew) {
                sweep = Sweep.UP; upSteps = 0; upLimit = sweepPages + 2;
            } else {
                sizeBeforeScroll = sweepRows.size();
                if (scrollList(roots, true)) {
                    sweepPages++;
                    settleAt = now + SETTLE_MS;
                    return;
                }
                sweep = Sweep.UP; upSteps = 0; upLimit = sweepPages + 2; // end of the list
            }
        }
        // UP: one page per step until the list can't go further up
        if (upSteps < upLimit && scrollList(roots, false)) {
            upSteps++;
            settleAt = now + SETTLE_MS / 2;
            return;
        }
        if (!sweepRows.isEmpty()) {
            lastSweepRows.clear();
            lastSweepRows.putAll(sweepRows);
        }
        sweep = Sweep.IDLE;
        needTop = false;
        nextSweepAt = now + SWEEP_PAUSE_MS;
    }

    /** The ride list: the tallest vertically scrollable node. */
    private AccessibilityNodeInfo listNode(List<AccessibilityNodeInfo> roots) {
        AccessibilityNodeInfo[] best = {null};
        int[] bestH = {0};
        for (AccessibilityNodeInfo r : roots) findScrollable(r, best, bestH, 0);
        return best[0];
    }

    private void findScrollable(AccessibilityNodeInfo n, AccessibilityNodeInfo[] best, int[] bestH, int depth) {
        if (n == null || depth > 40) return;
        if (n.isScrollable() && n.isVisibleToUser()) {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            if (b.height() > bestH[0] && b.height() > b.width() * 0.5f) { best[0] = n; bestH[0] = b.height(); }
        }
        for (int i = 0; i < n.getChildCount(); i++) findScrollable(n.getChild(i), best, bestH, depth + 1);
    }

    private static boolean hasAction(AccessibilityNodeInfo n, AccessibilityNodeInfo.AccessibilityAction a) {
        List<AccessibilityNodeInfo.AccessibilityAction> list = n.getActionList();
        return list != null && list.contains(a);
    }

    /** Scroll the ride list one page. Returns false when it can't go further that way. */
    private boolean scrollList(List<AccessibilityNodeInfo> roots, boolean down) {
        AccessibilityNodeInfo list = listNode(roots);
        if (list != null) {
            AccessibilityNodeInfo.AccessibilityAction a = down
                    ? AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD;
            if (!hasAction(list, a)) return false;
            return list.performAction(a.getId());
        }
        // No scrollable node exposed: swipe instead (slow, so it doesn't fling).
        // Swipe inside InDrive's own window (it may only be half the screen).
        Rect b = new Rect();
        roots.get(0).getBoundsInScreen(b);
        if (b.isEmpty()) b.set(0, 0, getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
        Path path = new Path();
        path.moveTo(b.exactCenterX(), b.top + b.height() * (down ? 0.75f : 0.35f));
        path.lineTo(b.exactCenterX(), b.top + b.height() * (down ? 0.35f : 0.75f));
        if (hud != null) hud.passThrough(900);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 60, 450)).build();
        return dispatchGesture(g, null, null);
    }

    private static String route(RideMatcher.Parsed p) {
        String a = RideMatcher.shortPlace(p.pickup), b = RideMatcher.shortPlace(p.dropoff);
        if (a == null && b == null) return "";
        return (a == null ? "?" : a) + " → " + (b == null ? "?" : b);
    }

    private void onMatch(AccessibilityNodeInfo card, List<String> lines, RideMatcher.Result res, long now) {
        String area = Prefs.titleCase(res.keyword);
        String summary = route(res.card);
        if (summary.isEmpty()) summary = shorten(join(lines), 160);
        MatchInfo info = new MatchInfo(area, res.card, summary);
        String fareTxt = res.card.fare >= 0 ? "PKR " + OverlayHud.money(res.card.fare) : "fare not shown";
        Store.bump(this, "matched", 1);
        Store.log("MATCH " + area + " · " + fareTxt + " · " + summary);
        Store.emit(Store.EV_MATCH, info);

        boolean open = Prefs.bool(this, Prefs.K_OPEN);
        boolean autoAccept = Prefs.bool(this, Prefs.K_AUTO_ACCEPT);
        if (hud != null) hud.flash(false);

        if (!open) {
            Store.addRide(this, area, res.card.fare, summary, false);
            notifyRide(Notifier.STAGE_MATCH_ONLY, info, false);
            if (hud != null) hud.setAction("Match: " + area + " · " + fareTxt + ". Opening is off.", true);
            return;
        }
        if (hud != null) {
            hud.setPhase(OverlayHud.Phase.OPENING);
            hud.setAction("Tapping ride to " + (info.destination != null ? info.destination : area) + " · " + fareTxt, true);
        }
        boolean ok = click(card);
        Store.log(ok ? "Opened the ride." : "Could not tap the ride card.");
        if (!ok) {
            if (hud != null) { hud.setPhase(OverlayHud.Phase.WATCHING); hud.setAction("Couldn't tap that ride. Still watching.", false); }
            return;
        }
        notifyRide(Notifier.STAGE_OPENED, info, autoAccept);

        pending = info;
        pendingKeyword = res.keyword;
        pendingCardHead = lines.isEmpty() ? "" : Prefs.norm(lines.get(0));
        if (autoAccept) {
            stage = Stage.AWAIT_SHEET;
            deadline = now + SHEET_WINDOW_MS;
            if (hud != null) hud.setPhase(OverlayHud.Phase.WAITING_ACCEPT);
            requestScan();
        } else {
            Store.addRide(this, area, res.card.fare, summary, false);
            stage = Stage.COOLDOWN;
            deadline = now + AFTER_OPEN_PAUSE_MS;
            if (hud != null) hud.setAction("Opened " + area + " · " + fareTxt + ". Accept it yourself.", true);
        }
    }

    private boolean tryAccept(AccessibilityNodeInfo root) {
        List<String> accepts = Prefs.acceptTexts(this);
        List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        collectTextNodes(root, nodes, 0);
        for (AccessibilityNodeInfo n : nodes) {
            String t = Prefs.norm(nodeText(n));
            boolean m = false;
            for (String a : accepts) if (!a.isEmpty() && t.startsWith(a)) { m = true; break; }
            if (!m || !n.isEnabled()) continue;

            if (Prefs.bool(this, Prefs.K_VERIFY) && pendingKeyword != null) {
                // Re-check the ride screen with the same rules (same pickup / drop-off mode).
                RideMatcher.Rules rules = rules();
                rules.minFare = 0; // the fare can be raised on this screen; it was checked on the card
                RideMatcher.Result check = RideMatcher.evaluate(allLines(root), rules);
                if (!check.isMatch()) {
                    Store.log("Ride screen doesn't match (" + check.reason + "). Not pressing Accept.");
                    if (hud != null) {
                        hud.setPhase(OverlayHud.Phase.WATCHING);
                        hud.setAction("Wrong ride opened (" + check.reason + "). Didn't accept.", false);
                    }
                    maybeGoBack(Collections.singletonList(root));
                    stage = Stage.WATCH;
                    return true;
                }
            }

            AccessibilityNodeInfo btn = n.isClickable() ? n : clickableAncestor(n);
            boolean ok = click(btn != null ? btn : n);
            Store.log((ok ? "Pressed \"" : "Press failed: \"") + shorten(nodeText(n).toString(), 50) + "\"");
            if (!ok) return false;
            onTaken();
            return true;
        }
        return false;
    }

    private void onTaken() {
        MatchInfo info = pending;
        String area = info == null ? "" : info.area;
        int fare = info == null ? -1 : info.fare;
        Store.bump(this, "taken", 1);
        Store.addRide(this, area, fare, info == null ? "" : info.summary, true);
        if (info != null) notifyRide(Notifier.STAGE_SENT, info, true);
        if (hud != null) {
            hud.flash(true);
            hud.setPhase(OverlayHud.Phase.SENT);
            hud.setAction("Offer sent: " + area + (fare >= 0 ? " · PKR " + fare : "") + ". Waiting for the passenger.", true);
        }
        if (Prefs.bool(this, Prefs.K_STOP_AFTER_ACCEPT)) {
            Prefs.setEnabled(this, false); // listener switches the overlay to PAUSED
            Store.log("Accepted one ride, so watching is now OFF.");
            Store.emit(Store.EV_STATE, null);
            if (hud != null) hud.setAction("Offer sent: " + area + (fare >= 0 ? " · PKR " + fare : "") + ". Stopped after one ride.", true);
            stage = Stage.WATCH;
        } else {
            stage = Stage.COOLDOWN;
            deadline = SystemClock.uptimeMillis() + AFTER_ACCEPT_PAUSE_MS;
        }
    }

    /** Back out of a ride screen that no longer has an Accept button (ride gone / wrong ride). */
    private void maybeGoBack(List<AccessibilityNodeInfo> roots) {
        if (!Prefs.bool(this, Prefs.K_BACK_ON_VANISH)) return;
        if (pendingCardHead != null && !pendingCardHead.isEmpty()) {
            for (AccessibilityNodeInfo r : roots) {
                if (Prefs.norm(join(allLines(r))).contains(pendingCardHead)) return; // still on the list
            }
        }
        performGlobalAction(GLOBAL_ACTION_BACK);
        Store.log("Pressed Back to return to the list.");
    }

    // ---------- alerts ----------

    /** Notification carries the sound; beep directly only when notifications can't. */
    private void notifyRide(int stage, MatchInfo info, boolean autoAccept) {
        if (!Prefs.bool(this, Prefs.K_ALERT)) return;
        boolean viaNotification = Notifier.canAlert(this);
        Notifier.ride(this, stage, info, autoAccept);
        boolean strong = stage == Notifier.STAGE_SENT;
        if (!viaNotification) beep(strong);
        if (Prefs.bool(this, Prefs.K_LOUD)) {
            try { if (loudTone != null) loudTone.startTone(strong ? ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD : ToneGenerator.TONE_PROP_BEEP2, strong ? 600 : 300); }
            catch (Throwable ignored) {}
        }
    }

    private void beep(boolean strong) {
        try {
            if (tone != null) tone.startTone(strong ? ToneGenerator.TONE_PROP_ACK : ToneGenerator.TONE_PROP_BEEP, strong ? 400 : 200);
        } catch (Throwable ignored) {}
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(strong
                        ? VibrationEffect.createWaveform(new long[]{0, 120, 80, 260}, -1)
                        : VibrationEffect.createOneShot(150, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(strong ? 400 : 150);
            }
        } catch (Throwable ignored) {}
    }

    // ---------- tree helpers ----------

    /** Groups visible text into ride cards (nearest clickable ancestor), in screen order. */
    private LinkedHashMap<AccessibilityNodeInfo, List<String>> cards(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> texts = new ArrayList<>();
        collectTextNodes(root, texts, 0);
        LinkedHashMap<AccessibilityNodeInfo, List<String>> out = new LinkedHashMap<>();
        for (AccessibilityNodeInfo n : texts) {
            AccessibilityNodeInfo card = clickableAncestor(n);
            boolean loose = card == null;
            if (loose) card = n;
            if (out.containsKey(card)) continue;
            out.put(card, loose ? singleLine(n) : allLines(card));
        }
        return out;
    }

    private static List<String> singleLine(AccessibilityNodeInfo n) {
        List<String> l = new ArrayList<>();
        l.add(nodeText(n).toString());
        return l;
    }

    private static CharSequence nodeText(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        if (t == null || t.length() == 0) t = n.getContentDescription();
        return t == null ? "" : t;
    }

    private static void collectTextNodes(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 60) return;
        if (nodeText(n).length() > 0 && n.isVisibleToUser()) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collectTextNodes(n.getChild(i), out, depth + 1);
    }

    private static List<String> allLines(AccessibilityNodeInfo n) {
        List<String> out = new ArrayList<>();
        appendLines(n, out, 0);
        return out;
    }

    private static void appendLines(AccessibilityNodeInfo n, List<String> out, int depth) {
        if (n == null || depth > 40) return;
        CharSequence t = nodeText(n);
        if (t.length() > 0 && n.isVisibleToUser()) out.add(t.toString());
        for (int i = 0; i < n.getChildCount(); i++) appendLines(n.getChild(i), out, depth + 1);
    }

    /** Nearest clickable ancestor that is card-sized (not a full-screen container). */
    private AccessibilityNodeInfo clickableAncestor(AccessibilityNodeInfo n) {
        Rect b = new Rect();
        int screenH = getResources().getDisplayMetrics().heightPixels;
        AccessibilityNodeInfo p = n;
        for (int hops = 0; p != null && hops < 12; hops++) {
            if (p.isClickable()) {
                p.getBoundsInScreen(b);
                return b.height() < screenH * 0.7f ? p : null;
            }
            p = p.getParent();
        }
        return null;
    }

    private boolean click(AccessibilityNodeInfo n) {
        if (n == null) return false;
        if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        if (b.isEmpty()) return false;
        if (hud != null) hud.passThrough(500); // the overlay must not swallow our own tap
        Path path = new Path();
        path.moveTo(b.exactCenterX(), b.exactCenterY());
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 40, 60)).build();
        return dispatchGesture(g, null, null);
    }

    // ---------- small utils ----------

    private static String signature(List<String> lines) {
        String s = Prefs.norm(join(lines));
        return s.length() > 240 ? s.substring(0, 240) : s;
    }

    private static String join(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(l.replace('\n', ' ').trim());
        }
        return sb.toString();
    }

    private static void prune(Map<String, Long> m, long now, long age) {
        Iterator<Map.Entry<String, Long>> it = m.entrySet().iterator();
        while (it.hasNext()) if (now - it.next().getValue() > age) it.remove();
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    // ---------- screen dump (for tuning) ----------

    private void dumpNow() {
        StringBuilder sb = new StringBuilder();
        sb.append("Ride Ez screen dump ").append(new Date()).append('\n');
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
                AccessibilityNodeInfo r = w.getRoot();
                sb.append("\n=== window type=").append(w.getType())
                        .append(" pkg=").append(r == null ? "?" : r.getPackageName()).append(" ===\n");
                dumpNode(r, sb, 0);
            }
        } catch (Throwable t) {
            sb.append("error: ").append(t).append('\n');
        }
        try (FileOutputStream fos = new FileOutputStream(new File(getFilesDir(), DUMP_FILE))) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            Store.log("Screen dump saved (" + sb.length() + " chars). Share it from the Log tab.");
        } catch (Throwable t) {
            Store.log("Dump save failed: " + t);
        }
        beep(false);
    }

    private static void dumpNode(AccessibilityNodeInfo n, StringBuilder sb, int depth) {
        if (n == null || depth > 60) return;
        for (int i = 0; i < depth; i++) sb.append("  ");
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        CharSequence cls = n.getClassName();
        sb.append(cls == null ? "?" : cls.toString().replace("android.widget.", "").replace("android.view.", ""));
        if (n.getViewIdResourceName() != null) sb.append(" id=").append(n.getViewIdResourceName());
        if (n.getText() != null) sb.append(" text=\"").append(n.getText()).append('"');
        if (n.getContentDescription() != null) sb.append(" desc=\"").append(n.getContentDescription()).append('"');
        if (n.isClickable()) sb.append(" [clickable]");
        if (!n.isVisibleToUser()) sb.append(" [hidden]");
        sb.append(' ').append(b.toShortString()).append('\n');
        for (int i = 0; i < n.getChildCount(); i++) dumpNode(n.getChild(i), sb, depth + 1);
    }
}
