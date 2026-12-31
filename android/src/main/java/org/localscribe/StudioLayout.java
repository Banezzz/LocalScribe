package org.localscribe;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;
import static org.localscribe.Design.*;

// Three persistent scroll positions keep unsaved edits in memory when switching sections.
final class StudioLayout {
    static final int HOME = 0, MODELS = 1, SETTINGS = 2;
    private static final String[] TITLES = {"听写", "模型", "偏好"};
    final Design window, dock;
    final Design[] pages = new Design[3];
    private final ScrollView[] scrolls = new ScrollView[3];
    private final Button[] tabs = new Button[3];
    private final LinearLayout nav;
    private final TextView brand;
    private final LinearLayout header;
    int index;

    StudioLayout(Studio studio, IntConsumer changePage) {
        window = new Design(studio, 0, PAPER);
        window.setFocusableInTouchMode(true);
        window.requestFocus();
        header = window.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(window.px(18), 0, window.px(18), 0);
        brand = new TextView(studio);
        brand.setTextSize(21);
        brand.setTextColor(tone(studio, INK));
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setCompoundDrawablesRelative(new Mark(3, tone(studio, JADE), window.px(26)), null, null, null);
        brand.setCompoundDrawablePadding(window.px(8));
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        TextView edition = new TextView(studio);
        edition.setText(Transport.AVAILABLE ? "Connect" : "离线版");
        edition.setTextSize(13);
        edition.setTextColor(tone(studio, JADE));
        edition.setBackground(window.shape(tone(studio, FOAM), 14));
        edition.setPadding(window.px(11), window.px(5), window.px(11), window.px(5));
        header.addView(edition);
        dock = window.add(new Design(studio, 12, -1), 10);
        LinearLayout.LayoutParams margins = (LinearLayout.LayoutParams) dock.getLayoutParams();
        margins.leftMargin = margins.rightMargin = window.px(14);
        FrameLayout body = new FrameLayout(studio);
        window.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        nav = window.add(new LinearLayout(studio), 0);
        nav.setBackgroundColor(tone(studio, -1));
        nav.setPadding(window.px(8), window.px(5), window.px(8), window.px(5));
        for (int i = 0; i < tabs.length; i++) {
            int target = i;
            scrolls[i] = new ScrollView(studio);
            scrolls[i].setFillViewport(true);
            pages[i] = new Design(studio, 14, PAPER);
            scrolls[i].addView(pages[i]);
            body.addView(scrolls[i], new FrameLayout.LayoutParams(-1, -1));
            tabs[i] = window.button(nav, TITLES[i], false, () -> changePage.accept(target));
            tabs[i].setTextSize(13);
            tabs[i].setCompoundDrawablePadding(window.px(2));
        }
        window.setOnApplyWindowInsetsListener((view, insets) -> {
            int l, t, r, b;
            boolean keyboard;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                int mask = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
                Insets area = insets.getInsets(mask | WindowInsets.Type.ime());
                l = area.left; t = area.top; r = area.right; b = area.bottom;
                keyboard = insets.isVisible(WindowInsets.Type.ime());
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
                keyboard = b > window.px(100);
            }
            view.setPadding(l, t, r, b);
            boolean compact = keyboard || studio.getResources().getConfiguration().screenHeightDp < 420;
            header.setVisibility(compact ? View.GONE : View.VISIBLE);
            nav.setVisibility(keyboard ? View.GONE : View.VISIBLE);
            return insets;
        });
        show(HOME);
    }

    void show(int section) {
        index = section;
        brand.setText(section == HOME ? "LocalScribe" : TITLES[section]);
        for (int i = 0; i < tabs.length; i++) {
            boolean current = i == section;
            scrolls[i].setVisibility(current ? View.VISIBLE : View.GONE);
            tabs[i].setSelected(current);
            int color = tone(window.getContext(), current ? JADE : MUTE);
            tabs[i].setTextColor(color);
            tabs[i].setBackground(window.shape(tone(window.getContext(), current ? FOAM : -1), 18));
            tabs[i].setCompoundDrawables(null, new Mark(i, color, window.px(21)), null, null);
        }
    }

    void lock(boolean locked) {
        for (Button tab : tabs) {
            tab.setEnabled(!locked);
            tab.setAlpha(locked && !tab.isSelected() ? .45f : 1f);
        }
    }

    void top() {
        ScrollView scroll = scrolls[index];
        scroll.post(() -> scroll.scrollTo(0, 0));
    }

    void reveal(View item) {
        ScrollView scroll = scrolls[index];
        scroll.post(() -> scroll.smoothScrollTo(0, item.getTop()));
    }

    private static final class Mark extends Drawable {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int kind;

        Mark(int kind, int color, int size) {
            this.kind = kind;
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeWidth(2);
            pen.setColor(color);
            setBounds(0, 0, size, size);
        }

        @Override public void draw(Canvas canvas) {
            canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
            if (kind == HOME) {
                canvas.drawRoundRect(9, 2, 15, 15, 3, 3, pen);
                canvas.drawArc(5, 5, 19, 19, 0, 180, false, pen);
                canvas.drawLine(12, 19, 12, 22, pen);
            } else if (kind == MODELS) {
                canvas.drawLines(new float[]{2,8,12,3, 12,3,22,8, 22,8,12,13, 12,13,2,8,
                        2,12,12,17, 12,17,22,12, 2,16,12,21, 12,21,22,16}, pen);
            } else if (kind == SETTINGS) {
                for (int i = 0; i < 3; i++) {
                    int x = i == 1 ? 16 : 8, y = 5 + 7 * i;
                    canvas.drawCircle(x, y, 2, pen);
                    canvas.drawLine(3, y, x - 2, y, pen);
                    canvas.drawLine(x + 2, y, 21, y, pen);
                }
            } else {
                pen.setStrokeWidth(3);
                canvas.drawLines(new float[]{2,10,2,14, 7,6,7,18, 12,2,12,22, 17,8,17,16, 22,10,22,14}, pen);
            }
            canvas.restore();
        }
        @Override public void setAlpha(int value) { pen.setAlpha(value); }
        @Override public void setColorFilter(ColorFilter value) { pen.setColorFilter(value); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
