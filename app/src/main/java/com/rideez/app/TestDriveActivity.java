package com.rideez.app;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;
import java.util.Random;

/**
 * A fake driver request list built like the real InDrive one (same text in the same order:
 * separate avatar column, "~477 m", "PKR2,452", "Fair price", pickup (A), drop-off (B), tag, comment;
 * tapping opens a "Ride request" sheet with "Accept for PKR…"). While this screen is open the
 * watcher treats it as InDrive, so the whole flow can be checked without real rides.
 */
public class TestDriveActivity extends Activity {

    static volatile boolean active = false;

    private static final String[] NAMES = {"Saqib Iqbal", "Ehtasham ul Hassan", "Ayesha", "Usman", "Hira", "Fahad", "Mehwish", "Zain", "Rabia", "Bilal"};
    private static final String[] PICKUPS = {
            "Galleria Islamabad (I-8 Markaz, Islamabad)", "Murree Road (Faizabad, Rawalpindi)",
            "Centaurus Mall (F-8, Islamabad)", "Saddar Bazaar (Saddar, Rawalpindi)",
            "Lalarukh Colony (Wah Cantt, Rawalpindi)", "F-10 Markaz (F-10, Islamabad)",
            "Taxila Museum (Taxila, Rawalpindi)", "Iqbal Town Park (Iqbal Town, Rawalpindi)"};
    private static final String[] DROPOFFS = {
            "PAF Airbase Nur Khan (Chaklala Cantt., Rawalpindi)", "POF Hospital (Wah Cantt, Rawalpindi)",
            "Wah Model Town (Wah, Rawalpindi)", "Bari Imam Sarkar's Holy Shrine (Nurpur Shahan, Islamabad)",
            "Wahdat Colony (Wahdat Road, Rawalpindi)", "G-11 Markaz (G-11, Islamabad)",
            "Hasan Abdal Bazaar (Hasan Abdal, Attock)", "Bahria Town Phase 7 (Rawalpindi)"};
    private static final String[] TAGS = {"Ride A/C", "Mini", "Comfort"};
    private static final String[] COMMENTS = {"", "", "Pay karke chijen lein hai", "2 bags", "Call on arrival"};

    // InDrive-like dark surface, so the panel is seen against what it will really sit on.
    private static final int BG = 0xFF1B1B1D, CARD = 0xFF242427, INK = 0xFFF4F4F5, SOFT = 0xFFA1A1AA,
            LIME = 0xFFC1F11D, LILAC = 0xFFC4A8FF, TAG = 0xFF8EC9FF;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random rnd = new Random();
    private LinearLayout list;
    private FrameLayout root;
    private View sheet;
    private TextView status;

