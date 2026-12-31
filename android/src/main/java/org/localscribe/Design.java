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
    static final int ALERT = 0xff8e4708, RED = 0xffb82130, WARNING = 0xfffff2da;

    static int tone(Context context, int color) {
        android.content.res.Configuration config = context.getResources().getConfiguration();
        if ((config.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                != android.content.res.Configuration.UI_MODE_NIGHT_YES) return color;
        switch (color) {
            case PAPER: return 0xff0e1918;
            case -1: return 0xff162725;
            case INK: return 0xffe6f4f1;
            case MUTE: return 0xffb5cfc8;
            case FOAM: return 0xff253c38;
            case JADE: return 0xff81ddc8;
            case RED: return 0xffff99a3;
            case WARNING: return 0xff392919;
            case ALERT: return 0xffffce82;
            default: return color;
        }
    }

    Design(Context context, int padding, int color) {
        super(context);
        setOrientation(VERTICAL);
        int p = px(padding);
        setPadding(p, p, p, p);
        setBackground(shape(tone(context, color), color == PAPER ? 0 : 20));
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
        label.setTextColor(tone(getContext(), size >= 17 ? INK : MUTE));
        if (size >= 17) label.setTypeface(Typeface.DEFAULT_BOLD);
        return label;
    }
    EditText field(String hint, int lines) {
        EditText field = add(new EditText(getContext()), 8);
        field.setTextSize(16);
        field.setTextColor(tone(getContext(), INK));
        field.setHintTextColor(tone(getContext(), MUTE));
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
        paint(b, primary, false);
        b.setOnClickListener(v -> action.run());
        b.setMinHeight(px(48));
        b.setMinimumHeight(px(48));
        b.setPadding(px(6), px(6), px(6), px(6));
        LayoutParams params = new LayoutParams(0, -2, primary ? 2f : 1f);
        if (row.getChildCount() != 0) params.leftMargin = px(8);
        row.addView(b, params);
        return b;
    }
    static void paint(Button b, boolean primary, boolean recording) {
        Context c = b.getContext();
        float dp = c.getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(15 * dp);
        bg.setColor(recording ? RED : primary ? 0xff10675d : tone(c, FOAM));
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x4470dbc8), bg, null));
        b.setTextColor(primary || recording ? -1 : tone(c, JADE));
        b.setTypeface(Typeface.DEFAULT_BOLD);
    }

    static void controls(Button record, Button cancel, TextView status, ProgressBar meter,
                         Session session, boolean review, boolean canStart, String start, String stop) {
        boolean live = session.recording();
        boolean busy = session.busy();
        boolean enabled = canStart && !review && (!busy || live);
        record.setEnabled(enabled);
        record.setAlpha(enabled ? 1f : .52f);
        record.setText(live ? stop : review ? "待核对" : busy ? "处理中" : start);
        paint(record, true, live);
        cancel.setEnabled(busy || review);
        cancel.setAlpha(cancel.isEnabled() ? 1f : .5f);
        cancel.setText(review ? "放弃" : "取消");
        int color = tone(status.getContext(), live ? RED : review ? ALERT : JADE);
        status.setTextColor(color);
        status.setAccessibilityLiveRegion(live ? ACCESSIBILITY_LIVE_REGION_NONE : ACCESSIBILITY_LIVE_REGION_POLITE);
        meter.setProgressTintList(android.content.res.ColorStateList.valueOf(color));
        meter.setVisibility(busy ? VISIBLE : GONE);
    }

    Button chip(LinearLayout row, String name, Runnable action) {
        Button b = button(row, name, false, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.rightMargin = px(6);
        b.setLayoutParams(params);
        b.setPadding(px(12), px(6), px(12), px(6));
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
        bar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return bar;
    }
}
