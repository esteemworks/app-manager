package io.github.esteemworks.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Rect;
import android.provider.Settings;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Text one reads on the TV: a privacy notice, licenses, a video's description, release notes. EsteemWorks.Kit,
 * {@code tv/STYLESHEET.md}, piece "Reading pane"; how an app takes it: {@code tv/pieces/README.md}.
 *
 * <p>Why it exists: text takes no focus, and a remote only moves the focus. A scroll view that holds nothing but text
 * never gets a key, so a text longer than its window could not be read to its end in any of the family's apps
 * (Leon, 08.12.2026). This pane is the one thing that holds the focus for its text, and only while the text is
 * longer than its window:
 *
 * <ul>
 *   <li>Down and Up scroll by a step: the last line one could read stands as the first after it. Page Down, Page Up
 *       and Space go by the same step, Home and End to the ends. At the end of the text Down, at its top Up, leave the
 *       pane like any other key, to what lies below or above (the head with its back button)</li>
 *   <li>Left and Right are never taken: they move the focus as everywhere</li>
 *   <li>A mouse wheel and a finger scroll it as any scroll view; a pane whose text fits takes no focus at all</li>
 *   <li>OK is the pane's click: an app that has links in its text sets {@link #setOnClickListener}</li>
 *   <li>With the focus it shows the calm plate (white veil 8 %, ring 62 % of 3 px); its track stays while it has the
 *       focus and fades after a second of rest otherwise; what runs past its edges fades into the glass</li>
 * </ul>
 *
 * <p>Copied unchanged into each app under {@code io/github/esteemworks/tv/}; a change is made here first, with its
 * test, and then copied again. Plain Java on the platform's views, no library, so Kotlin and Java apps take the same
 * file.
 */
public class ReadingPane extends ScrollView {
    /** The piece's version, raised with every change; each app's copy names it in its CHANGELOG. */
    public static final int VERSION = 1;