    private final Runnable spawner = new Runnable() {
        @Override public void run() {
            addRequest();
            handler.postDelayed(this, 2200 + rnd.nextInt(1800));
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setBackgroundColor(Ui.TARMAC);
        int g = Ui.dp(this, 20);
        head.setPadding(g, Ui.dp(this, 14), g, Ui.dp(this, 14));
        head.addView(Ui.text(this, "Test drive", Ui.display(this), 28, Ui.PAINT));
        TextView sub = Ui.body(this, "Fake requests laid out like InDrive. Ride Ez treats this screen as InDrive while it's open.", Ui.DUST);
        sub.setTextSize(14);
        head.addView(sub);
        status = Ui.text(this, "", Ui.displaySemi(this), 18, Ui.LANE);
        status.setPadding(0, Ui.dp(this, 10), 0, 0);
        status.setClickable(true);
        status.setOnClickListener(v -> {
            Prefs.setEnabled(this, !Prefs.enabled(this));
            ToggleTileService.refresh(this);
            refreshStatus();
        });
        head.addView(status);
        col.addView(head);

        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(col);
        setContentView(root);
        Ui.padForSystemBars(root);

        for (int i = 0; i < 12; i++) addRequest();
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        refreshStatus();
        handler.postDelayed(spawner, 1500);
    }

    @Override protected void onPause() {
        super.onPause();
        active = false;
        handler.removeCallbacks(spawner);
    }

    private void refreshStatus() {
        boolean svc = RideWatcherService.isRunning();
        boolean on = Prefs.enabled(this);
        status.setText(!svc ? "Accessibility service is off, so nothing will happen"
                : on ? "Watching. Tap here to stop." : "Paused (the panel still reads). Tap here to start.");
    }

    private static String pkr(int v) { return String.format(Locale.US, "PKR%,d", v); }

    private void addRequest() {
        if (list.getChildCount() >= 14) list.removeViewAt(list.getChildCount() - 1);
        String name = NAMES[rnd.nextInt(NAMES.length)];
        String from = PICKUPS[rnd.nextInt(PICKUPS.length)];
        String to = DROPOFFS[rnd.nextInt(DROPOFFS.length)];
        String tag = TAGS[rnd.nextInt(TAGS.length)];
        String comment = COMMENTS[rnd.nextInt(COMMENTS.length)];
        int fare = 300 + rnd.nextInt(90) * 25;
        String rating = (4 + rnd.nextInt(2)) + "." + rnd.nextInt(10) + "(" + rnd.nextInt(60) + ")";
        String mins = (1 + rnd.nextInt(9)) + " min.";
        String dist = "~" + (150 + rnd.nextInt(900)) + " m";

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(CARD);
        int p = Ui.dp(this, 14);
        row.setPadding(p, p, p, p);

        // avatar column: its own clickable, like InDrive (this is what confused v2.1)
        LinearLayout avatar = new LinearLayout(this);
        avatar.setOrientation(LinearLayout.VERTICAL);
        avatar.setGravity(Gravity.CENTER_HORIZONTAL);
        avatar.setClickable(true);
        View face = new View(this);
        face.setBackground(Ui.rounded(0xFF4B4B50, 28, this));
        avatar.addView(face, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        avatar.addView(Ui.text(this, name.split(" ")[0], Ui.body(this), 13, INK));
        avatar.addView(Ui.text(this, "★ " + rating, Ui.body(this), 12, SOFT));
        avatar.addView(Ui.text(this, mins, Ui.body(this), 12, SOFT));
        row.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(this, 72), -2));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Ui.dp(this, 10), 0, 0, 0);
        card.setClickable(true);
        card.setBackground(Ui.ripple(Ui.rounded(CARD, 10, this), 0x22FFFFFF));
        card.addView(Ui.text(this, dist, Ui.body(this), 15, SOFT));
        LinearLayout price = new LinearLayout(this);
        price.setGravity(Gravity.CENTER_VERTICAL);
        price.addView(Ui.text(this, pkr(fare), Ui.bodySemi(this), 26, INK));
        TextView fair = Ui.text(this, "Fair price", Ui.body(this), 15, LILAC);
        fair.setPadding(Ui.dp(this, 10), 0, 0, 0);
        price.addView(fair);
        card.addView(price);
        TextView a = Ui.text(this, from, Ui.bodySemi(this), 16, INK);
        a.setPadding(0, Ui.dp(this, 6), 0, 0);
        card.addView(a);
        TextView bv = Ui.text(this, to, Ui.body(this), 16, INK);
        bv.setPadding(0, Ui.dp(this, 4), 0, 0);
        card.addView(bv);
        TextView t = Ui.text(this, tag, Ui.bodyMedium(this), 14, 0xFF0B2540);
        t.setPadding(Ui.dp(this, 8), Ui.dp(this, 3), Ui.dp(this, 8), Ui.dp(this, 3));
        t.setBackground(Ui.rounded(TAG, 6, this));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.topMargin = Ui.dp(this, 8);
        card.addView(t, tlp);
        if (!comment.isEmpty()) {
            TextView cm = Ui.text(this, comment, Ui.body(this), 15, INK);
            cm.setPadding(0, Ui.dp(this, 6), 0, 0);
            card.addView(cm);
        }
        card.setOnClickListener(v -> openSheet(row, name, rating, from, to, tag, fare));
        row.addView(card, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Ui.dp(this, 1);
        list.addView(row, 0, lp);
        if (Ui.motionOn()) {
            row.setAlpha(0f);
            row.setTranslationY(-Ui.dp(this, 12));
            row.animate().alpha(1).translationY(0).setDuration(Ui.T_SIGN).setInterpolator(Ui.EASE).start();
        }
    }

    private void openSheet(View row, String name, String rating, String from, String to, String tag, int fare) {
        closeSheet();
        FrameLayout dim = new FrameLayout(this);
        dim.setBackgroundColor(0xAA000000);
        dim.setClickable(true);

        LinearLayout s = new LinearLayout(this);
        s.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 20);
        s.setPadding(p, p, p, p);
        s.setBackground(Ui.rounded(CARD, 24, this));
        s.setClickable(true);

