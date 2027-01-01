package org.localscribe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

final class TypingPad extends View {
    private final TypingSession typing;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private TypingInk.Stroke active;

    TypingPad(Context context, TypingSession typing) {
        super(context);
        this.typing = typing;
        density = getResources().getDisplayMetrics().density;
        setContentDescription("手写区，按笔顺书写一个汉字");
        setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        setSaveEnabled(false);
        setBackgroundColor(Design.tone(context, -1));
        pen.setStrokeCap(Paint.Cap.ROUND);
    }

    void resetTouch() {
        active = null;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        pen.setColor(Design.tone(getContext(), Design.FOAM));
        pen.setStrokeWidth(density);
        canvas.drawLine(0, h / 2f, w, h / 2f, pen);
        canvas.drawLine(w / 2f, 0, w / 2f, h, pen);
        pen.setColor(Design.tone(getContext(), Design.INK));
        pen.setStrokeWidth(3 * density);
        for (int i = 0; i < typing.ink.size(); i++) {
            TypingInk.Stroke line = typing.ink.get(i);
            canvas.drawPoint(line.x(0) * w, line.y(0) * h, pen);
            for (int j = 1; j < line.size(); j++)
                canvas.drawLine(line.x(j - 1) * w, line.y(j - 1) * h,
                        line.x(j) * w, line.y(j) * h, pen);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1 || !typing.active()) {
            if (active != null) typing.abort();
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            active = typing.beginStroke(event.getX() / getWidth(), event.getY() / getHeight());
        } else if (active != null) {
            for (int i = 0; i < event.getHistorySize(); i++)
                active.add(event.getHistoricalX(i) / getWidth(), event.getHistoricalY(i) / getHeight());
            active.add(event.getX() / getWidth(), event.getY() / getHeight());
            if (action == MotionEvent.ACTION_UP) {
                active = null;
                typing.readInk();
            }
        }
        invalidate();
        return true;
    }
}