    /** The family's curve, cubic-bezier(0.23, 1, 0.32, 1): it only eases out (Motion). */
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.23f, 1f, 0.32f, 1f);
    /** GLIDE: rows, lists and the shelf move. */
    private static final int GLIDE_MS = 280;
    private static final int FOCUS_IN_MS = 140;
    private static final int FOCUS_OUT_MS = 100;
    private static final int TRACK_REST_MS = 1000;
    private static final int TRACK_FADE_MS = 300;

    private float k;
    // In design px; turned into screen px where they are used, so the order of the setters does not matter.
    private int edgeTopD = 56;
    private int edgeBottomD = 56;
    private int coverTopD;
    private int coverBottomD;
    private int trackInsetD = 22;
    private static final int RADIUS_D = 24;
    private int ink = Color.WHITE;
    private boolean focusLook = true;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private ValueAnimator glide;
    private int aim = -1;
    private float lit;
    private ValueAnimator light;
    private float shown;
    private ValueAnimator trackFade;
    private final Runnable rest = this::fadeTrack;

    public ReadingPane(Context context) {
        this(context, null);
    }

    public ReadingPane(Context context, AttributeSet attrs) {
        super(context, attrs);
        scale(context.getResources().getDisplayMetrics().widthPixels / 1920f);
        // The family's track instead of the platform's bar; no glow at the ends.
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(View.OVER_SCROLL_NEVER);
        // The pane is one thing for the remote: what lies inside it (a text view with links) never takes the focus.
        setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        setFocusable(false);
        setWillNotDraw(false);
    }

    /**
     * Design pixels to screen pixels, {@code screen width / 1920} by default. An app that measures its window
     * differently passes its own (Andito {@code S.f(1f)}, Laterna {@code TvHomeGlass.px(context, 1)}).
     */
    public ReadingPane scale(float designToScreen) {
        k = designToScreen;
        applyEdges();
        invalidate();
        return this;
    }

    private void applyEdges() {
        boolean on = edgeTopD > 0 || edgeBottomD > 0;
        setVerticalFadingEdgeEnabled(on);
        if (on) setFadingEdgeLength(Math.max(px(edgeTopD), px(edgeBottomD)));
    }

    /**
     * How far text fades into the glass at the top and the bottom, in design px; 56 by default ("Content never ends
     * at a cut"). 0 where the app draws the fade itself, then give that strip to {@link #covered}.
     */
    public ReadingPane edges(int top, int bottom) {
        edgeTopD = top;
        edgeBottomD = bottom;
        applyEdges();
        return this;
    }

    /** Strips at the top and the bottom that something else lies over (an app's own fade, a head): no line is read there. */
    public ReadingPane covered(int top, int bottom) {
        coverTopD = top;
        coverBottomD = bottom;
        return this;
    }

    /** The track's distance from the glass's inner end edge, in design px: 22 on a sheet, 16 in a menu. */
    public ReadingPane trackInset(int inset) {
        trackInsetD = inset;
        return this;
    }

    /** The color of text on this glass ({@code TEXT}): white on dark glass, {@code #282828} on Andito's light one. */
    public ReadingPane ink(int color) {
        ink = color;
        invalidate();
        return this;
    }

    /** Off only where the app shows the pane's focus in a way of its own. */
    public ReadingPane focusLook(boolean on) {
        focusLook = on;
        invalidate();
        return this;
    }

    private int px(int design) {
        return Math.round(design * k);
    }

    private int edgeTop() { return px(edgeTopD); }
    private int edgeBottom() { return px(edgeBottomD); }
    private int coverTop() { return px(coverTopD); }
    private int coverBottom() { return px(coverBottomD); }

    /** Whether the text is longer than the window: only then does the pane take the focus. */
    public boolean canScroll() {
        return end() > 0;
    }

    private int end() {
        View child = getChildCount() > 0 ? getChildAt(0) : null;
        if (child == null) return 0;
        return Math.max(0, child.getHeight() + getPaddingTop() + getPaddingBottom() - getHeight());
    }

    /** One step: the window less what fades or is covered at both ends and one line, so no line is skipped. */
    public int step() {
        int line = lineHeight();
        int seen = getHeight() - getPaddingTop() - getPaddingBottom()
                - Math.max(edgeTop(), coverTop()) - Math.max(edgeBottom(), coverBottom()) - line;
        return Math.max(line, seen);
    }

    private int lineHeight() {
        TextView text = firstText(this);
        return text != null && text.getLineHeight() > 0 ? text.getLineHeight() : px(40);
    }

    private static TextView firstText(View view) {
        if (view instanceof TextView) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = firstText(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        // The focus follows the text's length: a text that fits is plain text on the glass, nothing to reach.
        final boolean reach = canScroll();
        if (reach != isFocusable()) post(() -> {
            setFocusable(reach);
            if (!reach && hasFocus()) clearFocus();
        });
    }

    /** Where the pane stands, or is gliding to: steps pressed quickly add up instead of starting from the middle. */
    private int aim() {
        return glide != null && glide.isRunning() && aim >= 0 ? aim : getScrollY();
    }

    @Override
    public boolean executeKeyEvent(KeyEvent event) {
        int direction;
        boolean jump = false;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                direction = 1;
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
                direction = -1;
                break;
            case KeyEvent.KEYCODE_SPACE:
                direction = event.isShiftPressed() ? -1 : 1;
                break;
            case KeyEvent.KEYCODE_MOVE_HOME:
                direction = -1;
                jump = true;
                break;
            case KeyEvent.KEYCODE_MOVE_END:
                direction = 1;
                jump = true;
                break;
            default:
                // Left, Right, Back and the rest are not the pane's.
                return false;
        }
        int from = aim();
        int end = end();
        // At the edge the key is not taken, so the focus moves on: Up to the head, Down to what follows.
        if (direction > 0 ? from >= end : from <= 0) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int to = jump ? (direction > 0 ? end : 0) : from + direction * step();
            glideTo(Math.max(0, Math.min(end, to)));
        }
        return true;
    }

    private void glideTo(int y) {
        if (glide != null) glide.cancel();
        aim = y;
        long ms = realMs(GLIDE_MS);
        if (ms <= 0) {
            scrollTo(0, y);
            return;
        }
        glide = ValueAnimator.ofInt(getScrollY(), y);
        glide.setDuration(ms);
        glide.setInterpolator(EASE_OUT);
        glide.addUpdateListener(a -> scrollTo(0, (Integer) a.getAnimatedValue()));
        glide.start();
    }

    /**
     * Times are real times (Rules): Android multiplies every animator's time by its duration scale, so the pane
     * divides by it first. A scale of 0 means no motion and is obeyed.
     */
    private long realMs(int ms) {
        float scale = Settings.Global.getFloat(getContext().getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        return scale <= 0f ? 0 : Math.round(ms / scale);
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        if (light != null) light.cancel();
        long ms = realMs(gainFocus ? FOCUS_IN_MS : FOCUS_OUT_MS);
        float to = gainFocus ? 1f : 0f;
        if (gainFocus) wakeTrack(); else scheduleRest();
        if (ms <= 0) {
            lit = to;
            invalidate();
            return;
        }
        light = ValueAnimator.ofFloat(lit, to);
        light.setDuration(ms);
        light.setInterpolator(EASE_OUT);
        light.addUpdateListener(a -> {
            lit = (Float) a.getAnimatedValue();
            invalidate();
        });
        light.start();
    }

    @Override
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        if (t != oldt) {
            wakeTrack();
            scheduleRest();
        }
    }

    private void wakeTrack() {
        if (trackFade != null) trackFade.cancel();
        shown = 1f;
        invalidate();
    }

    private void scheduleRest() {
        removeCallbacks(rest);
        postDelayed(rest, TRACK_REST_MS);
    }

    private void fadeTrack() {
        // While the pane has the focus its track stays: it says that Down goes on.
        if (isFocused()) return;
        long ms = realMs(TRACK_FADE_MS);
        if (ms <= 0) {
            shown = 0f;
            invalidate();
            return;
        }
        trackFade = ValueAnimator.ofFloat(shown, 0f);
        trackFade.setDuration(ms);
        trackFade.setInterpolator(EASE_OUT);
        trackFade.addUpdateListener(a -> {
            shown = (Float) a.getAnimatedValue();
            invalidate();
        });
        trackFade.start();
    }

    /** Fades only while something lies past the edge, growing to their length over the first 24 px. */
    @Override
    protected float getTopFadingEdgeStrength() {
        if (edgeTopD <= 0 || getScrollY() <= 0) return 0f;
        return Math.min(1f, getScrollY() / (24f * k)) * edgeTop() / getVerticalFadingEdgeLength();
    }

    @Override
    protected float getBottomFadingEdgeStrength() {
        int past = end() - getScrollY();
        if (edgeBottomD <= 0 || past <= 0) return 0f;
        return Math.min(1f, past / (24f * k)) * edgeBottom() / getVerticalFadingEdgeLength();
    }

    @Override
    public void draw(Canvas canvas) {
        super.draw(canvas);
        // The canvas stands where the text is scrolled to; plate and track belong to the window.
        canvas.save();
        canvas.translate(getScrollX(), getScrollY());
        if (focusLook && lit > 0f) drawCalmPlate(canvas);
        if (shown > 0f && canScroll()) drawTrack(canvas);
        canvas.restore();
    }

    /** The calm plate of wide fields (Focus): an even veil and an even ring, no light from above. */
    private void drawCalmPlate(Canvas canvas) {
        float ring = 3f * k;
        box.set(ring / 2, ring / 2, getWidth() - ring / 2, getHeight() - ring / 2);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(ink, 0.08f * lit));
        canvas.drawRoundRect(box, px(RADIUS_D), px(RADIUS_D), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(ring);
        paint.setColor(withAlpha(ink, 0.62f * lit));
        canvas.drawRoundRect(box, px(RADIUS_D), px(RADIUS_D), paint);
        paint.setStyle(Paint.Style.FILL);
    }

    /** Scroll track: 4 wide, from 44 below the top to clear of the lower fade, track 12 %, grip 55 %, at least 48 long. */
    private void drawTrack(Canvas canvas) {
        int content = getChildAt(0).getHeight() + getPaddingTop() + getPaddingBottom();
        float w = 4f * k;
        float x = getWidth() - px(trackInsetD) - w;
        float from = 44f * k;
        float to = getHeight() - Math.max(Math.max(edgeBottom(), coverBottom()), 24f * k);
        if (to - from < 96f * k) return;
        float r = w / 2;
        paint.setColor(withAlpha(ink, 0x1F / 255f * shown));
        box.set(x, from, x + w, to);
        canvas.drawRoundRect(box, r, r, paint);
        float span = to - from;
        float grip = Math.max(48f * k, span * getHeight() / content);
        float at = from + (span - grip) * getScrollY() / Math.max(1, end());
        paint.setColor(withAlpha(ink, 0x8C / 255f * shown));
        box.set(x, at, x + w, at + grip);
        canvas.drawRoundRect(box, r, r, paint);
    }

    private static int withAlpha(int color, float alpha) {
        return Color.argb(Math.round(255 * Math.max(0f, Math.min(1f, alpha))), Color.red(color), Color.green(color), Color.blue(color));
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(rest);
        if (glide != null) glide.cancel();
        if (light != null) light.cancel();
        if (trackFade != null) trackFade.cancel();
        super.onDetachedFromWindow();
    }
}
