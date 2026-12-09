package com.rideez.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

/** Design tokens (see DESIGN.md) and small view helpers. */
public final class Ui {
    // palette
    public static final int TARMAC = 0xFF141516;
    public static final int ASPHALT = 0xFF1E2022;
    public static final int KERB = 0xFF2D3033;
    public static final int PAINT = 0xFFF2F2EE;
    public static final int DUST = 0xFF9AA0A6;   // muted text, AA on tarmac
    public static final int SIGN = 0xFF0E6B43;
    public static final int SIGN_DEEP = 0xFF0A5434;
    public static final int LANE = 0xFFF5B700;
    public static final int BRAKE = 0xFFE5484D;

    // motion
    public static final Interpolator EASE = new DecelerateInterpolator(2f);
    public static final long T_SMALL = 180, T_SIGN = 420, T_ROAD = 600;

    private static final Map<String, Typeface> FONTS = new HashMap<>();

    public static Typeface font(Context c, String file) {
        Typeface t = FONTS.get(file);
        if (t == null) {
            try {
                t = Typeface.createFromAsset(c.getAssets(), "fonts/" + file);
            } catch (Exception e) {
                t = Typeface.DEFAULT;
            }
            FONTS.put(file, t);
        }
        return t;
    }

    public static Typeface display(Context c) { return font(c, "BarlowCondensed-Bold.ttf"); }
    public static Typeface displaySemi(Context c) { return font(c, "BarlowCondensed-SemiBold.ttf"); }
    public static Typeface body(Context c) { return font(c, "Barlow-Regular.ttf"); }
    public static Typeface bodyMedium(Context c) { return font(c, "Barlow-Medium.ttf"); }
    public static Typeface bodySemi(Context c) { return font(c, "Barlow-SemiBold.ttf"); }
    public static Typeface mono(Context c) { return font(c, "IBMPlexMono-Regular.ttf"); }

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static boolean motionOn() {
        return Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
    }

    public static TextView text(Context c, String s, Typeface tf, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTypeface(tf);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Body copy: 16sp, 1.45 leading. */
    public static TextView body(Context c, String s, int color) {
        TextView t = text(c, s, body(c), 16, color);
        t.setLineSpacing(0, 1.45f);
        t.setIncludeFontPadding(true);
        return t;
    }

    /** Section heading: condensed, negative tracking. */
    public static TextView heading(Context c, String s) {
        TextView t = text(c, s, displaySemi(c), 26, PAINT);
        t.setLetterSpacing(-0.01f);
        return t;
    }

    public static GradientDrawable rounded(int fill, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static GradientDrawable outlined(int fill, int stroke, float strokeDp, float radiusDp, Context c) {
        GradientDrawable g = rounded(fill, radiusDp, c);
        g.setStroke(dp(c, strokeDp), stroke);
        return g;
    }

    public static Drawable ripple(Drawable content, int rippleColor) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        if (content instanceof GradientDrawable) {
            float[] r = null;
            try { r = ((GradientDrawable) content).getCornerRadii(); } catch (Exception ignored) {}
            if (r != null) mask.setCornerRadii(r);
            else if (Build.VERSION.SDK_INT >= 24) mask.setCornerRadius(((GradientDrawable) content).getCornerRadius());
        }
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    /** Press feedback in the motion verb: the control settles down like a pedal, then rolls back. */
    public static void pressable(View v) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(T_SMALL / 2).setInterpolator(EASE).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(T_SMALL).setInterpolator(EASE).start();
                    break;
            }
            return false;
        });
    }

    /** Pads a root view by the status bar, navigation bar and keyboard (edge-to-edge on Android 15). */
    public static void padForSystemBars(View root) {
        final int l0 = root.getPaddingLeft(), t0 = root.getPaddingTop(), r0 = root.getPaddingRight(), b0 = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(android.view.WindowInsets.Type.ime());
                top = bars.top; left = bars.left; right = bars.right;
                bottom = Math.max(bars.bottom, ime.bottom);
            } else {
                top = insets.getSystemWindowInsetTop(); bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft(); right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(l0 + left, t0 + top, r0 + right, b0 + bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    public static int alpha(int color, float a) {
        return (color & 0x00FFFFFF) | (Math.round(a * 255) << 24);
    }

    private Ui() {}
}
