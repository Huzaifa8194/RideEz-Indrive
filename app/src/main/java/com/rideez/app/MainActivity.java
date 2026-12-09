package com.rideez.app;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements Store.Listener {

    private static final int TAB_ROAD = 0, TAB_RULES = 1, TAB_LOG = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private FrameLayout pages;
    private View[] pageViews = new View[3];
    private TextView[] tabs = new TextView[3];
    private View indicator;
    private int tab = TAB_ROAD;

    // road page
    private Widgets.SignView sign;
    private Widgets.RoadView road;
    private LinearLayout ignition;
    private TextView ignitionTitle, ignitionSub, serviceChip;
    private LinearLayout setupCard, setupRows, recentList;
    private TextView statSeen, statMatched, statTaken;

    // log page
    private TextView logText;
    private LinearLayout historyList;

    private Widgets.Segmented modeSeg;
    private TextView modeHintView;
    private Widgets.KnobView ignitionKnob;

    private int gutter;
    private final Runnable flipBack = this::showRestingSign;

    // =====================================================================
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        gutter = Ui.dp(this, 20);
        getWindow().setStatusBarColor(Ui.TARMAC);
        getWindow().setNavigationBarColor(Ui.TARMAC);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.TARMAC);

        pages = new FrameLayout(this);
        root.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(buildTabBar(), new LinearLayout.LayoutParams(-1, -2));

        pageViews[TAB_ROAD] = buildRoadPage();
        pageViews[TAB_RULES] = buildRulesPage();
        pageViews[TAB_LOG] = buildLogPage();
        for (int i = 0; i < 3; i++) {
            pages.addView(pageViews[i], new FrameLayout.LayoutParams(-1, -1));
            pageViews[i].setVisibility(i == tab ? View.VISIBLE : View.GONE);
        }
        setContentView(root);
        Ui.padForSystemBars(root); // Android 15 draws edge-to-edge: keep clear of status/nav bars and keyboard
        selectTab(TAB_ROAD, false);

        if (b == null) heroIntro();
    }

    @Override protected void onResume() {
        super.onResume();
        Store.listen(this);
        refreshAll();
    }

    @Override protected void onPause() {
        super.onPause();
        Store.unlisten(this);
    }

    @Override
    public void onStoreEvent(int type, Object payload) {
        switch (type) {
            case Store.EV_LOG: refreshLog(); break;
            case Store.EV_STATS: refreshStats(); refreshHistory(); break;
            case Store.EV_STATE: refreshState(); refreshSetup(); break;
            case Store.EV_MATCH:
                RideWatcherService.MatchInfo m = (RideWatcherService.MatchInfo) payload;
                sign.flipTo(true, "Matched just now", m.fare >= 0 ? "PKR " + m.fare : m.area,
                        m.fare >= 0 ? m.area : "Fare not shown");
                handler.removeCallbacks(flipBack);
                handler.postDelayed(flipBack, 5000);
                break;
        }
    }

    private void refreshAll() {
        if (modeSeg != null) {
            modeSeg.select(segForMode(Prefs.matchMode(this)));
            modeHintView.setText(modeHint(Prefs.matchMode(this)));
        }
        refreshState();
        refreshSetup();
        refreshStats();
        refreshHistory();
        refreshLog();
        showRestingSignNow();
    }

    // =====================================================================
    // tab bar
    private View buildTabBar() {
        FrameLayout bar = new FrameLayout(this);
        bar.setBackgroundColor(Ui.TARMAC);
        View line = new View(this);
        line.setBackgroundColor(Ui.KERB);
        bar.addView(line, new FrameLayout.LayoutParams(-1, Ui.dp(this, 1)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"Road", "Rules", "Log"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView t = Ui.text(this, names[i], Ui.displaySemi(this), 19, Ui.DUST);
            t.setGravity(Gravity.CENTER);
            t.setLetterSpacing(0.02f);
            t.setMinHeight(Ui.dp(this, 60));
            t.setFocusable(true);
            t.setClickable(true);
            t.setBackground(Ui.ripple(Ui.rounded(0, 0, this), Ui.alpha(Ui.PAINT, 0.08f)));
            t.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                selectTab(idx, true);
            });
            tabs[i] = t;
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        bar.addView(row, new FrameLayout.LayoutParams(-1, -2));

        indicator = new View(this);
        indicator.setBackground(Ui.rounded(Ui.LANE, 2, this));
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 3));
        ilp.gravity = Gravity.TOP;
        bar.addView(indicator, ilp);
        return bar;
    }

    private void selectTab(int idx, boolean animate) {
        int old = tab;
        tab = idx;
        for (int i = 0; i < 3; i++) {
            tabs[i].setTextColor(i == idx ? Ui.PAINT : Ui.DUST);
            tabs[i].setSelected(i == idx);
            tabs[i].setContentDescription(tabs[i].getText() + (i == idx ? ", selected tab" : ", tab"));
        }
        tabs[idx].post(() -> {
            float x = tabs[idx].getLeft() + (tabs[idx].getWidth() - indicator.getWidth()) / 2f;
            if (animate && Ui.motionOn()) indicator.animate().translationX(x).setDuration(Ui.T_SIGN).setInterpolator(Ui.EASE).start();
            else indicator.setTranslationX(x);
        });
        if (old == idx) return;
        View out = pageViews[old], in = pageViews[idx];
        float dir = idx > old ? 1 : -1;
        float shift = Ui.dp(this, 24);
        if (animate && Ui.motionOn()) {
            out.animate().alpha(0).translationX(-dir * shift).setDuration(Ui.T_SMALL).setInterpolator(Ui.EASE)
                    .withEndAction(() -> { out.setVisibility(View.GONE); out.setTranslationX(0); out.setAlpha(1); }).start();
            in.setAlpha(0);
            in.setTranslationX(dir * shift);
            in.setVisibility(View.VISIBLE);
            in.animate().alpha(1).translationX(0).setDuration(Ui.T_SIGN).setStartDelay(60).setInterpolator(Ui.EASE).start();
        } else {
            out.setVisibility(View.GONE);
            in.setVisibility(View.VISIBLE);
        }
        if (idx == TAB_LOG) { refreshLog(); refreshHistory(); }
    }

    // =====================================================================
    // ROAD page
    private View buildRoadPage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = column();
        sv.addView(col);

        // top bar
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(gutter, Ui.dp(this, 18), gutter, Ui.dp(this, 14));
        TextView brand = Ui.text(this, "Ride Ez", Ui.display(this), 24, Ui.PAINT);
        brand.setLetterSpacing(-0.01f);
        top.addView(brand, new LinearLayout.LayoutParams(0, -2, 1f));
        serviceChip = Ui.text(this, "", Ui.bodyMedium(this), 14, Ui.PAINT);
        serviceChip.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        serviceChip.setCompoundDrawablePadding(Ui.dp(this, 8));
        serviceChip.setClickable(true);
        serviceChip.setFocusable(true);
        serviceChip.setOnClickListener(v -> openAccessibility());
        top.addView(serviceChip);
        col.addView(top);

        // sign
        sign = new Widgets.SignView(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(gutter, Ui.dp(this, 4), gutter, 0);
        col.addView(sign, slp);
        // sign post
        View post = new View(this);
        post.setBackgroundColor(Ui.KERB);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 14));
        plp.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(post, plp);

        // road (full bleed)
        road = new Widgets.RoadView(this);
        col.addView(road, new LinearLayout.LayoutParams(-1, -2));

        // ignition
        ignition = new LinearLayout(this);
        ignition.setOrientation(LinearLayout.HORIZONTAL);
        ignition.setGravity(Gravity.CENTER_VERTICAL);
        ignition.setMinimumHeight(Ui.dp(this, 80));
        ignition.setPadding(Ui.dp(this, 22), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 14));
        ignition.setClickable(true);
        ignition.setFocusable(true);
        LinearLayout ignText = new LinearLayout(this);
        ignText.setOrientation(LinearLayout.VERTICAL);
        ignitionTitle = Ui.text(this, "", Ui.display(this), 27, Ui.TARMAC);
        ignitionTitle.setLetterSpacing(0.01f);
        ignitionSub = Ui.text(this, "", Ui.bodyMedium(this), 14, Ui.TARMAC);
        ignitionSub.setPadding(0, Ui.dp(this, 5), 0, 0);
        ignText.addView(ignitionTitle);
        ignText.addView(ignitionSub);
        ignition.addView(ignText, new LinearLayout.LayoutParams(0, -2, 1f));
        ignitionKnob = new Widgets.KnobView(this);
        ignition.addView(ignitionKnob, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        ignition.setOnClickListener(v -> toggleWatching());
        Ui.pressable(ignition);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, -2);
        ilp.setMargins(gutter, 0, gutter, Ui.dp(this, 24));
        col.addView(ignition, ilp);

        // setup checklist
        setupCard = new LinearLayout(this);
        setupCard.setOrientation(LinearLayout.VERTICAL);
        setupCard.setBackground(Ui.outlined(Ui.ASPHALT, Ui.alpha(Ui.LANE, 0.55f), 1.5f, 16, this));
        setupCard.setPadding(Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 10));
        setupCard.addView(Ui.text(this, "Before the first ride", Ui.displaySemi(this), 22, Ui.PAINT));
        setupRows = new LinearLayout(this);
        setupRows.setOrientation(LinearLayout.VERTICAL);
        setupCard.addView(setupRows);
        col.addView(setupCard, inset(0, 0, 0, 24));

        // stats strip
        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setBackground(Ui.rounded(Ui.ASPHALT, 16, this));
        stats.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 16));
        statSeen = stat(stats, "rides seen today", false);
        statMatched = stat(stats, "matched", true);
        statTaken = stat(stats, "offers sent", true);
        col.addView(stats, inset(0, 0, 0, 28));

        // recent
        col.addView(Ui.heading(this, "Recent"), inset(0, 0, 0, 8));
        recentList = new LinearLayout(this);
        recentList.setOrientation(LinearLayout.VERTICAL);
        col.addView(recentList, inset(0, 0, 0, 24));

        // actions
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        View open = outlineButton("Open InDrive", v -> openInDrive());
        View test = outlineButton("Test drive", v -> startActivity(new Intent(this, TestDriveActivity.class)));
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, -2, 1f);
        a1.rightMargin = Ui.dp(this, 6);
        LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, -2, 1f);
        a2.leftMargin = Ui.dp(this, 6);
        actions.addView(open, a1);
        actions.addView(test, a2);
        col.addView(actions, inset(0, 0, 0, 12));
        TextView hint = Ui.body(this, "Test drive opens a fake InDrive list, so you can watch Ride Ez work before using it on real rides.", Ui.DUST);
        hint.setTextSize(14);
        col.addView(hint, inset(0, 0, 0, 28));

        // Use the phone while it watches: split screen / floating window
        LinearLayout split = new LinearLayout(this);
        split.setOrientation(LinearLayout.VERTICAL);
        split.setBackground(Ui.rounded(Ui.ASPHALT, 16, this));
        split.setPadding(Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18));
        split.addView(Ui.text(this, "Use your phone while it watches", Ui.displaySemi(this), 22, Ui.PAINT));
        TextView sb = Ui.body(this, "Android only draws InDrive while it's on screen, so it can't be read from the background. "
                + "Put InDrive in split screen and use Instagram, YouTube or anything else in the other half. "
                + "Ride Ez keeps reading, scrolling and accepting in InDrive's half, and the panel folds into its corner.", Ui.DUST);
        sb.setTextSize(14);
        sb.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 14));
        split.addView(sb);
        TextView go = Ui.text(this, "Split screen with InDrive", Ui.display(this), 20, Ui.TARMAC);
        go.setGravity(Gravity.CENTER);
        go.setMinHeight(Ui.dp(this, 54));
        go.setBackground(Ui.ripple(Ui.rounded(Ui.LANE, 14, this), Ui.alpha(Ui.TARMAC, 0.2f)));
        go.setClickable(true);
        go.setFocusable(true);
        Ui.pressable(go);
        go.setOnClickListener(v -> {
            if (!RideWatcherService.isRunning()) {
                Toast.makeText(this, "Turn on the accessibility service first", Toast.LENGTH_LONG).show();
                return;
            }
            if (!Prefs.enabled(this)) {
                Prefs.setEnabled(this, true);
                ToggleTileService.refresh(this);
            }
            if (!RideWatcherService.splitWithInDrive(this)) {
                Toast.makeText(this, "InDrive not found. Check the package name in Rules.", Toast.LENGTH_LONG).show();
            }
        });
        split.addView(go, new LinearLayout.LayoutParams(-1, -2));
        TextView manual = Ui.text(this, "If it doesn't split: open Recents, tap InDrive's icon at the top of its card, then Split screen. "
                + "On Xiaomi you can pick Floating window instead. Keep InDrive's half big enough to show at least one ride.", Ui.body(this), 13, Ui.DUST);
        manual.setLineSpacing(0, 1.35f);
        manual.setPadding(0, Ui.dp(this, 12), 0, 0);
        split.addView(manual);
        col.addView(split, inset(0, 0, 0, 32));
        return sv;
    }

    private TextView stat(LinearLayout parent, String label, boolean divider) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        if (divider) {
            View d = new View(this);
            d.setBackgroundColor(Ui.KERB);
            parent.addView(d, new LinearLayout.LayoutParams(Ui.dp(this, 1), -1));
        }
        TextView n = Ui.text(this, "0", Ui.display(this), 40, Ui.PAINT);
        n.setGravity(Gravity.CENTER);
        TextView l = Ui.text(this, label, Ui.body(this), 13, Ui.DUST);
        l.setGravity(Gravity.CENTER);
        l.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), 0);
        c.addView(n);
        c.addView(l);
        parent.addView(c, new LinearLayout.LayoutParams(0, -2, 1f));
        return n;
    }

    private void heroIntro() {
        if (!Ui.motionOn()) return;
        sign.setAlpha(0f);
        sign.setTranslationY(-Ui.dp(this, 16));
        sign.animate().alpha(1).translationY(0).setDuration(Ui.T_ROAD).setStartDelay(80).setInterpolator(Ui.EASE).start();
        ignition.setAlpha(0f);
        ignition.setTranslationY(Ui.dp(this, 16));
        ignition.animate().alpha(1).translationY(0).setDuration(Ui.T_ROAD).setStartDelay(220).setInterpolator(Ui.EASE).start();
    }

    private void toggleWatching() {
        boolean on = !Prefs.enabled(this);
        ignition.performHapticFeedback(on ? HapticFeedbackConstants.LONG_PRESS : HapticFeedbackConstants.VIRTUAL_KEY);
        if (on && Prefs.keywords(this).isEmpty()) {
            Toast.makeText(this, "Add an area in Rules first", Toast.LENGTH_LONG).show();
            selectTab(TAB_RULES, true);
            return;
        }
        Prefs.setEnabled(this, on);
        Store.log("Watching " + (on ? "ON" : "OFF") + " (app)");
        ToggleTileService.refresh(this);
        Notifier.status(this, RideWatcherService.isRunning());
        refreshState();
        if (on && !RideWatcherService.isRunning()) {
            Toast.makeText(this, "Turn on the Ride Ez watcher in Accessibility so it can see InDrive", Toast.LENGTH_LONG).show();
            nudge(setupCard);
        }
    }

    private void nudge(View v) {
        if (!Ui.motionOn() || v.getVisibility() != View.VISIBLE) return;
        float s = Ui.dp(this, 8);
        v.animate().translationX(s).setDuration(60).withEndAction(() ->
                v.animate().translationX(-s).setDuration(90).withEndAction(() ->
                        v.animate().translationX(0).setDuration(140).setInterpolator(Ui.EASE).start()).start()).start();
    }

    private void refreshState() {
        boolean svc = RideWatcherService.isRunning();
        boolean on = Prefs.enabled(this);
        road.setRolling(on && svc);

        serviceChip.setText(svc ? "Service on" : "Service off");
        serviceChip.setTextColor(svc ? Ui.PAINT : Ui.TARMAC);
        serviceChip.setBackground(Ui.ripple(svc ? Ui.outlined(Ui.TARMAC, Ui.KERB, 1, 18, this) : Ui.rounded(Ui.LANE, 18, this),
                Ui.alpha(Ui.PAINT, 0.15f)));
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(svc ? Ui.SIGN : Ui.TARMAC);
        dot.setSize(Ui.dp(this, 8), Ui.dp(this, 8));
        if (svc) dot.setStroke(Ui.dp(this, 1), 0xFF3DDC97);
        serviceChip.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
        serviceChip.setContentDescription(svc ? "Accessibility service is on" : "Accessibility service is off. Tap to turn it on.");

        List<String> areas = Prefs.keywordsDisplay(this);
        String first = areas.isEmpty() ? "your area" : Prefs.titleCase(areas.get(0));
        if (on) {
            ignitionTitle.setText("Stop watching");
            ignitionTitle.setTextColor(Ui.PAINT);
            ignitionSub.setText(!svc ? "Waiting for the accessibility service"
                    : !RideWatcherService.inDriveVisible() ? "Waiting: open InDrive, or split screen with it"
                    : RideWatcherService.inDriveSplit() ? "Watching InDrive in split screen for " + first
                    : "Watching InDrive for " + first);
            ignitionSub.setTextColor(Ui.DUST);
            ignition.setBackground(Ui.ripple(Ui.outlined(Ui.ASPHALT, Ui.BRAKE, 2, 16, this), Ui.alpha(Ui.BRAKE, 0.25f)));
            ignitionKnob.setRunning(true);
        } else {
            ignitionTitle.setText("Start watching");
            ignitionTitle.setTextColor(Ui.TARMAC);
            String verb = !Prefs.bool(this, Prefs.K_OPEN) ? "Alerts you to rides"
                    : Prefs.bool(this, Prefs.K_AUTO_ACCEPT) ? "Opens and accepts rides" : "Opens rides";
            int m = Prefs.matchMode(this);
            String dir = m == RideMatcher.MODE_PICKUP ? " from " : m == RideMatcher.MODE_DROPOFF ? " to " : " to or from ";
            ignitionSub.setText(verb + dir + first);
            ignitionSub.setTextColor(Ui.alpha(Ui.TARMAC, 0.8f));
            ignition.setBackground(Ui.ripple(Ui.rounded(Ui.LANE, 16, this), Ui.alpha(Ui.TARMAC, 0.2f)));
            ignitionKnob.setRunning(false);
        }
        ignition.setContentDescription(ignitionTitle.getText() + ". " + ignitionSub.getText());
    }

    private void showRestingSign() {
        sign.flipTo(false, signTop(), restingMain(), restingSub());
    }

    private void showRestingSignNow() {
        sign.setSign(signTop(), restingMain(), restingSub());
    }

    private String restingMain() {
        List<String> a = Prefs.keywordsDisplay(this);
        return a.isEmpty() ? "Pick an area" : Prefs.titleCase(a.get(0));
    }

    private String signTop() {
        switch (Prefs.matchMode(this)) {
            case RideMatcher.MODE_PICKUP: return "InDrive rides from";
            case RideMatcher.MODE_DROPOFF: return "InDrive rides to";
            default: return "InDrive rides to or from";
        }
    }

    private String restingSub() {
        List<String> a = Prefs.keywordsDisplay(this);
        StringBuilder sb = new StringBuilder();
        List<String> rest = new ArrayList<>();
        for (int i = 1; i < a.size() && i < 4; i++) rest.add(Prefs.titleCase(a.get(i)));
        if (a.size() > 4) rest.add("+" + (a.size() - 4));
        if (!rest.isEmpty()) sb.append("also ").append(android.text.TextUtils.join(", ", rest));
        int min = Prefs.minFare(this);
        if (min > 0) sb.append(sb.length() > 0 ? "  ·  " : "").append("PKR ").append(min).append(" or more");
        return sb.toString();
    }

    private void refreshSetup() {
        setupRows.removeAllViews();
        boolean svc = RideWatcherService.isRunning() || serviceEnabledInSettings();
        boolean indrive = launchIntent() != null;
        boolean notif = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean battery = pm == null || pm.isIgnoringBatteryOptimizations(getPackageName());

        setupRow(svc, "Turn on the Ride Ez watcher",
                svc ? "Done" : "Accessibility, then Installed apps, then Ride Ez watcher. Greyed out? Long-press here.",
                v -> openAccessibility(), v -> {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                    Toast.makeText(this, "Tap ⋮ at the top right, then Allow restricted settings", Toast.LENGTH_LONG).show();
                    return true;
                });
        setupRow(indrive, "InDrive is installed", indrive ? "Done" : "Install InDrive, or fix the package name in Rules", v -> openInDrive(), null);
        setupRow(notif, "Allow notifications", notif ? "Done" : "For the Start/Stop control and ride alerts", v -> {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }, null);
        setupRow(battery, "Let it run in the background", battery ? "Done" : "Stops the phone from killing Ride Ez to save battery", v -> {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        }, null);
        setupCard.setVisibility(svc && indrive && notif && battery ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        refreshSetup();
        Notifier.status(this, RideWatcherService.isRunning());
    }

    private void setupRow(boolean ok, String title, String sub, View.OnClickListener click, View.OnLongClickListener longClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(this, 56));
        row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        if (!ok) {
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(click);
            if (longClick != null) row.setOnLongClickListener(longClick);
            row.setBackground(Ui.ripple(Ui.rounded(0, 10, this), Ui.alpha(Ui.PAINT, 0.1f)));
        }
        android.graphics.drawable.GradientDrawable mark = new android.graphics.drawable.GradientDrawable();
        mark.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        if (ok) mark.setColor(Ui.SIGN); else { mark.setColor(0); mark.setStroke(Ui.dp(this, 2), Ui.LANE); }
        View m = new View(this);
        m.setBackground(mark);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
        mlp.rightMargin = Ui.dp(this, 14);
        row.addView(m, mlp);

        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(this, title, Ui.bodySemi(this), 16, ok ? Ui.DUST : Ui.PAINT);
        TextView s = Ui.text(this, sub, Ui.body(this), 14, Ui.DUST);
        s.setPadding(0, Ui.dp(this, 3), 0, 0);
        s.setLineSpacing(0, 1.3f);
        txt.addView(t);
        txt.addView(s);
        row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!ok) {
            TextView go = Ui.text(this, "Fix", Ui.displaySemi(this), 18, Ui.LANE);
            go.setPadding(Ui.dp(this, 12), 0, 0, 0);
            row.addView(go);
        }
        setupRows.addView(row);
    }

    private void refreshStats() {
        countTo(statSeen, Store.stat(this, "seen"));
        countTo(statMatched, Store.stat(this, "matched"));
        countTo(statTaken, Store.stat(this, "taken"));
        refreshRecent();
    }

    private void countTo(TextView t, int value) {
        int from;
        try { from = Integer.parseInt(t.getText().toString()); } catch (Exception e) { from = 0; }
        if (from == value) return;
        if (!Ui.motionOn() || Math.abs(value - from) > 200) { t.setText(String.valueOf(value)); return; }
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(from, value);
        a.setDuration(Ui.T_SIGN);
        a.setInterpolator(Ui.EASE);
        a.addUpdateListener(x -> t.setText(String.valueOf(x.getAnimatedValue())));
        a.start();
    }

    private void refreshRecent() {
        recentList.removeAllViews();
        List<Store.Ride> h = Store.history(this);
        if (h.isEmpty()) {
            TextView e = Ui.body(this, "Nothing yet. Every ride Ride Ez opens or accepts is listed here.", Ui.DUST);
            recentList.addView(e);
            return;
        }
        for (int i = 0; i < Math.min(3, h.size()); i++) recentList.addView(rideRow(h.get(i)));
    }

    private View rideRow(Store.Ride r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        TextView time = Ui.text(this, new SimpleDateFormat("HH:mm", Locale.US).format(new Date(r.time)), Ui.displaySemi(this), 18, Ui.DUST);
        time.setMinWidth(Ui.dp(this, 56));
        row.addView(time);
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        TextView area = Ui.text(this, r.area + (r.taken ? "" : "  ·  opened only"), Ui.bodySemi(this), 16, Ui.PAINT);
        TextView sum = Ui.text(this, r.summary == null ? "" : r.summary, Ui.body(this), 13, Ui.DUST);
        sum.setMaxLines(1);
        sum.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sum.setPadding(0, Ui.dp(this, 3), 0, 0);
        mid.addView(area);
        mid.addView(sum);
        row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView fare = Ui.text(this, r.fare >= 0 ? "PKR " + r.fare : "", Ui.display(this), 20, r.taken ? Ui.LANE : Ui.DUST);
        fare.setPadding(Ui.dp(this, 10), 0, 0, 0);
        row.addView(fare);
        return row;
    }

    // =====================================================================
    // RULES page
    private View buildRulesPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        sv.addView(col);
        col.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 32));

        TextView title = Ui.text(this, "Rules", Ui.display(this), 40, Ui.PAINT);
        title.setLetterSpacing(-0.02f);
        col.addView(title, inset(0, 0, 0, 4));
        col.addView(Ui.body(this, "Changes save as you make them.", Ui.DUST), inset(0, 0, 0, 20));

        section(col, "Where to", "Whole words, any case. “Wah” finds Wah Cantt and Wah Model Town, but not Wahdat Road.");
        col.addView(chipEditor(Prefs.K_KEYWORDS, Prefs.keywordsRaw(this), "Add an area, e.g. Taxila", true), inset(0, 0, 0, 28));

        section(col, "Skip rides that mention", "Use this for places you never want, even when the area matches.");
        col.addView(chipEditor(Prefs.K_EXCLUDE, Prefs.excludeRaw(this), "Add a place to skip", false), inset(0, 0, 0, 28));

        section(col, "Search in", null);
        modeHintView = Ui.body(this, modeHint(Prefs.matchMode(this)), Ui.DUST);
        modeHintView.setTextSize(14);
        modeSeg = new Widgets.Segmented(this, Arrays.asList("Pickup", "Drop-off", "Both"), segForMode(Prefs.matchMode(this)), i -> {
            int mode = MODES[i];
            Prefs.setInt(this, Prefs.K_MATCH_MODE, mode);
            modeHintView.setText(modeHint(mode));
            showRestingSignNow();
        });
        col.addView(modeSeg, inset(0, 4, 0, 8));
        col.addView(modeHintView, inset(0, 0, 0, 28));

        section(col, "Rides to read", null);
        TextView depthHint = Ui.body(this, depthHint(Prefs.depth(this)), Ui.DUST);
        depthHint.setTextSize(14);
        final int[] depths = {0, 10, 20};
        int cur = Prefs.depth(this);
        col.addView(new Widgets.Segmented(this, Arrays.asList("On screen", "Top 10", "Top 20"), cur == 0 ? 0 : cur <= 10 ? 1 : 2, i -> {
            Prefs.setInt(this, Prefs.K_DEPTH, depths[i]);
            depthHint.setText(depthHint(depths[i]));
        }), inset(0, 4, 0, 8));
        col.addView(depthHint, inset(0, 0, 0, 28));

        section(col, "Lowest fare", "0 takes any fare. A ride whose fare can't be read is still taken.");
        col.addView(fareInput(), inset(0, 4, 0, 28));

        section(col, "When a ride matches", null);
        col.addView(toggleRow(Prefs.K_OPEN, "Open the ride", "Taps the ride card in the list."));
        col.addView(toggleRow(Prefs.K_AUTO_ACCEPT, "Press Accept", "Then presses the Accept button on the ride screen."));
        col.addView(toggleRow(Prefs.K_VERIFY, "Check the area again first", "Only presses Accept if the area is on the ride screen too. Stops a wrong tap if the list moved."));
        col.addView(toggleRow(Prefs.K_STOP_AFTER_ACCEPT, "Stop after one ride", "Turns watching off once an offer is sent."));
        col.addView(toggleRow(Prefs.K_BACK_ON_VANISH, "Go back if the ride disappears", "Presses Back when no Accept button shows up within 7 seconds."));
        spacer(col, 20);

        section(col, "Accept button text", "Ride Ez presses the button whose text starts with one of these.");
        col.addView(chipEditor(Prefs.K_ACCEPT_TEXTS, Prefs.acceptRaw(this), "Add button text", false), inset(0, 0, 0, 28));

        section(col, "While driving", null);
        col.addView(toggleRow(Prefs.K_OVERLAY, "Live panel over InDrive", "Shows what it's looking for, the rides it reads with a verdict on each, and what it's doing. Tap the top bar to fold it, drag it to move it, long-press it to open Ride Ez."));
        col.addView(toggleRow(Prefs.K_KEEP_AWAKE, "Keep the screen awake", "While watching and InDrive is open."));
        col.addView(toggleRow(Prefs.K_ALERT, "Sound and notification for each ride", "Beeps and shows pickup, drop-off and fare when a ride is opened, and again when the offer is sent."));
        col.addView(toggleRow(Prefs.K_LOUD, "Extra loud beep", "Also beeps at alarm volume, for when notification sounds are low or muted."));
        spacer(col, 12);
        TextView speedLbl = Ui.text(this, "Check the screen", Ui.bodySemi(this), 16, Ui.PAINT);
        col.addView(speedLbl, inset(0, 0, 0, 8));
        col.addView(new Widgets.Segmented(this, Arrays.asList("Fastest", "Normal", "Saver"), Prefs.speed(this),
                i -> Prefs.setInt(this, Prefs.K_SPEED, i)), inset(0, 0, 0, 28));

        section(col, "Advanced", "The app Ride Ez watches. InDrive is sinet.startup.inDriver.");
        EditText pkg = field(Prefs.packagesRaw(this), "Package name");
        pkg.addTextChangedListener(new SimpleWatcher(s -> Prefs.setString(this, Prefs.K_PACKAGES, s)));
        col.addView(pkg, inset(0, 4, 0, 12));
        return sv;
    }

    private String depthHint(int depth) {
        if (depth <= 0) return "Only the rides InDrive shows on screen (usually 3). It never scrolls the list.";
        return "While watching, Ride Ez scrolls the list down to read the top " + depth
                + " rides, taps a match as soon as it sees it, then scrolls back to the top. New requests appear at the top, so it watches there between sweeps.";
    }

    /** Segment order on screen: Pickup, Drop-off, Both. */
    private static final int[] MODES = {RideMatcher.MODE_PICKUP, RideMatcher.MODE_DROPOFF, RideMatcher.MODE_BOTH};

    private static int segForMode(int mode) {
        for (int i = 0; i < MODES.length; i++) if (MODES[i] == mode) return i;
        return 2;
    }

    private String modeHint(int mode) {
        switch (mode) {
            case RideMatcher.MODE_PICKUP:
                return "Only the pickup (A, the first address on the card). Use this to get rides that start in your area.";
            case RideMatcher.MODE_DROPOFF:
                return "Only the drop-off (B, the second address). Use this to get rides going to your area.";
            default:
                return "Pickup or drop-off. Passenger comments and tags like “Ride A/C” are never searched.";
        }
    }

    private View fareInput() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.rounded(Ui.ASPHALT, 14, this));
        row.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 8), 0);
        TextView pkr = Ui.text(this, "PKR", Ui.displaySemi(this), 20, Ui.DUST);
        row.addView(pkr);
        EditText e = new EditText(this);
        e.setText(String.valueOf(Prefs.minFare(this)));
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setTypeface(Ui.display(this));
        e.setTextSize(24);
        e.setTextColor(Ui.PAINT);
        e.setBackground(null);
        e.setMinHeight(Ui.dp(this, 56));
        e.setContentDescription("Lowest fare in rupees");
        e.addTextChangedListener(new SimpleWatcher(s -> {
            int v;
            try { v = Integer.parseInt(s.trim()); } catch (Exception ex) { v = 0; }
            Prefs.setInt(this, Prefs.K_MIN_FARE, v);
        }));
        row.addView(e, new LinearLayout.LayoutParams(0, -2, 1f));
        return row;
    }

    private void section(LinearLayout col, String title, String sub) {
        col.addView(Ui.heading(this, title), inset(0, 0, 0, sub == null ? 10 : 4));
        if (sub != null) {
            TextView s = Ui.body(this, sub, Ui.DUST);
            s.setTextSize(14);
            col.addView(s, inset(0, 0, 0, 12));
        }
    }

    private View toggleRow(String key, String title, String sub) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(gutter, Ui.dp(this, 12), gutter, Ui.dp(this, 12));
        row.setMinimumHeight(Ui.dp(this, 64));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(this, title, Ui.bodySemi(this), 16, Ui.PAINT);
        TextView s = Ui.text(this, sub, Ui.body(this), 14, Ui.DUST);
        s.setLineSpacing(0, 1.3f);
        s.setPadding(0, Ui.dp(this, 3), Ui.dp(this, 12), 0);
        txt.addView(t);
        txt.addView(s);
        row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1f));
        Widgets.PillSwitch sw = new Widgets.PillSwitch(this, Prefs.bool(this, key));
        sw.setContentDescription(title);
        sw.setListener(on -> {
            Prefs.setBool(this, key, on);
            if (key.equals(Prefs.K_OPEN) && !on) Store.log("Opening rides is off: matches only beep.");
        });
        row.addView(sw);
        row.setClickable(true);
        row.setBackground(Ui.ripple(Ui.rounded(0, 0, this), Ui.alpha(Ui.PAINT, 0.06f)));
        row.setOnClickListener(v -> sw.setOn(!sw.isOn(), true));
        return row;
    }

    /** Chips with remove buttons plus an input to add more. Saves to prefs key as newline list. */
    private View chipEditor(String key, String raw, String hint, boolean isAreas) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        Widgets.FlowLayout flow = new Widgets.FlowLayout(this);
        List<String> items = new ArrayList<>(Prefs.splitRaw(raw));
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            flow.removeAllViews();
            for (String it : new ArrayList<>(items)) {
                TextView chip = Ui.text(this, it + "   ×", Ui.bodyMedium(this), 16, isAreas ? Ui.PAINT : Ui.PAINT);
                chip.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
                chip.setBackground(Ui.ripple(isAreas ? Ui.rounded(Ui.SIGN, 12, this) : Ui.rounded(Ui.KERB, 12, this), Ui.alpha(Ui.PAINT, 0.2f)));
                chip.setContentDescription(it + ". Double-tap to remove.");
                chip.setFocusable(true);
                chip.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    Runnable remove = () -> {
                        items.remove(it);
                        Prefs.setString(this, key, Prefs.joinRaw(items));
                        render[0].run();
                        if (isAreas) { showRestingSignNow(); refreshState(); }
                    };
                    if (Ui.motionOn()) v.animate().scaleX(0.6f).scaleY(0.6f).alpha(0).setDuration(Ui.T_SMALL).withEndAction(remove).start();
                    else remove.run();
                });
                flow.addView(chip);
            }
            if (items.isEmpty()) {
                TextView none = Ui.text(this, "None yet", Ui.body(this), 15, Ui.DUST);
                none.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
                flow.addView(none);
            }
        };
        render[0].run();
        box.addView(flow);

        LinearLayout add = new LinearLayout(this);
        add.setGravity(Gravity.CENTER_VERTICAL);
        EditText in = field("", hint);
        in.setImeOptions(EditorInfo.IME_ACTION_DONE);
        add.addView(in, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView btn = Ui.text(this, "Add", Ui.display(this), 19, Ui.TARMAC);
        btn.setGravity(Gravity.CENTER);
        btn.setMinWidth(Ui.dp(this, 72));
        btn.setMinHeight(Ui.dp(this, 52));
        btn.setBackground(Ui.ripple(Ui.rounded(Ui.LANE, 14, this), Ui.alpha(Ui.TARMAC, 0.2f)));
        btn.setFocusable(true);
        Ui.pressable(btn);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.leftMargin = Ui.dp(this, 8);
        add.addView(btn, blp);
        Runnable doAdd = () -> {
            boolean changed = false;
            for (String s : Prefs.splitRaw(in.getText().toString())) {
                if (!items.contains(s)) { items.add(s); changed = true; }
            }
            in.setText("");
            if (!changed) return;
            Prefs.setString(this, key, Prefs.joinRaw(items));
            render[0].run();
            if (isAreas) { showRestingSignNow(); refreshState(); }
        };
        btn.setOnClickListener(v -> doAdd.run());
        in.setOnEditorActionListener((v, actionId, e) -> { doAdd.run(); return true; });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = Ui.dp(this, 12);
        box.addView(add, alp);
        return box;
    }

    private EditText field(String val, String hint) {
        EditText e = new EditText(this);
        e.setText(val);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTypeface(Ui.body(this));
        e.setTextSize(16);
        e.setTextColor(Ui.PAINT);
        e.setHintTextColor(Ui.DUST);
        e.setMinHeight(Ui.dp(this, 52));
        e.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        e.setBackground(Ui.rounded(Ui.ASPHALT, 14, this));
        e.setOnFocusChangeListener((v, f) -> v.setBackground(f
                ? Ui.outlined(Ui.ASPHALT, Ui.LANE, 1.5f, 14, this)
                : Ui.rounded(Ui.ASPHALT, 14, this)));
        return e;
    }

    // =====================================================================
    // LOG page
    private View buildLogPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        sv.addView(col);
        col.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 32));

        TextView title = Ui.text(this, "Log", Ui.display(this), 40, Ui.PAINT);
        title.setLetterSpacing(-0.02f);
        col.addView(title, inset(0, 0, 0, 20));

        LinearLayout hHead = new LinearLayout(this);
        hHead.setGravity(Gravity.CENTER_VERTICAL);
        hHead.addView(Ui.heading(this, "Rides"), new LinearLayout.LayoutParams(0, -2, 1f));
        hHead.addView(linkButton("Clear", v -> { Store.clearHistory(this); }));
        col.addView(hHead, inset(0, 0, 0, 4));
        historyList = new LinearLayout(this);
        historyList.setOrientation(LinearLayout.VERTICAL);
        col.addView(historyList, inset(0, 0, 0, 28));

        LinearLayout lHead = new LinearLayout(this);
        lHead.setGravity(Gravity.CENTER_VERTICAL);
        lHead.addView(Ui.heading(this, "What it's doing"), new LinearLayout.LayoutParams(0, -2, 1f));
        lHead.addView(linkButton("Share", v -> share("Ride Ez log", Store.logText())));
        lHead.addView(linkButton("Clear", v -> Store.clearLog()));
        col.addView(lHead, inset(0, 0, 0, 8));
        logText = Ui.text(this, "", Ui.mono(this), 12, Ui.PAINT);
        logText.setLineSpacing(0, 1.35f);
        logText.setTextIsSelectable(true);
        logText.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        logText.setBackground(Ui.rounded(Ui.ASPHALT, 14, this));
        logText.setMinHeight(Ui.dp(this, 120));
        col.addView(logText, inset(0, 0, 0, 28));

        section(col, "Tune for your phone", "If Ride Ez misses rides, record what InDrive shows and send the file for a fix.");
        col.addView(outlineButton("Record the InDrive screen in 5 s", v -> {
            if (RideWatcherService.requestDump(5000)) {
                Toast.makeText(this, "Switch to InDrive now. Recording in 5 seconds.", Toast.LENGTH_LONG).show();
                openInDrive();
            } else {
                Toast.makeText(this, "Turn on the accessibility service first", Toast.LENGTH_LONG).show();
            }
        }), inset(0, 4, 0, 10));
        col.addView(outlineButton("Share the last recording", v -> shareDump()), inset(0, 0, 0, 12));
        return sv;
    }

    private void refreshLog() {
        if (logText == null) return;
        String t = Store.logText();
        logText.setText(t.isEmpty() ? "Quiet so far." : t);
    }

    private void refreshHistory() {
        if (historyList == null) return;
        historyList.removeAllViews();
        List<Store.Ride> h = Store.history(this);
        if (h.isEmpty()) {
            historyList.addView(Ui.body(this, "No rides yet.", Ui.DUST));
            return;
        }
        for (Store.Ride r : h) historyList.addView(rideRow(r));
    }

    // =====================================================================
    // helpers
    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }

    private LinearLayout.LayoutParams inset(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(gutter + Ui.dp(this, l), Ui.dp(this, t), gutter + Ui.dp(this, r), Ui.dp(this, b));
        return lp;
    }

    private void spacer(LinearLayout col, int dp) {
        col.addView(new View(this), new LinearLayout.LayoutParams(1, Ui.dp(this, dp)));
    }

    private View outlineButton(String label, View.OnClickListener l) {
        TextView b = Ui.text(this, label, Ui.displaySemi(this), 19, Ui.PAINT);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(Ui.dp(this, 54));
        b.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        b.setBackground(Ui.ripple(Ui.outlined(Ui.TARMAC, Ui.alpha(Ui.PAINT, 0.35f), 1.5f, 14, this), Ui.alpha(Ui.LANE, 0.3f)));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(l);
        Ui.pressable(b);
        return b;
    }

    private View linkButton(String label, View.OnClickListener l) {
        TextView b = Ui.text(this, label, Ui.bodySemi(this), 15, Ui.LANE);
        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12));
        b.setClickable(true);
        b.setFocusable(true);
        b.setBackground(Ui.ripple(Ui.rounded(0, 8, this), Ui.alpha(Ui.LANE, 0.2f)));
        b.setOnClickListener(l);
        return b;
    }

    private boolean serviceEnabledInSettings() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName() + "/");
    }

    private void openAccessibility() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        Toast.makeText(this, "Find “Ride Ez watcher” and turn it on", Toast.LENGTH_LONG).show();
    }

    private Intent launchIntent() {
        for (String p : Prefs.packages(this)) {
            Intent i = getPackageManager().getLaunchIntentForPackage(p);
            if (i != null) return i;
        }
        return null;
    }

    private void openInDrive() {
        Intent i = launchIntent();
        if (i != null) startActivity(i);
        else Toast.makeText(this, "InDrive not found. Check the package name in Rules.", Toast.LENGTH_LONG).show();
    }

    private void share(String subject, String text) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, subject);
        send.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(send, subject));
    }

    private void shareDump() {
        File f = new File(getFilesDir(), RideWatcherService.DUMP_FILE);
        if (!f.exists()) {
            Toast.makeText(this, "No recording yet", Toast.LENGTH_SHORT).show();
            return;
        }
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, r;
            while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
            share("Ride Ez screen recording", new String(buf, 0, off, StandardCharsets.UTF_8));
        } catch (Exception e) {
            Toast.makeText(this, "Could not read it: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** TextWatcher that only cares about the final string. */
    static final class SimpleWatcher implements TextWatcher {
        interface Cb { void on(String s); }
        private final Cb cb;
        SimpleWatcher(Cb cb) { this.cb = cb; }
        @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
        @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
        @Override public void afterTextChanged(Editable e) { cb.on(e.toString()); }
    }
}
