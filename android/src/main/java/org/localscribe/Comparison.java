package org.localscribe;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.widget.*;
import java.util.function.Consumer;

// Pending text lives only in this view. The keyboard clears it on every focus change.
final class Comparison {
    private final Design panel;
    private final Choice first, second;
    private final boolean keyboard;
    private boolean retry;

    Comparison(Design owner, boolean keyboard, Consumer<String> apply) {
        this.keyboard = keyboard;
        Context c = owner.getContext();
        panel = owner.add(new Design(c, 6, Design.WARNING), 4);
        panel.setSaveFromParentEnabled(false);
        LinearLayout row = panel.add(new LinearLayout(c), 0);
        first = new Choice(row, apply);
        second = new Choice(row, apply);
        clear();
    }

    private final class Choice {
        final Design column;
        final TextView label, preview;
        final ScrollView scroller;
        final Button choose;
        String value;

        Choice(LinearLayout row, Consumer<String> apply) {
            Context c = row.getContext();
            column = new Design(c, 2, Design.WARNING);
            row.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
            label = column.title("", 12);
            label.setTextColor(Design.tone(c, Design.ALERT));
            label.setTypeface(Typeface.DEFAULT_BOLD);
            scroller = column.add(new ScrollView(c), 4);
            boolean shortScreen = c.getResources().getConfiguration().screenHeightDp < 480;
            scroller.getLayoutParams().height = column.px(keyboard ? (shortScreen ? 54 : 86) : 120);
            preview = new TextView(c);
            preview.setTextSize(15);
            preview.setTextColor(Design.tone(c, Design.INK));
            preview.setSaveEnabled(false);
            preview.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            preview.setTextIsSelectable(false);
            scroller.addView(preview);
            choose = column.button(column.row(), "", false, () -> {
                if (pending() && value != null && !value.trim().isEmpty()) apply.accept(value);
            });
        }

        void show(String name, String button, String text, CharSequence decorated) {
            value = text;
            label.setText(name);
            preview.setText(text.trim().isEmpty() ? "未识别出内容" : decorated);
            choose.setText(button);
            choose.setEnabled(!text.trim().isEmpty());
            choose.setAlpha(choose.isEnabled() ? 1f : .45f);
            scroller.scrollTo(0, 0);
        }

        void clear() {
            value = null;
            preview.setText("");
            choose.setEnabled(false);
        }
    }

    void show(String source, String candidate, boolean speech) {
        retry = false;
        boolean compare = !candidate.trim().isEmpty();
        CharSequence[] marked = compare && !source.trim().isEmpty()
                ? differences(panel.getContext(), source, candidate)
                : new CharSequence[]{source, candidate};
        first.show(speech ? "X-ASR 初稿" : "原文", (keyboard ? "插入" : "保留") + (speech ? "初稿" : "原文"),
                source, marked[0]);
        second.show(speech ? "Qwen3-ASR 校对" : "建议", (keyboard ? "插入" : "使用") + (speech ? "校对稿" : "建议"),
                candidate, marked[1]);
        second.column.setVisibility(compare ? View.VISIBLE : View.GONE);
        panel.setVisibility(View.VISIBLE);
    }

    void showRetry(String text) {
        retry = true;
        first.show("这段文字未能插入", "重试插入", text, text);
        second.clear();
        second.column.setVisibility(View.GONE);
        panel.setVisibility(View.VISIBLE);
    }

    boolean pending() { return panel.getVisibility() == View.VISIBLE; }
    boolean retrying() { return retry && pending(); }

    void clear() {
        retry = false;
        first.clear();
        second.clear();
        panel.setVisibility(View.GONE);
    }

    // Only highlight the display copy. Edits always use the original unstyled string.
    // Strip common ends before the bounded LCS to keep long dictations responsive.
    private static CharSequence[] differences(Context c, String source, String candidate) {
        int[] a = source.codePoints().toArray(), b = candidate.codePoints().toArray();
        int start = 0, endA = a.length, endB = b.length;
        while (start < endA && start < endB && a[start] == b[start]) start++;
        while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) {
            endA--;
            endB--;
        }
        int n = endA - start, m = endB - start;
        boolean[] sameA = new boolean[n], sameB = new boolean[m];
        if (n <= 400 && m <= 400) {
            int[][] lengths = new int[n + 1][m + 1];
            for (int i = n - 1; i >= 0; --i) {
                for (int j = m - 1; j >= 0; --j) {
                    lengths[i][j] = a[i + start] == b[j + start] ? 1 + lengths[i + 1][j + 1]
                            : Math.max(lengths[i + 1][j], lengths[i][j + 1]);
                }
            }
            int i = 0, j = 0;
            while (i < n && j < m) {
                if (a[i + start] == b[j + start]) sameA[i++] = sameB[j++] = true;
                else if (lengths[i + 1][j] >= lengths[i][j + 1]) i++;
                else j++;
            }
        }
        boolean dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        return new CharSequence[]{mark(source, start, sameA, dark ? 0xff774413 : 0xffffce82),
                mark(candidate, start, sameB, dark ? 0xff16574c : 0xffa4e7d5)};
    }

    private static SpannableString mark(String text, int start, boolean[] same, int color) {
        SpannableString rendered = new SpannableString(text);
        int offset = text.offsetByCodePoints(0, start);
        for (int i = 0; i < same.length;) {
            boolean match = same[i];
            int begin = offset;
            do {
                offset += Character.charCount(text.codePointAt(offset));
                i++;
            } while (i < same.length && same[i] == match);
            if (!match) {
                rendered.setSpan(new BackgroundColorSpan(color), begin, offset, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                rendered.setSpan(new StyleSpan(Typeface.BOLD), begin, offset, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return rendered;
    }
}
