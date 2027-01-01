package org.localscribe;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import java.util.Arrays;
import static org.localscribe.Design.*;

// The same full-width target starts and stops recording. Idle ornament is static.
// Only level samples drive the live display. No audio is kept by this view.
final class RecorderButton extends Button {
    private final float density = getResources().getDisplayMetrics().density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] levels = new int[32];
    private final StudioIcon mic, stop;
    private final GradientDrawable disc = new GradientDrawable();
    private final boolean compact;
    private final int radius, center;
    private boolean live;

    RecorderButton(Context context) {
        super(context);
        compact = getResources().getConfiguration().screenHeightDp < 580;
        radius = px(compact ? 25 : 42);
        center = radius + px(compact ? 5 : 18);
        mic = new StudioIcon(StudioIcon.Kind.MIC, Color.WHITE, px(compact ? 25 : 38));
        stop = new StudioIcon(StudioIcon.Kind.STOP, Color.WHITE, px(compact ? 28 : 40));
        disc.setShape(GradientDrawable.OVAL);
        disc.setOrientation(GradientDrawable.Orientation.TL_BR);
        paint.setStrokeCap(Paint.Cap.ROUND);
        setStateListAnimator(null);
        setAllCaps(false);
        setGravity(Gravity.CENTER);
        setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 16 : 21);
        setPadding(0, 2 * center + px(compact ? 0 : 5), 0, 0);
        setMinHeight(0);
        setMinimumHeight(0);
        setFocusable(true);
    }

    private int px(int dp) { return Math.round(dp * density); }

    void render(boolean recording) {
        if (live != recording) Arrays.fill(levels, 0);
        live = recording;
        setBackground(null);
        setTextColor(tone(getContext(), live ? RED : INK));
        setTypeface(Typeface.DEFAULT_BOLD);
        disc.setColors(live ? new int[]{0xffff6576, 0xffc52b42}
                : new int[]{0xff7a70ff, ACCENT, 0xff3936c6});
        invalidate();
    }

    void sample(int level) {
        if (!live) return;
        System.arraycopy(levels, 0, levels, 1, levels.length - 1);
        levels[0] = Math.min(100, Math.max(0, level));
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float x = getWidth() * .5f, y = center;
        int ink = tone(getContext(), live ? RED : JADE);
        paint.setColor(ink);
        int extra = px(compact ? 4 : 14);
        int bars = Math.min(levels.length, (int)((x - radius - extra - px(6)) / (6 * density)));
        paint.setStrokeWidth(3 * density);
        for (int i = 0; i < bars; i++) {
            float along = i / (float)bars;
            float dx = radius + extra + (6 * i + 6) * density;
            float level = live ? levels[i] * .01f
                    : (float)(.12 + .86 * Math.pow(Math.sin(i * .72 + .45), 2) * (1 - along));
            float half = (.6f + level * (compact ? 14 : 26)) * density;
            paint.setAlpha((int)((live ? 220 : 123) * (1 - .85 * along)));
            canvas.drawLine(x-dx, y-half, x-dx, y+half, paint);
            canvas.drawLine(x+dx, y-half, x+dx, y+half, paint);
        }
        paint.setAlpha(14);
        canvas.drawCircle(x,y,radius+extra,paint);
        paint.setAlpha(isFocused() || isPressed() ? 70 : 25);
        canvas.drawCircle(x,y,radius+extra*.5f,paint);
        canvas.save();
        canvas.translate(x,y);
        if (isPressed()) canvas.scale(.94f,.94f);
        disc.setBounds(-radius,-radius,radius,radius);
        disc.draw(canvas);
        StudioIcon glyph = live ? stop : mic;
        float offset = -glyph.getBounds().width() * .5f;
        canvas.translate(offset,offset);
        glyph.draw(canvas);
        canvas.restore();
        super.onDraw(canvas);
    }
}
