package org.localscribe;

import android.content.Context;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import java.util.function.Consumer;
import static org.localscribe.Design.*;

// Keep the original controls alive when collapsed, including pending edits.
final class StudioSection {
    final Design frame, body;
    final LinearLayout header;
    private final TextView detail;
    private final ImageView chevron;
    private final String name;

    StudioSection(Design page, StudioIcon.Kind kind, String name, String description) {
        this.name = name;
        Context c = page.getContext();
        frame = page.add(new Design(c,0,-1),page.getChildCount() == 0 ? 0 : 10);
        header = frame.add(new LinearLayout(c),0);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(page.px(16),page.px(14),page.px(14),page.px(14));
        ImageView icon = new ImageView(c);
        icon.setBackground(page.shape(tone(c,FOAM),12));
        icon.setImageDrawable(new StudioIcon(kind,tone(c,JADE),page.px(21)));
        icon.setScaleType(ImageView.ScaleType.CENTER);
        int size = page.px(38);
        header.addView(icon,new LinearLayout.LayoutParams(size,size));
        LinearLayout labels = new LinearLayout(c);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(page.px(12),0,page.px(6),0);
        header.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        TextView title = new TextView(c);
        title.setText(name);
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(tone(c,INK));
        labels.addView(title);
        detail = new TextView(c);
        detail.setTextSize(13);
        detail.setTextColor(tone(c,MUTE));
        detail.setPadding(0,page.px(3),0,0);
        labels.addView(detail);
        chevron = new ImageView(c);
        chevron.setScaleType(ImageView.ScaleType.CENTER);
        chevron.setImageDrawable(new StudioIcon(StudioIcon.Kind.DOWN,tone(c,MUTE),page.px(18)));
        header.addView(chevron,new LinearLayout.LayoutParams(page.px(20),page.px(20)));
        body = frame.add(new Design(c,16,-1),0);
        body.setPadding(page.px(16),0,page.px(16),page.px(16));
        header.setFocusable(true);
        StudioLayout.selectable(header);
        header.setOnClickListener(view -> {
            boolean opening = !expanded();
            expand(opening);
            if (opening && onOpen != null) onOpen.accept(frame);
        });
        describe(description);
        expand(false);
    }

    private Consumer<View> onOpen;
    void whenOpened(Consumer<View> onOpen) { this.onOpen = onOpen; }
    boolean expanded() { return body.getVisibility() == View.VISIBLE; }
    void expand(boolean open) {
        body.setVisibility(open ? View.VISIBLE : View.GONE);
        chevron.setRotation(open ? 180 : 0);
        updateLabel();
    }
    void describe(String text) {
        detail.setText(text);
        detail.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        updateLabel();
    }
    private void updateLabel() {
        header.setContentDescription(name + "，" + detail.getText() + (expanded() ? "，收起" : "，展开"));
    }
}
