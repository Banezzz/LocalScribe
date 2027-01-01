package org.localscribe;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

// The typing surface is hidden while dictating. The parent owns a claimed
// stream so UP and CANCEL still arrive even when the space key disappears.
final class SpaceHold extends FrameLayout {
    private enum Mode { IDLE, WAITING, PREPARING, RECORDING, DRAIN }
    private final DictationKeyboard ime;
    private final int cancelDistance, slop;
    private Mode mode = Mode.IDLE;
    private float x, y;
    private long downTime;
    private boolean dispatchingDown;
    private final Runnable claim = this::claimIfCurrent;
    private final Runnable ready = this::startIfReady;
    private long deadline;

    SpaceHold(DictationKeyboard ime) {
        super(ime);
        this.ime = ime;
        float density = getResources().getDisplayMetrics().density;
        cancelDistance = Math.round(44 * density);
        slop = Math.min(Math.round(12 * density), ViewConfiguration.get(ime).getScaledTouchSlop());
        setSaveFromParentEnabled(false);
    }

    // Only the primary DOWN from the space key may schedule a recording.
    void arm() {
        if (!dispatchingDown || mode != Mode.IDLE) return;
        mode = Mode.WAITING;
        postDelayed(claim, Math.max(350, ViewConfiguration.getLongPressTimeout()));
    }

    boolean recording() { return mode == Mode.RECORDING; }

    void cancelPending() {
        if (mode == Mode.PREPARING) {
            abandon();
            ime.state("", 0);
        }
    }

    void abandon() {
        removeCallbacks(claim);
        removeCallbacks(ready);
        if (mode != Mode.IDLE) mode = Mode.DRAIN;
    }

    private void claimIfCurrent() {
        if (mode != Mode.WAITING || !isAttachedToWindow()) return;
        // Cancel the original space press before it could be released as a tap.
        mode = Mode.PREPARING;
        MotionEvent cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_CANCEL, x, y, 0);
        try { super.dispatchTouchEvent(cancel); }
        finally { cancel.recycle(); }
        deadline = SystemClock.uptimeMillis() + 2500;
        if (ime.mayHold() && Session.workerOccupied()) ime.state("正在准备，松手取消", 0);
        startIfReady();
    }

    // A cancelled inference may still be releasing its native stream. Only
    // the original held gesture can start a new one. Never enqueue recording.
    private void startIfReady() {
        if (mode != Mode.PREPARING) return;
        if (!isAttachedToWindow() || !ime.mayHold()) {
            abandon();
        } else if (SystemClock.uptimeMillis() >= deadline) {
            abandon();
            ime.state("语音仍在准备，请松手重试", 0);
        } else if (Session.workerOccupied()) {
            postDelayed(ready, 40);
        } else {
            mode = Mode.RECORDING;
            if (!ime.startSpaceHold()) mode = Mode.DRAIN;
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (recording()) ime.finishSpaceHold(true);
        abandon();
        mode = Mode.IDLE;
        super.onDetachedFromWindow();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (recording()) ime.finishSpaceHold(true);
            abandon();
            mode = Mode.IDLE;
            x = event.getX();
            y = event.getY();
            downTime = event.getDownTime();
            dispatchingDown = true;
            try { return super.dispatchTouchEvent(event); }
            finally { dispatchingDown = false; }
        }
        boolean up = action == MotionEvent.ACTION_UP;
        boolean cancel = action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1;
        if (mode == Mode.WAITING && (up || cancel || Math.abs(event.getX() - x) > slop
                || Math.abs(event.getY() - y) > slop)) {
            removeCallbacks(claim);
            mode = Mode.IDLE;
        }
        if (mode == Mode.IDLE) return super.dispatchTouchEvent(event);
        if (mode == Mode.PREPARING || recording()) {
            cancel |= y - event.getY() >= cancelDistance;
            for (int i = 0; i < event.getHistorySize(); i++)
                cancel |= y - event.getHistoricalY(i) >= cancelDistance;
            if (cancel || up) {
                if (recording()) {
                    mode = Mode.DRAIN;
                    ime.finishSpaceHold(cancel);
                } else cancelPending();
            }
        }
        if (up || action == MotionEvent.ACTION_CANCEL) mode = Mode.IDLE;
        return true;
    }
}
