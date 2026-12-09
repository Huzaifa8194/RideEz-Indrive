package com.rideez.app;

import android.accessibilityservice.AccessibilityService;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/**
 * Live panel over InDrive (accessibility overlay, no extra permission).
 *
 * On the request list it sits low (new requests arrive at the top) and shows each ride as
 *   MATCH  2,452  Galleria Islamabad → PAF Airbase Nur Khan
 *                 Wah Cantt in drop-off
 * On the "Ride request" sheet it moves up over the map (so Accept stays reachable) and shows
 * that ride's A / B with the matched side highlighted.
 */
final class OverlayHud {

    enum Phase { PAUSED, WATCHING, OPENING, WAITING_ACCEPT, SENT }
    enum Context { LIST, SHEET }

    static final int V_MATCH = 0, V_NO = 1, V_SKIP = 2, V_LOW = 3, V_SEEN = 4;

    static final class Row {
        final int verdict, fare;
        final String pickup, dropoff, where, reason;
        Row(int verdict, int fare, String pickup, String dropoff, String where, String reason) {
            this.verdict = verdict; this.fare = fare; this.pickup = pickup; this.dropoff = dropoff;
            this.where = where; this.reason = reason;
        }
    }

    private static final int MAX_ROWS = 5;

    private final AccessibilityService svc;
    private final WindowManager wm;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout panel, header, body, rowsBox, sheetBox;
    private View dot;
    private TextView phaseLabel, power, fold, lookingFor, modeChip, lookingSub, reading, action;
    private final LinearLayout[] rowViews = new LinearLayout[MAX_ROWS];
    private final TextView[] rowTag = new TextView[MAX_ROWS], rowFare = new TextView[MAX_ROWS],
            rowPlaces = new TextView[MAX_ROWS], rowWhy = new TextView[MAX_ROWS];
    private TextView sheetFare, sheetA, sheetB, sheetTag, sheetWhy;

    private WindowManager.LayoutParams lp;
    private boolean attached, showPanel, expanded;
    private Phase phase = Phase.PAUSED;
    private Context ctx = Context.LIST;
    private long lastScanAt = 0;
    private int lastCount = 0;
    private String lastLabel = null;
    private ValueAnimator flash;
    private boolean split = false, splitUnfolded = false;
    private final android.graphics.Rect bounds = new android.graphics.Rect();

    private final Runnable ageTicker = new Runnable() {
        @Override public void run() {
            renderReading();
            if (attached) handler.postDelayed(this, 1000);
        }
    };

    OverlayHud(AccessibilityService svc) {
        this.svc = svc;
        this.wm = (WindowManager) svc.getSystemService(AccessibilityService.WINDOW_SERVICE);
        this.expanded = Prefs.sp(svc).getBoolean(Prefs.K_HUD_EXPANDED, true);
    }

    // ================================================================== public API

    /** show attaches the window. panelVisible=false keeps a 1px window (keep-awake only). */
    void update(boolean show, boolean panelVisible, boolean keepAwake, boolean watching,
                boolean splitNow, android.graphics.Rect targetBounds) {
        if (!show) { detach(); return; }
        if (!attached) attach();
        if (panel == null) return;
        boolean boundsMoved = !bounds.equals(targetBounds);
        bounds.set(targetBounds);
        if (splitNow != split) {
            // Sharing the screen with another app: fold into a small pill inside InDrive's pane.
            split = splitNow;
            splitUnfolded = false;
            applyExpanded(false);
            placeForContext();
        } else if (split && boundsMoved) {
            placeForContext();
        }
        boolean changed = showPanel != panelVisible;
        showPanel = panelVisible;
        panel.setVisibility(panelVisible ? View.VISIBLE : View.INVISIBLE);
        panel.setKeepScreenOn(keepAwake && watching);
        lp.width = panelVisible ? WindowManager.LayoutParams.WRAP_CONTENT : 1;
        lp.height = panelVisible ? WindowManager.LayoutParams.WRAP_CONTENT : 1;
        if (changed) relayout();
        if (!watching && phase != Phase.PAUSED) setPhase(Phase.PAUSED);
        if (watching && phase == Phase.PAUSED) setPhase(Phase.WATCHING);
    }

