package org.localscribe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import java.util.Arrays;

// One bar per microphone meter callback. No PCM or fabricated idle animation.
final class ImeLevel extends View {
    private final int[] levels = new int[24];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    ImeLevel(Context context) {
        super(context);
        paint.setColor(Design.tone(context, Design.RED));
        paint.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void reset() {
        Arrays.fill(levels, 0);
        invalidate();
    }

    void sample(int peak) {
        System.arraycopy(levels, 1, levels, 0, levels.length - 1);
        levels[levels.length - 1] = Math.min(100, Math.max(0, peak));
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float step = getWidth() / (float) levels.length;
        float center = getHeight() / 2f;
        paint.setStrokeWidth(step * .57f);
        for (int i = 0; i < levels.length; i++) {
            float x = step * (i + .5f);
            float h = Math.max(.5f, levels[i] * center / 115f);
            canvas.drawLine(x, center - h, x, center + h, paint);
        }
    }
}
