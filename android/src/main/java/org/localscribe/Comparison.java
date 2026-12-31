package org.localscribe;

import android.view.View;
import android.widget.*;
import java.util.function.Consumer;

// Pending text lives only in this view. The keyboard clears it on every focus change.
final class Comparison {
    private final Design panel;
    private final TextView preview;
    private final ScrollView scroller;
    private final Button first, accept;
    private final boolean keyboard;
    private String original, edited;

    Comparison(Design owner, boolean keyboard, Consumer<String> apply) {
        this.keyboard = keyboard;
        panel = owner.add(new Design(owner.getContext(), 8, Design.WARNING), 4);
        scroller = panel.add(new ScrollView(owner.getContext()), 0);
        scroller.getLayoutParams().height = owner.px(keyboard ? 86 : 120);
        preview = new TextView(owner.getContext());
        preview.setTextSize(15);
        preview.setTextColor(Design.tone(owner.getContext(), Design.INK));
        preview.setSaveEnabled(false);
        scroller.addView(preview);
        LinearLayout row = panel.row();
        first = panel.button(row, "", false, () -> {
            if (original != null && !original.trim().isEmpty()) apply.accept(original);
        });
        accept = panel.button(row, "", false, () -> {
            if (edited != null && !edited.trim().isEmpty()) apply.accept(edited);
        });
        clear();
    }

    void show(String source, String candidate, boolean speech) {
        original = source;
        edited = candidate;
        boolean missing = source.trim().isEmpty();
        boolean noEdit = candidate.trim().isEmpty();
        String a = speech ? "X-ASR 初稿" : "原文";
        String b = speech ? "Qwen3-ASR 校对" : "建议";
        preview.setText(a + "\n" + (missing ? "未识别出内容" : source)
                + (noEdit ? "" : "\n\n" + b + "\n" + candidate));
        first.setText((keyboard ? "插入" : "保留") + (speech ? "初稿" : "原文"));
        accept.setText((keyboard ? "插入" : "使用") + (speech ? "校对稿" : "建议"));
        scroller.scrollTo(0, 0);
        first.setVisibility(missing ? View.GONE : View.VISIBLE);
        accept.setVisibility(noEdit ? View.GONE : View.VISIBLE);
        panel.setVisibility(View.VISIBLE);
    }

    boolean pending() { return panel.getVisibility() == View.VISIBLE; }

    void clear() {
        original = edited = null;
        preview.setText("");
        panel.setVisibility(View.GONE);
    }
}