    void setPhase(Phase p) {
        phase = p;
        if (panel == null) return;
        String label; int bg, ink;
        switch (p) {
            case WATCHING: label = "WATCHING"; bg = Ui.SIGN; ink = Ui.PAINT; break;
            case OPENING: label = "OPENING RIDE"; bg = Ui.LANE; ink = Ui.TARMAC; break;
            case WAITING_ACCEPT: label = "PRESSING ACCEPT"; bg = Ui.LANE; ink = Ui.TARMAC; break;
            case SENT: label = "OFFER SENT"; bg = Ui.LANE; ink = Ui.TARMAC; break;
            default: label = "PAUSED"; bg = Ui.KERB; ink = Ui.PAINT;
        }
        if (!unfolded()) {
            List<String> a = Prefs.keywordsDisplay(svc);
            if (!a.isEmpty() && (p == Phase.WATCHING || p == Phase.PAUSED)) label += " · " + Prefs.titleCase(a.get(0)).toUpperCase(Locale.ROOT);
        }
        phaseLabel.setText(label);
        phaseLabel.setTextColor(ink);
        if (flash == null || !flash.isRunning()) headerBg().setColor(bg);
        ((GradientDrawable) dot.getBackground()).setColor(p == Phase.PAUSED ? Ui.DUST : (bg == Ui.LANE ? Ui.TARMAC : Ui.LANE));
        power.setText(p == Phase.PAUSED ? "START" : "STOP");
        power.setTextColor(p == Phase.PAUSED ? Ui.TARMAC : ink);
        power.setBackground(p == Phase.PAUSED ? Ui.rounded(Ui.LANE, 9, svc) : Ui.outlined(0, Ui.alpha(ink, 0.55f), 1.5f, 9, svc));
        fold.setTextColor(ink);
        panel.setContentDescription("Ride Ez " + label);
    }

