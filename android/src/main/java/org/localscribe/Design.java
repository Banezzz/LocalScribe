package org.localscribe;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.*;
import android.widget.*;

final class Design extends LinearLayout {
    static final int PAPER = 0xffeff3ed, INK = 0xff153732, JADE = 0xff104f46;
    static final int MUTE = 0xff496660, FOAM = 0xffdcebe3;
    Design(Context context, int padding, int color) {
        super(context);
        setOrientation(VERTICAL);
        int p = px(padding);
        setPadding(p, p, p, p);
        setBackground(shape(color, color == PAPER ? 0 : 20));
    }
    int px(int dp) { return Math.round(dp * getResources().getDisplayMetrics().density); }
    GradientDrawable shape(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(px(radius));
        return bg;
    }
    <T extends View> T add(T widget, int gap) {
        LayoutParams params = new LayoutParams(-1, -2);
        params.topMargin = px(gap);
        addView(widget, params);
        return widget;
    }
    TextView title(String text, int size) {
        TextView label = add(new TextView(getContext()), 4);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(size >= 17 ? INK : MUTE);
        if (size >= 17) label.setTypeface(Typeface.DEFAULT_BOLD);
        return label;
    }
    EditText field(String hint, int lines) {
        EditText field = add(new EditText(getContext()), 8);
        field.setTextSize(16);
        field.setTextColor(INK);
        field.setHintTextColor(MUTE);
        field.setHint(hint);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setMinLines(lines);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        field.setSaveEnabled(false);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32768)});
        return field;
    }
    LinearLayout row() {
        return add(new LinearLayout(getContext()), 10);
    }
    Button button(LinearLayout row, String name, boolean primary, Runnable action) {
        Button b = new Button(getContext());
        b.setText(name);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setBackground(shape(primary ? JADE : FOAM, 16));
        b.setTextColor(primary ? 0xffffffff : JADE);
        b.setOnClickListener(v -> action.run());
        b.setPadding(px(4), 0, px(4), 0);
        LayoutParams params = new LayoutParams(0, px(52), primary ? 2f : 1f);
        if (row.getChildCount() != 0) params.leftMargin = px(8);
        row.addView(b, params);
        return b;
    }
    TextView preview() {
        TextView view = title("", 15);
        view.setSaveEnabled(false);
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.START);
        view.setVisibility(GONE);
        view.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        return view;
    }

    static void updatePreview(TextView view, String text) {
        view.setVisibility(text.isEmpty() ? GONE : VISIBLE);
        int start = Math.max(0, text.length() - 150);
        if (start > 0 && Character.isLowSurrogate(text.charAt(start))) start++;
        view.setText(text.substring(start));
    }

    ProgressBar level() {
        ProgressBar bar = add(new ProgressBar(getContext(), null,
                android.R.attr.progressBarStyleHorizontal), 4);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(JADE));
        return bar;
    }
}
