package com.rideez.app;

import android.animation.TimeAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.AccelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Custom views that carry the concept: the sign, the road, and the controls. */
final class Widgets {
    private Widgets() {}

    // =====================================================================
    /** Green direction sign with the destination. Flips to a yellow face on a match. */
    static final class SignView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path arrowPath = new Path();

        private String top = "InDrive rides to", main = "Wah Cantt", sub = "";
        private boolean matchFace = false;
        private final float d;

        SignView(Context c) {
            super(c);
            d = getResources().getDisplayMetrics().density;
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(3 * d);
            small.setTypeface(Ui.bodyMedium(c));
            small.setTextSize(15 * getResources().getDisplayMetrics().scaledDensity);
            big.setTypeface(Ui.display(c));
            big.setLetterSpacing(-0.01f);
            arrow.setStyle(Paint.Style.FILL);
            setCameraDistance(8000 * d);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        void setSign(String top, String main, String sub) {
            this.top = top; this.main = main; this.sub = sub == null ? "" : sub;
            setContentDescription(top + " " + main + ". " + this.sub);
            invalidate();
        }

        /** Flip around the X axis, swapping content at the edge-on moment. */
        void flipTo(boolean toMatch, String top, String main, String sub) {
            if (!Ui.motionOn() || getWidth() == 0) {
                matchFace = toMatch; setSign(top, main, sub); return;
            }
            animate().cancel();
            animate().rotationX(-90).setDuration(Ui.T_SIGN / 2).setInterpolator(new AccelerateInterpolator(1.6f))
                    .withEndAction(() -> {
                        matchFace = toMatch;
                        setSign(top, main, sub);
                        setRotationX(90);
                        animate().rotationX(0).setDuration(Ui.T_SIGN).setInterpolator(Ui.EASE).start();
                    }).start();
        }

        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            setMeasuredDimension(width, Math.round(Math.min(width * 0.56f, 230 * d)));
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            int bg = matchFace ? Ui.LANE : Ui.SIGN;
            int ink = matchFace ? Ui.TARMAC : Ui.PAINT;
            fill.setColor(bg);
            r.set(0, 0, w, h);
            c.drawRoundRect(r, 16 * d, 16 * d, fill);
            border.setColor(ink);
            float in = 7 * d;
            r.set(in, in, w - in, h - in);
            c.drawRoundRect(r, 11 * d, 11 * d, border);

            float pad = 22 * d;
            // arrow (straight ahead), right side
            float aw = Math.min(h * 0.22f, 46 * d); // sits in the top band, clear of the big name
            float ax = w - pad - aw, ay = pad + 4 * d;
            arrowPath.reset();
            arrowPath.moveTo(ax + aw / 2, ay);
            arrowPath.lineTo(ax + aw, ay + aw * 0.55f);
            arrowPath.lineTo(ax + aw * 0.66f, ay + aw * 0.55f);
            arrowPath.lineTo(ax + aw * 0.66f, ay + aw * 1.25f);
            arrowPath.lineTo(ax + aw * 0.34f, ay + aw * 1.25f);
            arrowPath.lineTo(ax + aw * 0.34f, ay + aw * 0.55f);
            arrowPath.lineTo(ax, ay + aw * 0.55f);
            arrowPath.close();
            arrow.setColor(ink);
            c.drawPath(arrowPath, arrow);

            small.setColor(Ui.alpha(ink, 0.82f));
            c.drawText(top, pad, pad + small.getTextSize(), small);

            // fit destination text: full width, and its cap height stays under the arrow
            float maxW = w - pad * 2;
            float baseline = h - pad - (sub.isEmpty() ? 0 : small.getTextSize() + 8 * d);
            float arrowBottom = ay + aw * 1.25f;
            float size = Math.min(Math.min(h * 0.40f, 84 * d), (baseline - arrowBottom - 6 * d) / 0.72f);
            big.setTextSize(size);
            while (big.measureText(main) > maxW && size > 22 * d) {
                size -= 2 * d;
                big.setTextSize(size);
            }
            big.setColor(ink);
            c.drawText(main, pad - size * 0.03f, baseline, big);
            if (!sub.isEmpty()) {
                c.drawText(sub, pad, h - pad, small);
            }
        }
    }

    // =====================================================================
    /** Perspective road. Lane dashes and kilometre stones roll toward you while watching. */
    static final class RoadView extends View {
        private final Paint asphalt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lane = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stone = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stoneTop = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fade = new Paint();
        private final Path path = new Path();
        private final RectF rr = new RectF();
        private final float d;

        private float phase = 0f, speed = 0f;
        private TimeAnimator ticker;
        private ValueAnimator speedAnim;
        private static final int DASHES = 7;

        RoadView(Context c) {
            super(c);
            d = getResources().getDisplayMetrics().density;
            asphalt.setColor(Ui.ASPHALT);
            edge.setColor(Ui.alpha(Ui.PAINT, 0.55f));
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(2 * d);
            lane.setColor(Ui.LANE);
            stone.setColor(Ui.PAINT);
            stoneTop.setColor(Ui.LANE);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        /** Watching = rolling. Eases up/down over T_ROAD. */
        void setRolling(boolean on) {
            float target = on ? 1f : 0f;
            if (!Ui.motionOn()) { speed = 0f; stopTicker(); invalidate(); return; }
            if (speedAnim != null) speedAnim.cancel();
            if (on) startTicker();
            speedAnim = ValueAnimator.ofFloat(speed, target);
            speedAnim.setDuration(on ? Ui.T_ROAD : Ui.T_ROAD * 2);
            speedAnim.setInterpolator(Ui.EASE);
            speedAnim.addUpdateListener(a -> speed = (float) a.getAnimatedValue());
            speedAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    if (speed <= 0.001f) stopTicker();
                }
            });
            speedAnim.start();
        }

        private void startTicker() {
            if (ticker != null) return;
            ticker = new TimeAnimator();
            ticker.setTimeListener((anim, total, dt) -> {
                // one dash spacing every 600 ms at full speed
                phase = (phase + speed * dt / 600f / DASHES) % 1f;
                invalidate();
            });
            ticker.start();
        }

        private void stopTicker() {
            if (ticker != null) { ticker.cancel(); ticker = null; }
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            stopTicker();
            if (speedAnim != null) speedAnim.cancel();
        }

        @Override protected void onVisibilityChanged(View v, int vis) {
            super.onVisibilityChanged(v, vis);
            if (vis != VISIBLE) stopTicker();
            else if (speed > 0.001f) startTicker();
        }

        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            setMeasuredDimension(width, Math.round(150 * d));
        }

        private float halfWidthAt(float y, float h, float w) {
            float t = y / h;
            return w * (0.07f + 0.55f * t);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2f;
            // road surface
            path.reset();
            path.moveTo(cx - halfWidthAt(0, h, w), 0);
            path.lineTo(cx + halfWidthAt(0, h, w), 0);
            path.lineTo(cx + halfWidthAt(h, h, w), h);
            path.lineTo(cx - halfWidthAt(h, h, w), h);
            path.close();
            c.drawPath(path, asphalt);
            c.drawLine(cx - halfWidthAt(0, h, w) * 0.92f, 0, cx - halfWidthAt(h, h, w) * 0.92f, h, edge);
            c.drawLine(cx + halfWidthAt(0, h, w) * 0.92f, 0, cx + halfWidthAt(h, h, w) * 0.92f, h, edge);

            // centre dashes, perspective-spaced (y = h * u^2)
            for (int i = 0; i < DASHES; i++) {
                float u0 = ((i + phase * DASHES) % DASHES) / DASHES;
                float u1 = u0 + 0.5f / DASHES;
                float y0 = h * u0 * u0, y1 = Math.min(h, h * u1 * u1);
                float w0 = halfWidthAt(y0, h, w) * 0.035f, w1 = halfWidthAt(y1, h, w) * 0.035f;
                path.reset();
                path.moveTo(cx - w0, y0); path.lineTo(cx + w0, y0);
                path.lineTo(cx + w1, y1); path.lineTo(cx - w1, y1);
                path.close();
                c.drawPath(path, lane);
            }

            // kilometre stones on both verges (white with a yellow cap, as on Pakistani highways)
            for (int i = 0; i < 3; i++) {
                float u = ((i + phase * 3 * 1.0f) % 3) / 3f;
                float y = h * u * u;
                float s = 4 * d + 14 * d * u;
                float off = halfWidthAt(y, h, w) * 1.12f;
                for (int side = -1; side <= 1; side += 2) {
                    float x = cx + side * off;
                    rr.set(x - s * 0.35f, y - s, x + s * 0.35f, y);
                    c.drawRoundRect(rr, s * 0.35f, s * 0.35f, stone);
                    rr.set(x - s * 0.35f, y - s, x + s * 0.35f, y - s * 0.55f);
                    c.drawRoundRect(rr, s * 0.35f, s * 0.35f, stoneTop);
                }
            }

            // horizon haze
            c.drawRect(0, 0, w, h * 0.45f, fade);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            fade.setShader(new LinearGradient(0, 0, 0, h * 0.45f, Ui.TARMAC, Ui.alpha(Ui.TARMAC, 0f), Shader.TileMode.CLAMP));
        }
    }

    // =====================================================================
    /** Round knob on the Start/Stop bar: a play triangle when stopped, a stop square when running. */
    static final class KnobView extends View {
        private final Paint circle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tri = new Path();
        private final RectF sq = new RectF();
        private boolean running;

        KnobView(Context c) {
            super(c);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setRunning(boolean r) {
            if (r == running && isLaidOut()) return;
            running = r;
            if (Ui.motionOn() && isLaidOut()) {
                setRotation(-90);
                animate().rotation(0).setDuration(Ui.T_SIGN).setInterpolator(Ui.EASE).start();
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2, r = Math.min(w, h) / 2;
            circle.setColor(running ? Ui.BRAKE : Ui.TARMAC);
            c.drawCircle(cx, cy, r, circle);
            glyph.setColor(running ? Ui.PAINT : Ui.LANE);
            if (running) {
                float s = r * 0.42f;
                sq.set(cx - s, cy - s, cx + s, cy + s);
                c.drawRoundRect(sq, s * 0.2f, s * 0.2f, glyph);
            } else {
                float s = r * 0.5f;
                tri.reset();
                tri.moveTo(cx - s * 0.6f, cy - s);
                tri.lineTo(cx + s, cy);
                tri.lineTo(cx - s * 0.6f, cy + s);
                tri.close();
                c.drawPath(tri, glyph);
            }
        }
    }

    // =====================================================================
    /** Pill switch: kerb grey when off, lane yellow when on. */
    static final class PillSwitch extends View {
        interface OnChange { void changed(boolean on); }

        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float d;
        private boolean on;
        private float pos; // 0..1
        private OnChange listener;

        PillSwitch(Context c, boolean initial) {
            super(c);
            d = getResources().getDisplayMetrics().density;
            on = initial; pos = on ? 1 : 0;
            setClickable(true);
            setFocusable(true);
            setOnClickListener(v -> setOn(!on, true));
        }

        void setListener(OnChange l) { listener = l; }
        boolean isOn() { return on; }

        void setOn(boolean v, boolean fromUser) {
            if (v == on) return;
            on = v;
            if (fromUser) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            if (Ui.motionOn()) {
                ValueAnimator a = ValueAnimator.ofFloat(pos, on ? 1 : 0);
                a.setDuration(Ui.T_SMALL);
                a.setInterpolator(Ui.EASE);
                a.addUpdateListener(x -> { pos = (float) x.getAnimatedValue(); invalidate(); });
                a.start();
            } else { pos = on ? 1 : 0; invalidate(); }
            sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
            if (fromUser && listener != null) listener.changed(on);
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(Math.round(52 * d), Math.round(32 * d));
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            int col = blend(Ui.KERB, Ui.LANE, pos);
            track.setColor(col);
            r.set(0, 0, w, h);
            c.drawRoundRect(r, h / 2, h / 2, track);
            float rad = h / 2 - 4 * d;
            float x = h / 2 + (w - h) * pos;
            thumb.setColor(blend(Ui.DUST, Ui.TARMAC, pos));
            c.drawCircle(x, h / 2, rad, thumb);
            if (isFocused()) {
                track.setStyle(Paint.Style.STROKE);
                track.setStrokeWidth(2 * d);
                track.setColor(Ui.PAINT);
                r.inset(-3 * d, -3 * d);
                c.drawRoundRect(r, h / 2 + 3 * d, h / 2 + 3 * d, track);
                track.setStyle(Paint.Style.FILL);
            }
        }

        @Override protected void onFocusChanged(boolean f, int dir, android.graphics.Rect prev) {
            super.onFocusChanged(f, dir, prev);
            invalidate();
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Switch");
            info.setCheckable(true);
            info.setChecked(on);
        }

        static int blend(int a, int b, float t) {
            int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
            int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
            return 0xFF000000 | (Math.round(ar + (br - ar) * t) << 16) | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
        }
    }

    // =====================================================================
    /** Wrapping row for chips. */
    static final class FlowLayout extends ViewGroup {
        private final int gap;

        FlowLayout(Context c) {
            super(c);
            gap = Ui.dp(c, 8);
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int maxW = MeasureSpec.getSize(wSpec) - getPaddingLeft() - getPaddingRight();
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                if (ch.getVisibility() == GONE) continue;
                ch.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED);
                if (x > 0 && x + ch.getMeasuredWidth() > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                x += ch.getMeasuredWidth() + gap;
                rowH = Math.max(rowH, ch.getMeasuredHeight());
            }
            setMeasuredDimension(MeasureSpec.getSize(wSpec), y + rowH + getPaddingTop() + getPaddingBottom());
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int maxW = r - l - getPaddingLeft() - getPaddingRight();
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                if (ch.getVisibility() == GONE) continue;
                int cw = ch.getMeasuredWidth(), chh = ch.getMeasuredHeight();
                if (x > 0 && x + cw > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                ch.layout(getPaddingLeft() + x, getPaddingTop() + y, getPaddingLeft() + x + cw, getPaddingTop() + y + chh);
                x += cw + gap;
                rowH = Math.max(rowH, chh);
            }
        }
    }

    // =====================================================================
    /** Segmented control: one choice, the chosen segment is painted lane yellow. */
    static final class Segmented extends LinearLayout {
        interface OnPick { void picked(int index); }

        private final TextView[] segs;
        private int selected;

        Segmented(Context c, List<String> labels, int initial, OnPick onPick) {
            super(c);
            setOrientation(HORIZONTAL);
            int p = Ui.dp(c, 4);
            setPadding(p, p, p, p);
            setBackground(Ui.rounded(Ui.ASPHALT, 14, c));
            segs = new TextView[labels.size()];
            for (int i = 0; i < labels.size(); i++) {
                final int idx = i;
                TextView t = Ui.text(c, labels.get(i), Ui.bodySemi(c), 15, Ui.DUST);
                t.setGravity(Gravity.CENTER);
                t.setMinHeight(Ui.dp(c, 44));
                t.setClickable(true);
                t.setFocusable(true);
                t.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    select(idx);
                    onPick.picked(idx);
                });
                addView(t, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
                segs[i] = t;
            }
            select(initial);
        }

        void select(int idx) {
            selected = idx;
            for (int i = 0; i < segs.length; i++) {
                boolean s = i == idx;
                segs[i].setTextColor(s ? Ui.TARMAC : Ui.DUST);
                segs[i].setBackground(s ? Ui.rounded(Ui.LANE, 11, getContext())
                        : Ui.ripple(Ui.rounded(0x00000000, 11, getContext()), Ui.alpha(Ui.PAINT, 0.12f)));
                segs[i].setSelected(s);
                if (s && Ui.motionOn()) {
                    segs[i].setScaleX(0.96f);
                    segs[i].setScaleY(0.96f);
                    segs[i].animate().scaleX(1).scaleY(1).setDuration(Ui.T_SMALL).setInterpolator(Ui.EASE).start();
                }
            }
        }
    }
}