    /** Re-read the rules from prefs (areas, mode, fare, accept). */
    void refreshRules() {
        if (lookingFor == null) return;
        List<String> areas = Prefs.keywordsDisplay(svc);
        if (areas.isEmpty()) {
            lookingFor.setText("No area set. Open Ride Ez → Rules.");
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < areas.size() && i < 3; i++) {
                if (i > 0) sb.append(", ");
                sb.append(Prefs.titleCase(areas.get(i)));
            }
            if (areas.size() > 3) sb.append("  +").append(areas.size() - 3);
            lookingFor.setText(sb);
        }
        int mode = Prefs.matchMode(svc);
        modeChip.setText(modeName(mode).toUpperCase(Locale.ROOT) + "  ⇄");
        modeChip.setContentDescription("Searching " + modeName(mode) + ". Tap to change.");
        int min = Prefs.minFare(svc);
        StringBuilder sub = new StringBuilder(min > 0 ? "PKR " + min + "+" : "any fare");
        List<String> ex = Prefs.splitRaw(Prefs.excludeRaw(svc));
        if (!ex.isEmpty()) sub.append(" · skips ").append(ex.size() == 1 ? ex.get(0) : ex.size() + " places");
        sub.append(Prefs.bool(svc, Prefs.K_OPEN) ? (Prefs.bool(svc, Prefs.K_AUTO_ACCEPT) ? " · auto Accept" : " · opens only") : " · alerts only");
        lookingSub.setText(sub);
        setPhase(phase);
    }

    static String modeName(int mode) {
        switch (mode) {
            case RideMatcher.MODE_PICKUP: return "Pickup";
            case RideMatcher.MODE_DROPOFF: return "Drop-off";
            default: return "Pickup + drop-off";
        }
    }

    /** List context: the rides it can see, with a verdict on each. */
    void showList(int count, List<Row> rows, String label) {
        lastScanAt = SystemClock.uptimeMillis();
        lastCount = count;
        lastLabel = label;
        if (panel == null) return;
        setContext(Context.LIST);
        renderReading();
        pulseDot();
        for (int i = 0; i < MAX_ROWS; i++) {
            if (i >= rows.size()) { rowViews[i].setVisibility(i == 0 ? View.INVISIBLE : View.GONE); continue; }
            Row r = rows.get(i);
            rowViews[i].setVisibility(View.VISIBLE);
            styleTag(rowTag[i], r.verdict);
            rowFare[i].setText(r.fare >= 0 ? money(r.fare) : "?");
            rowPlaces[i].setText(places(r, true));
            rowWhy[i].setText(r.reason);
            rowWhy[i].setTextColor(r.verdict == V_MATCH ? Ui.LANE : Ui.DUST);
            // plain misses stay one line so more rides fit; anything worth explaining gets a reason
            boolean plain = r.reason == null || r.reason.isEmpty() || (r.verdict == V_NO && "not your area".equals(r.reason));
            rowWhy[i].setVisibility(plain ? View.GONE : View.VISIBLE);
        }
        if (rows.isEmpty()) {
            rowViews[0].setVisibility(View.VISIBLE);
            styleTag(rowTag[0], -1);
            rowFare[0].setText("");
            rowPlaces[0].setText(count == 0 ? "No ride requests on screen" : "");
            rowWhy[0].setVisibility(View.GONE);
        }
    }

    /** Sheet context: one ride open with its Accept button. */
    void showSheet(Row r) {
        lastScanAt = SystemClock.uptimeMillis();
        lastCount = 1;
        if (panel == null) return;
        setContext(Context.SHEET);
        renderReading();
        pulseDot();
        sheetFare.setText(r.fare >= 0 ? "PKR " + money(r.fare) : "PKR ?");
        sheetA.setText(line("A", r.pickup, RideMatcher.WHERE_PICKUP.equals(r.where)));
        sheetB.setText(line("B", r.dropoff, RideMatcher.WHERE_DROPOFF.equals(r.where)));
        styleTag(sheetTag, r.verdict);
        sheetWhy.setText(r.reason == null ? "" : r.reason);
        sheetWhy.setTextColor(r.verdict == V_MATCH ? Ui.LANE : Ui.DUST);
    }

    void setAction(String text, boolean highlight) {
        if (action == null) return;
        action.setText(text);
        action.setTextColor(highlight ? Ui.LANE : Ui.DUST);
        action.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** Signature moment: header floods white→lane yellow, the panel pops. */
    void flash(boolean strong) {
        if (panel == null || !showPanel) return;
        final GradientDrawable bg = headerBg();
        if (flash != null) flash.cancel();
        int end = phase == Phase.WATCHING ? Ui.SIGN : phase == Phase.PAUSED ? Ui.KERB : Ui.LANE;
        flash = ValueAnimator.ofObject(new ArgbEvaluator(), 0xFFFFFFFF, Ui.LANE, end);
        flash.setDuration(strong ? 2400 : 1400);
        flash.setInterpolator(Ui.EASE);
        flash.addUpdateListener(a -> bg.setColor((int) a.getAnimatedValue()));
        flash.start();
        if (Ui.motionOn()) {
            panel.setScaleX(1.05f);
            panel.setScaleY(1.05f);
            panel.animate().scaleX(1f).scaleY(1f).setDuration(Ui.T_SIGN).setInterpolator(Ui.EASE).start();
        }
    }

    /** Let our own tap gestures pass through the panel to InDrive underneath. */
    void passThrough(long ms) {
        if (!attached || panel == null) return;
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        relayout();
        handler.postDelayed(() -> {
            if (!attached) return;
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            relayout();
        }, ms);
    }

    void detach() {
        handler.removeCallbacks(ageTicker);
        if (flash != null) flash.cancel();
        if (attached && panel != null) {
            try { wm.removeView(panel); } catch (Exception ignored) {}
        }
        attached = false;
        panel = null;
    }

    // ================================================================== docking

    private void setContext(Context c) {
        boolean ui = rowsBox != null;
        if (ui) {
            rowsBox.setVisibility(c == Context.LIST ? View.VISIBLE : View.GONE);
            sheetBox.setVisibility(c == Context.SHEET ? View.VISIBLE : View.GONE);
        }
        if (c == ctx) return;
        ctx = c;
        placeForContext();
    }

    private boolean unfolded() { return split ? splitUnfolded : expanded; }

    private String posKey(String axis) {
        return "hud_" + (split ? "split" : ctx.name().toLowerCase(Locale.ROOT)) + "_" + axis;
    }

    /** List: low on screen (new requests come in at the top). Sheet: high, over the map. */
    private void placeForContext() {
        if (!attached || panel == null) return;
        android.content.SharedPreferences sp = Prefs.sp(svc);
        if (split) {
            // Positions in split mode are stored relative to InDrive's pane, so they follow it.
            if (sp.contains(posKey("y"))) {
                lp.x = bounds.left + sp.getInt(posKey("x"), 0);
                lp.y = bounds.top + sp.getInt(posKey("y"), 0);
                relayout();
            } else {
                panel.post(() -> {
                    if (!attached || panel == null) return;
                    int w = panel.getWidth() > 0 ? panel.getWidth() : Ui.dp(svc, 200);
                    lp.x = Math.max(bounds.left, bounds.right - w - Ui.dp(svc, 8));
                    lp.y = bounds.top + Ui.dp(svc, 8);
                    relayout();
                });
            }
            return;
        }
        if (sp.contains(posKey("y"))) {
            lp.x = sp.getInt(posKey("x"), Ui.dp(svc, 10));
            lp.y = sp.getInt(posKey("y"), Ui.dp(svc, 80));
            relayout();
            return;
        }
        lp.x = Ui.dp(svc, 10);
        if (ctx == Context.SHEET) {
            lp.y = Ui.dp(svc, 70);
            relayout();
        } else {
            panel.post(() -> {
                if (!attached || panel == null) return;
                int screenH = svc.getResources().getDisplayMetrics().heightPixels;
                int h = panel.getHeight() > 0 ? panel.getHeight() : Ui.dp(svc, 260);
                lp.y = Math.max(Ui.dp(svc, 60), screenH - h - Ui.dp(svc, 120)); // clear of InDrive's tab bar
                relayout();
            });
        }
    }

    // ================================================================== building

    private void attach() {
        try {
            build();
            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = Ui.dp(svc, 10);
            lp.y = Ui.dp(svc, 400);
            wm.addView(panel, lp);
            attached = true;
            applyExpanded(false);
            refreshRules();
            setContext(ctx);
            placeForContext();
            handler.post(ageTicker);
        } catch (Exception e) {
            Store.log("Overlay failed: " + e.getMessage());
            panel = null;
            attached = false;
        }
    }

    private void build() {
        int g = Ui.dp(svc, 12);
        panel = new LinearLayout(svc);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Ui.outlined(Ui.alpha(Ui.TARMAC, 0.96f), Ui.alpha(Ui.PAINT, 0.14f), 1, 16, svc));
        panel.setElevation(Ui.dp(svc, 10));
        panel.setClipToOutline(true);

        // ---- header: state · START/STOP · fold
        header = new LinearLayout(svc);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(g, Ui.dp(svc, 7), Ui.dp(svc, 6), Ui.dp(svc, 7));
        header.setBackground(new GradientDrawable());
        dot = new View(svc);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        dot.setBackground(d);
        int ds = Ui.dp(svc, 9);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ds, ds);
        dlp.rightMargin = Ui.dp(svc, 8);
        header.addView(dot, dlp);
        phaseLabel = Ui.text(svc, "PAUSED", Ui.display(svc), 16, Ui.PAINT);
        phaseLabel.setLetterSpacing(0.04f);
        phaseLabel.setSingleLine(true);
        phaseLabel.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(phaseLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        power = headerButton("STOP");
        power.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            boolean on = !Prefs.enabled(svc);
            Prefs.setEnabled(svc, on);
            Store.log("Watching " + (on ? "ON" : "OFF") + " (overlay)");
            Store.emit(Store.EV_STATE, null);
        });
        header.addView(power);
        fold = headerButton("—");
        fold.setMinWidth(Ui.dp(svc, 40));
        fold.setOnClickListener(v -> toggleFold());
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
        flp.leftMargin = Ui.dp(svc, 2);
        header.addView(fold, flp);
        installDrag(header);
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));

        // ---- body
        body = new LinearLayout(svc);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(g, Ui.dp(svc, 10), g, Ui.dp(svc, 10));

        lookingFor = Ui.text(svc, "", Ui.displaySemi(svc), 18, Ui.PAINT);
        lookingFor.setSingleLine(true);
        lookingFor.setEllipsize(TextUtils.TruncateAt.END);
        body.addView(lookingFor);

        LinearLayout modeRow = new LinearLayout(svc);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        modeChip = Ui.text(svc, "", Ui.display(svc), 12, Ui.TARMAC);
        modeChip.setLetterSpacing(0.05f);
        modeChip.setPadding(Ui.dp(svc, 8), Ui.dp(svc, 5), Ui.dp(svc, 8), Ui.dp(svc, 5));
        modeChip.setBackground(Ui.rounded(Ui.PAINT, 7, svc));
        modeChip.setClickable(true);
        modeChip.setOnClickListener(v -> cycleMode(v));
        modeRow.addView(modeChip);
        lookingSub = Ui.text(svc, "", Ui.body(svc), 12, Ui.DUST);
        lookingSub.setSingleLine(true);
        lookingSub.setEllipsize(TextUtils.TruncateAt.END);
        lookingSub.setPadding(Ui.dp(svc, 8), 0, 0, 0);
        modeRow.addView(lookingSub, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams mrl = new LinearLayout.LayoutParams(-1, -2);
        mrl.topMargin = Ui.dp(svc, 6);
        body.addView(modeRow, mrl);

        View rule = new View(svc);
        rule.setBackgroundColor(Ui.KERB);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, Ui.dp(svc, 1));
        rl.setMargins(0, Ui.dp(svc, 10), 0, Ui.dp(svc, 4));
        body.addView(rule, rl);

        // list rows
        rowsBox = new LinearLayout(svc);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < MAX_ROWS; i++) {
            LinearLayout row = new LinearLayout(svc);
            row.setGravity(Gravity.TOP);
            row.setPadding(0, Ui.dp(svc, 4), 0, Ui.dp(svc, 4));
            TextView tag = tagView();
            TextView fare = Ui.text(svc, "", Ui.display(svc), 16, Ui.PAINT);
            fare.setMinWidth(Ui.dp(svc, 50));
            fare.setPadding(Ui.dp(svc, 8), 0, Ui.dp(svc, 6), 0);
            LinearLayout txt = new LinearLayout(svc);
            txt.setOrientation(LinearLayout.VERTICAL);
            TextView places = Ui.text(svc, "", Ui.bodyMedium(svc), 13, Ui.PAINT);
            places.setSingleLine(true);
            places.setEllipsize(TextUtils.TruncateAt.END);
            TextView why = Ui.text(svc, "", Ui.body(svc), 11, Ui.DUST);
            why.setPadding(0, Ui.dp(svc, 2), 0, 0);
            why.setSingleLine(true);
            txt.addView(places);
            txt.addView(why);
            row.addView(tag);
            row.addView(fare);
            row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1f));
            rowViews[i] = row; rowTag[i] = tag; rowFare[i] = fare; rowPlaces[i] = places; rowWhy[i] = why;
            rowsBox.addView(row);
        }
        body.addView(rowsBox);

        // sheet detail
        sheetBox = new LinearLayout(svc);
        sheetBox.setOrientation(LinearLayout.VERTICAL);
        sheetBox.setVisibility(View.GONE);
        LinearLayout top = new LinearLayout(svc);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView lbl = Ui.text(svc, "Ride open", Ui.bodyMedium(svc), 12, Ui.DUST);
        top.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1f));
        sheetTag = tagView();
        top.addView(sheetTag);
        sheetBox.addView(top);
        sheetFare = Ui.text(svc, "", Ui.display(svc), 26, Ui.PAINT);
        sheetFare.setPadding(0, Ui.dp(svc, 2), 0, Ui.dp(svc, 4));
        sheetBox.addView(sheetFare);
        sheetA = Ui.text(svc, "", Ui.bodyMedium(svc), 13, Ui.PAINT);
        sheetA.setMaxLines(2);
        sheetA.setEllipsize(TextUtils.TruncateAt.END);
        sheetB = Ui.text(svc, "", Ui.bodyMedium(svc), 13, Ui.PAINT);
        sheetB.setMaxLines(2);
        sheetB.setEllipsize(TextUtils.TruncateAt.END);
        sheetB.setPadding(0, Ui.dp(svc, 4), 0, 0);
        sheetBox.addView(sheetA);
        sheetBox.addView(sheetB);
        sheetWhy = Ui.text(svc, "", Ui.bodySemi(svc), 12, Ui.DUST);
        sheetWhy.setPadding(0, Ui.dp(svc, 6), 0, 0);
        sheetBox.addView(sheetWhy);
        body.addView(sheetBox);

        // footer
        reading = Ui.text(svc, "", Ui.body(svc), 11, Ui.DUST);
        reading.setPadding(0, Ui.dp(svc, 6), 0, 0);
        body.addView(reading);
        action = Ui.text(svc, "", Ui.bodySemi(svc), 13, Ui.DUST);
        action.setPadding(0, Ui.dp(svc, 4), 0, 0);
        action.setMaxLines(2);
        action.setEllipsize(TextUtils.TruncateAt.END);
        action.setVisibility(View.GONE);
        body.addView(action);

        panel.addView(body, new LinearLayout.LayoutParams(Ui.dp(svc, 300), -2));
    }

    private TextView tagView() {
        TextView tag = Ui.text(svc, "", Ui.display(svc), 11, Ui.TARMAC);
        tag.setGravity(Gravity.CENTER);
        tag.setMinWidth(Ui.dp(svc, 46));
        tag.setPadding(Ui.dp(svc, 6), Ui.dp(svc, 3), Ui.dp(svc, 6), Ui.dp(svc, 3));
        tag.setLetterSpacing(0.06f);
        return tag;
    }

    private TextView headerButton(String s) {
        TextView b = Ui.text(svc, s, Ui.display(svc), 14, Ui.PAINT);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(Ui.dp(svc, 32));
        b.setPadding(Ui.dp(svc, 11), 0, Ui.dp(svc, 11), 0);
        b.setLetterSpacing(0.05f);
        b.setClickable(true);
        return b;
    }

    // ================================================================== rendering helpers

    private void cycleMode(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        int m = Prefs.matchMode(svc);
        int next = m == RideMatcher.MODE_PICKUP ? RideMatcher.MODE_DROPOFF
                : m == RideMatcher.MODE_DROPOFF ? RideMatcher.MODE_BOTH : RideMatcher.MODE_PICKUP;
        Prefs.setInt(svc, Prefs.K_MATCH_MODE, next);
        Store.log("Now searching " + modeName(next) + " (overlay)");
        if (Ui.motionOn()) {
            v.setScaleX(0.9f); v.setScaleY(0.9f);
            v.animate().scaleX(1).scaleY(1).setDuration(Ui.T_SMALL).setInterpolator(Ui.EASE).start();
        }
    }

    private void toggleFold() {
        if (split) {
            splitUnfolded = !splitUnfolded; // temporary while sharing the screen
        } else {
            expanded = !expanded;
            Prefs.sp(svc).edit().putBoolean(Prefs.K_HUD_EXPANDED, expanded).apply();
        }
        applyExpanded(true);
    }

    /** "Galleria Islamabad → PAF Airbase Nur Khan", matched side bold yellow. */
    private CharSequence places(Row r, boolean shortForm) {
        String a = shortForm ? RideMatcher.shortPlace(r.pickup) : r.pickup;
        String b = shortForm ? RideMatcher.shortPlace(r.dropoff) : r.dropoff;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (a == null && b == null) { sb.append("Couldn't read the addresses"); return sb; }
        appendPlace(sb, a == null ? "?" : a, RideMatcher.WHERE_PICKUP.equals(r.where), r.verdict);
        sb.append("  →  ");
        appendPlace(sb, b == null ? "?" : b, RideMatcher.WHERE_DROPOFF.equals(r.where), r.verdict);
        return sb;
    }

    private void appendPlace(SpannableStringBuilder sb, String s, boolean hit, int verdict) {
        int st = sb.length();
        sb.append(s);
        int col = hit ? (verdict == V_MATCH || verdict == V_SEEN ? Ui.LANE : Ui.PAINT) : Ui.alpha(Ui.PAINT, 0.72f);
        sb.setSpan(new ForegroundColorSpan(col), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (hit) sb.setSpan(new StyleSpan(Typeface.BOLD), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private CharSequence line(String letter, String place, boolean hit) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(letter).append("   ");
        sb.setSpan(new ForegroundColorSpan(Ui.DUST), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int st = sb.length();
        sb.append(place == null ? "?" : place);
        if (hit) {
            sb.setSpan(new ForegroundColorSpan(Ui.LANE), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new StyleSpan(Typeface.BOLD), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    static String money(int v) { return String.format(Locale.US, "%,d", v); }

    private void styleTag(TextView t, int v) {
        String s; int bg, ink;
        switch (v) {
            case V_MATCH: s = "MATCH"; bg = Ui.LANE; ink = Ui.TARMAC; break;
            case V_SKIP: s = "SKIP"; bg = Ui.BRAKE; ink = Ui.PAINT; break;
            case V_LOW: s = "LOW"; bg = Ui.alpha(Ui.BRAKE, 0.35f); ink = Ui.PAINT; break;
            case V_SEEN: s = "DONE"; bg = Ui.alpha(Ui.LANE, 0.25f); ink = Ui.PAINT; break;
            case V_NO: s = "NO"; bg = Ui.KERB; ink = Ui.DUST; break;
            default: s = "—"; bg = Ui.KERB; ink = Ui.DUST;
        }
        t.setText(s);
        t.setTextColor(ink);
        t.setBackground(Ui.rounded(bg, 6, svc));
    }

    private void renderReading() {
        if (reading == null) return;
        if (lastScanAt == 0) { reading.setText("Waiting for InDrive's request list…"); return; }
        long age = SystemClock.uptimeMillis() - lastScanAt;
        String ago = age < 1500 ? "live" : "last read " + (age / 1000) + " s ago";
        String what = ctx == Context.SHEET ? "Reading the ride screen"
                : lastLabel != null ? lastLabel
                : lastCount + (lastCount == 1 ? " ride" : " rides") + " on screen";
        if (ctx == Context.LIST && lastCount > MAX_ROWS) what += " · showing " + MAX_ROWS + ", matches first";
        reading.setText(what + " · " + ago + (phase == Phase.PAUSED ? " · paused, won't tap" : ""));
    }

    private void pulseDot() {
        if (!Ui.motionOn() || dot == null) return;
        dot.setScaleX(1.6f);
        dot.setScaleY(1.6f);
        dot.animate().scaleX(1f).scaleY(1f).setDuration(240).start();
    }

    private GradientDrawable headerBg() { return (GradientDrawable) header.getBackground(); }

    private void applyExpanded(boolean animate) {
        if (panel == null) return;
        boolean open = unfolded();
        body.setVisibility(open ? View.VISIBLE : View.GONE);
        fold.setText(open ? "—" : "+");
        fold.setContentDescription(open ? "Fold the panel" : "Unfold the panel");
        setPhase(phase);
        relayout();
        if (animate && open && Ui.motionOn()) {
            body.setAlpha(0f);
            body.animate().alpha(1f).setDuration(Ui.T_SMALL).start();
        }
    }

    private void relayout() {
        if (!attached || panel == null) return;
        try { wm.updateViewLayout(panel, lp); } catch (Exception ignored) {}
    }

    private void installDrag(View handle) {
        final int slop = ViewConfiguration.get(svc).getScaledTouchSlop();
        final long longPress = ViewConfiguration.getLongPressTimeout();
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY; int startX, startY; long downAt; boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startX = lp.x; startY = lp.y; downAt = e.getEventTime(); dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!dragging && Math.hypot(dx, dy) > slop) dragging = true;
                        if (dragging) { lp.x = startX + (int) dx; lp.y = startY + (int) dy; relayout(); }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (dragging) {
                            // remembered separately for the list, the ride screen and split screen
                            int sx = split ? lp.x - bounds.left : lp.x, sy = split ? lp.y - bounds.top : lp.y;
                            Prefs.sp(svc).edit().putInt(posKey("x"), sx).putInt(posKey("y"), sy).apply();
                        } else if (e.getEventTime() - downAt > longPress) {
                            Intent i = new Intent(svc, MainActivity.class);
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                            svc.startActivity(i);
                        } else {
                            v.performClick();
                            toggleFold();
                        }
                        return true;
                }
                return false;
            }
        });
    }
}
