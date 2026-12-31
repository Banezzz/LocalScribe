package org.localscribe;

import android.view.View;
import android.widget.*;
import java.util.function.Consumer;

// Pending text lives only in this view. The keyboard clears it on every focus change.
final class Comparison {
    private final Design panel;
    private final TextView preview;
    private final ScrollView scroller;
    private final Button accept;
    private String original, edited;

    Comparison(Design owner, boolean keyboard, Consumer<String> apply) {
        panel = owner.add(new Design(owner.getContext(), 8, -1), 4);
        scroller = panel.add(new ScrollView(owner.getContext()), 0);
        scroller.getLayoutParams().height = owner.px(keyboard ? 86 : 120);
        preview = new TextView(owner.getContext());
        preview.setTextSize(15);
        preview.setTextColor(Design.INK);
        preview.setSaveEnabled(false);
        scroller.addView(preview);
        LinearLayout row = panel.row();
        panel.button(row, keyboard ? "插入原文" : "保留原文", false, () -> {
            if (original != null) apply.accept(original);
        });
        accept = panel.button(row, keyboard ? "插入建议" : "使用建议", false, () -> {
            if (edited != null && !edited.isEmpty()) apply.accept(edited);
        });
        clear();
    }

    void show(String source, String candidate) {
        original = source;
        edited = candidate;
        preview.setText("原文\n" + source + (candidate.isEmpty() ? "" : "\n\n建议\n" + candidate));
        scroller.scrollTo(0, 0);
        accept.setVisibility(candidate.isEmpty() ? View.GONE : View.VISIBLE);
        panel.setVisibility(View.VISIBLE);
    }

    void clear() {
        original = edited = null;
        preview.setText("");
        panel.setVisibility(View.GONE);
    }
}
