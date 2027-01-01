package org.localscribe;

import android.graphics.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;
import static org.localscribe.Design.*;
import static org.localscribe.StudioIcon.Kind;

// Preserve draft views, focus targets and each tab's own scroll position.
final class StudioLayout {
    static final int HOME = 0, KEYBOARD = 1, MODELS = 2, SETTINGS = 3;
    private static final String[] TITLES = {"听写", "键盘", "模型", "设置"};
    private static final Kind[] ICONS = {Kind.MIC, Kind.KEYS, Kind.MODEL, Kind.SETTINGS};
    final Design window, dock;
    final Design[] pages = new Design[TITLES.length];
    private final ScrollView[] scrolls = new ScrollView[TITLES.length];
    private final Button[] tabs = new Button[TITLES.length];
    private final LinearLayout nav, header;
    private final TextView brand;
    private boolean editing, dockNeeded, locked;
    int index;

    StudioLayout(Studio studio, IntConsumer changePage) {
        window = new Design(studio, 0, PAPER);
        window.setFocusableInTouchMode(true);
        window.requestFocus();
        header = window.add(new LinearLayout(studio), 0);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(window.px(20),window.px(13),window.px(20),window.px(10));
        brand = new TextView(studio);
        brand.setTextColor(tone(studio, INK));
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setCompoundDrawablePadding(window.px(9));
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        TextView edition = new TextView(studio);
        edition.setText("本机处理");
        edition.setTextSize(13);
        edition.setTextColor(tone(studio, GOOD));
        edition.setCompoundDrawablesRelative(icon(Kind.SHIELD, GOOD, 16),null,null,null);
        edition.setCompoundDrawablePadding(window.px(4));
        header.addView(edition);
        dock = window.add(new Design(studio, 0, PAPER), 0);
        dock.setPadding(window.px(20),window.px(4),window.px(20),0);
        FrameLayout body = new FrameLayout(studio);
        window.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        nav = window.add(new LinearLayout(studio), 0);
        nav.setBackgroundColor(tone(studio,-1));
        nav.setPadding(window.px(6), window.px(5), window.px(6), window.px(5));
        for (int i = 0; i < tabs.length; i++) {
            int target = i;
            scrolls[i] = new ScrollView(studio);
            scrolls[i].setFillViewport(true);
            scrolls[i].setVerticalScrollBarEnabled(false);
            pages[i] = new Design(studio, 0, PAPER);
            pages[i].setPadding(window.px(16),window.px(10),window.px(16),window.px(24));
            scrolls[i].addView(pages[i]);
            body.addView(scrolls[i], new FrameLayout.LayoutParams(-1, -1));
            tabs[i] = window.button(nav,TITLES[i],false,() -> changePage.accept(target));
            tabs[i].setTextSize(12);
            tabs[i].setCompoundDrawablePadding(window.px(3));
            tabs[i].setPadding(0,window.px(5),0,window.px(5));
            tabs[i].setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
            selectable(tabs[i]);
        }
        window.setOnApplyWindowInsetsListener((view, insets) -> {
            int l, t, r, b;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                int mask = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
                Insets area = insets.getInsets(mask | WindowInsets.Type.ime());
                l = area.left; t = area.top; r = area.right; b = area.bottom;
                editing = insets.isVisible(WindowInsets.Type.ime());
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
                editing = b > window.px(100);
            }
            int gutter = Math.max(0, (view.getWidth() - l - r - window.px(660))/2);
            view.setPadding(l+gutter, t, r+gutter, b);
            updateChrome();
            return insets;
        });
        show(HOME);
    }

    StudioIcon icon(Kind kind, int color, int size) {
        return new StudioIcon(kind,tone(window.getContext(),color),window.px(size));
    }

    void show(int section) {
        index = section;
        brand.setText(section == HOME ? "LocalScribe" : TITLES[section]);
        brand.setTextSize(section == HOME ? 21 : 25);
        brand.setCompoundDrawablesRelative(section == HOME ? icon(Kind.LOGO, ACCENT, 30) : null,null,null,null);
        for (int i = 0; i < tabs.length; i++) {
            boolean current = i == section;
            scrolls[i].setVisibility(current ? View.VISIBLE : View.GONE);
            tabs[i].setSelected(current);
            int color = current ? JADE : MUTE;
            tabs[i].setTextColor(tone(window.getContext(),color));
            tabs[i].setTypeface(current ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabs[i].setCompoundDrawables(null, icon(ICONS[i],color,23), null, null);
        }
    }

    private void updateChrome() {
        boolean compact = window.getResources().getConfiguration().screenHeightDp < 510;
        header.setVisibility(editing || compact ? View.GONE : View.VISIBLE);
        nav.setVisibility(editing ? View.GONE : View.VISIBLE);
        dock.setVisibility(dockNeeded && (!editing || locked) ? View.VISIBLE : View.GONE);
    }

    void update(boolean locked, boolean dockNeeded) {
        this.locked = locked;
        this.dockNeeded = dockNeeded;
        updateChrome();
        for (Button tab : tabs) {
            tab.setEnabled(!locked);
            tab.setAlpha(locked && !tab.isSelected() ? .45f : 1f);
        }
    }

    void top() {
        ScrollView scroll = scrolls[index];
        scroll.post(() -> scroll.scrollTo(0,0));
    }

    void reveal(View item) {
        ScrollView scroll = scrolls[index];
        Design page = pages[index];
        scroll.post(() -> {
            Rect area = new Rect();
            item.getDrawingRect(area);
            page.offsetDescendantRectToMyCoords(item,area);
            scroll.smoothScrollTo(0,Math.max(0,area.top-window.px(10)));
        });
    }

    static void selectable(View view) {
        android.util.TypedValue value = new android.util.TypedValue();
        if (view.getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground,value,true))
            view.setBackgroundResource(value.resourceId);
    }
}