        TextView title = Ui.text(this, "Ride request", Ui.bodySemi(this), 24, INK);
        title.setGravity(Gravity.CENTER);
        s.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView who = Ui.text(this, name + "  ★ " + rating, Ui.body(this), 14, SOFT);
        who.setPadding(0, Ui.dp(this, 12), 0, 0);
        s.addView(who);
        TextView price = Ui.text(this, pkr(fare), Ui.bodySemi(this), 30, INK);
        price.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
        s.addView(price);
        s.addView(point("A", from, 0xFF3B82F6));
        s.addView(point("B", to, 0xFF22C55E));
        TextView t = Ui.text(this, tag, Ui.bodyMedium(this), 14, 0xFF0B2540);
        t.setPadding(Ui.dp(this, 8), Ui.dp(this, 3), Ui.dp(this, 8), Ui.dp(this, 3));
        t.setBackground(Ui.rounded(TAG, 6, this));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.setMargins(Ui.dp(this, 34), Ui.dp(this, 8), 0, Ui.dp(this, 16));
        s.addView(t, tlp);

        TextView accept = Ui.text(this, "Accept for " + pkr(fare), Ui.bodyMedium(this), 20, 0xFF111111);
        accept.setGravity(Gravity.CENTER);
        accept.setMinHeight(Ui.dp(this, 58));
        accept.setBackground(Ui.ripple(Ui.rounded(LIME, 14, this), 0x33000000));
        accept.setClickable(true);
        s.addView(accept, new LinearLayout.LayoutParams(-1, -2));

        TextView offer = Ui.text(this, "Offer your fare", Ui.body(this), 18, SOFT);
        offer.setGravity(Gravity.CENTER);
        offer.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 8));
        s.addView(offer, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout opts = new LinearLayout(this);
        for (int i = 1; i <= 3; i++) {
            TextView o = Ui.text(this, pkr(fare + fare * i / 10), Ui.bodyMedium(this), 17, INK);
            o.setGravity(Gravity.CENTER);
            o.setMinHeight(Ui.dp(this, 52));
            o.setBackground(Ui.rounded(0xFF333338, 12, this));
            o.setClickable(true);
            o.setOnClickListener(v -> closeSheet());
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, -2, 1f);
            olp.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
            opts.addView(o, olp);
        }
        s.addView(opts);
        TextView close = Ui.text(this, "Close", Ui.bodyMedium(this), 18, INK);
        close.setGravity(Gravity.CENTER);
        close.setMinHeight(Ui.dp(this, 54));
        close.setBackground(Ui.rounded(0xFF333338, 14, this));
        close.setClickable(true);
        close.setOnClickListener(v -> closeSheet());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = Ui.dp(this, 12);
        s.addView(close, clp);

        accept.setOnClickListener(v -> {
            list.removeView(row);
            s.removeAllViews();
            s.addView(Ui.text(this, "Offer sent", Ui.bodySemi(this), 26, LIME));
            TextView w = Ui.text(this, "Waiting for " + name + " to accept your offer.", Ui.body(this), 16, INK);
            w.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            s.addView(w);
            handler.postDelayed(this::closeSheet, 3500);
        });

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        dim.addView(s, lp);
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        sheet = dim;
        if (Ui.motionOn()) {
            s.setTranslationY(Ui.dp(this, 400));
            s.animate().translationY(0).setDuration(Ui.T_SIGN).setInterpolator(Ui.EASE).start();
        }
    }

    private View point(String letter, String place, int color) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
        TextView l = Ui.text(this, letter, Ui.bodySemi(this), 13, 0xFFFFFFFF);
        l.setGravity(Gravity.CENTER);
        l.setBackground(Ui.rounded(color, 12, this));
        r.addView(l, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
        TextView pv = Ui.text(this, place, Ui.body(this), 17, INK);
        pv.setPadding(Ui.dp(this, 10), 0, 0, 0);
        r.addView(pv, new LinearLayout.LayoutParams(0, -2, 1f));
        return r;
    }

    private void closeSheet() {
        if (sheet != null) {
            root.removeView(sheet);
            sheet = null;
        }
    }

    @Override public void onBackPressed() {
        if (sheet != null) closeSheet();
        else super.onBackPressed();
    }
}
