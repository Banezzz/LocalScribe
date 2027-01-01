package org.localscribe;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.Button;

import static org.localscribe.Design.INK;
import static org.localscribe.Design.tone;

// Insets belong to the keycap, not the hit box. Every key owns the gaps
// around it, including when the keyboard is compact or the finger is gliding.
class ImeKey extends Button {
    enum Icon { GLOBE, GRID, SMILE, TUNE, MIC, STOP, LOCK, BACKSPACE, SHIFT, CAPS,
        LEFT, RIGHT, UP, DOWN, CLOSE, RETURN, BACK, UNDO }
    enum Face { LETTER, FUNCTION, ACTION, STOP, TOOL }

    private final float density;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private Icon icon;
    private int size;

    ImeKey(Context c) {
        super(c);
        density = getResources().getDisplayMetrics().density;
        setAllCaps(false);
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        setHorizontallyScrolling(false);
        setIncludeFontPadding(false);
        setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        setSaveEnabled(false);
        setMinWidth(0);
        setMinimumWidth(0);
        setMinHeight(0);
        setMinimumHeight(0);
        setStateListAnimator(null);
        setLetterSpacing(0);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStrokeWidth(1.85f);
    }

    private int dp(float v) { return Math.round(v * density); }

    static boolean dark(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    static int tray(Context c) { return dark(c) ? 0xff1B1C24 : 0xffE9EBF2; }
    static int letter(Context c) { return dark(c) ? 0xff393A46 : 0xffFFFFFF; }
    static int ripple(Context c) { return dark(c) ? 0x55C3C6FF : 0x334E4BD6; }

    private GradientDrawable shape(int color, float radius) {
        GradientDrawable cap = new GradientDrawable();
        cap.setCornerRadius(dp(radius));
        cap.setColor(color);
        return cap;
    }

    void face(Face face, boolean toolbar, boolean compact) {
        Context c = getContext();
        boolean plain = face == Face.TOOL;
        boolean solid = face == Face.ACTION || face == Face.STOP;
        int color;
        switch (face) {
            case LETTER: color = letter(c); break;
            case FUNCTION: color = dark(c) ? 0xff292B36 : 0xffD3D7E3; break;
            case ACTION: color = 0xff504CE0; break;
            case STOP: color = 0xffC12A43; break;
            default: color = 0;
        }
        setTextColor(solid ? -1 : tone(c, INK));
        setTypeface(face == Face.LETTER ? Typeface.DEFAULT : Typeface.create("sans-serif-medium", Typeface.NORMAL));
        float radius = toolbar ? 24 : 8;
        Drawable faceLayer = shape(color, radius);
        if (!toolbar && !plain) {
            LayerDrawable layers = new LayerDrawable(new Drawable[]{
                    shape(dark(c) ? 0xff090A11 : 0xffBBC0CE, radius), faceLayer});
            layers.setLayerInset(1, 0, 0, 0, dp(1));
            faceLayer = layers;
        }
        int x = dp(compact ? 1.5f : 2.25f), y = dp(compact ? 1.5f : toolbar ? 5 : 3);
        RippleDrawable feedback = new RippleDrawable(
                ColorStateList.valueOf(solid ? 0x55FFFFFF : ripple(c)), faceLayer, shape(-1, radius));
        setBackground(new InsetDrawable(feedback, x, y, x, y));
        symbol(null, 0);
    }

    // Keep native text layout, scaling and TalkBack labels. A leading symbol
    // follows the measured text so the pair stays centered on wide screens.
    void symbol(Icon next, int sideDp) {
        icon = next;
        size = dp(sideDp);
        int reserve = next != null && length() != 0 ? size + dp(4) : 0;
        setPadding(dp(3) + reserve, 0, dp(3), 0);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (icon == null) return;
        float width = length() == 0 || getLayout() == null ? 0 : getLayout().getLineWidth(0) + dp(4);
        float side = Math.min(size, Math.min(getWidth() - width, getHeight() - dp(6)));
        if (side <= 0) return;
        int saved = canvas.save();
        canvas.translate((getWidth() - width - side) * .5f, (getHeight() - side) * .5f);
        canvas.scale(side / 24f, side / 24f);
        pen.setColor(getCurrentTextColor());
        pen.setStyle(Paint.Style.STROKE);
        path.rewind();
        switch (icon) {
            case GLOBE:
                canvas.drawCircle(12, 12, 9.5f, pen);
                canvas.drawOval(8, 2.5f, 16, 21.5f, pen);
                canvas.drawLine(2.5f, 12, 21.5f, 12, pen);
                break;
            case GRID:
                for (int x = 3; x < 20; x += 11)
                    for (int y = 3; y < 20; y += 11)
                        canvas.drawRoundRect(x, y, x + 7, y + 7, 2, 2, pen);
                break;
            case SMILE:
                canvas.drawCircle(12, 12, 9.5f, pen);
                canvas.drawPoint(8.8f, 10, pen);
                canvas.drawPoint(15.2f, 10, pen);
                canvas.drawArc(7.8f, 8.5f, 16.2f, 16.5f, 28, 124, false, pen);
                break;
            case TUNE:
                for (int i = 0; i < 3; i++) {
                    int x = i == 1 ? 16 : 8, y = 5 + 7 * i;
                    canvas.drawCircle(x, y, 2, pen);
                    canvas.drawLine(3, y, x - 2, y, pen);
                    canvas.drawLine(x + 2, y, 21, y, pen);
                }
                break;
            case MIC:
                canvas.drawRoundRect(9, 2, 15, 15, 3, 3, pen);
                canvas.drawArc(5, 5, 19, 19, 0, 180, false, pen);
                canvas.drawLine(12, 19, 12, 22, pen);
                break;
            case STOP:
                pen.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(5, 5, 19, 19, 3, 3, pen);
                break;
            case LOCK:
                canvas.drawRoundRect(5, 10, 19, 21, 3, 3, pen);
                path.moveTo(8, 10); path.lineTo(8, 7);
                path.arcTo(8, 3, 16, 11, 180, 180, false);
                path.lineTo(16, 10);
                canvas.drawLine(12, 14, 12, 17, pen);
                break;
            case BACKSPACE:
                path.moveTo(2, 12); path.lineTo(8, 4.5f); path.lineTo(20, 4.5f);
                path.quadTo(22, 4.5f, 22, 6.5f); path.lineTo(22, 17.5f);
                path.quadTo(22, 19.5f, 20, 19.5f); path.lineTo(8, 19.5f); path.close();
                canvas.drawLine(11.5f, 9.5f, 16.5f, 14.5f, pen);
                canvas.drawLine(11.5f, 14.5f, 16.5f, 9.5f, pen);
                break;
            case SHIFT:
            case CAPS:
                boolean caps = icon == Icon.CAPS;
                path.moveTo(3, 12); path.lineTo(12, 3); path.lineTo(21, 12);
                path.lineTo(16, 12); path.lineTo(16, caps ? 17 : 20);
                path.lineTo(8, caps ? 17 : 20); path.lineTo(8, 12); path.close();
                if (caps) canvas.drawLine(8, 21, 16, 21, pen);
                break;
            case LEFT:
            case RIGHT:
            case UP:
            case DOWN:
                if (icon == Icon.RIGHT) canvas.rotate(180, 12, 12);
                if (icon == Icon.UP) canvas.rotate(90, 12, 12);
                if (icon == Icon.DOWN) canvas.rotate(-90, 12, 12);
                path.moveTo(15, 6); path.lineTo(9, 12); path.lineTo(15, 18);
                break;
            case BACK:
            case RETURN:
            case UNDO:
                path.moveTo(9, 7); path.lineTo(4, 12); path.lineTo(9, 17);
                path.moveTo(4, 12);
                if (icon == Icon.UNDO) path.quadTo(20, 10, 20, 18);
                else {
                    path.lineTo(18, 12);
                    if (icon == Icon.RETURN) {
                        path.quadTo(20, 12, 20, 10);
                        path.lineTo(20, 5);
                    }
                }
                break;
            case CLOSE:
                canvas.drawLine(6, 6, 18, 18, pen);
                canvas.drawLine(6, 18, 18, 6, pen);
                break;
        }
        canvas.drawPath(path, pen);
        canvas.restoreToCount(saved);
    }
}
