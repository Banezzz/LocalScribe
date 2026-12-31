package org.localscribe;

import android.view.View;
import android.widget.*;
import java.util.function.Consumer;

// Only the speech path changes. Selecting a model must never grant remote editing.
final class SpeechSwitch {
    private final Button[] chips = new Button[Recognition.values().length];
    private final Session session;
    private final HorizontalScrollView bar;

    SpeechSwitch(Design panel, Session session, Consumer<Recognition> onSelect) {
        this.session = session;
        bar = panel.add(new HorizontalScrollView(panel.getContext()), 4);
        bar.setFillViewport(true);
        LinearLayout row = new LinearLayout(panel.getContext());
        bar.addView(row);
        for (Recognition item : Recognition.values()) {
            chips[item.ordinal()] = panel.chip(row, item.label, () -> {
                if (!session.busy()) onSelect.accept(item);
            });
            Button chip = chips[item.ordinal()];
            chip.setMinWidth(panel.px(56));
            chip.setMinimumWidth(panel.px(56));
            chip.setPadding(panel.px(8), panel.px(6), panel.px(8), panel.px(6));
            LinearLayout.LayoutParams layout = (LinearLayout.LayoutParams) chip.getLayoutParams();
            layout.weight = 1;
            if (item == Recognition.PRECISE) layout.rightMargin = 0;
        }
    }

    void update(boolean review) {
        bar.setVisibility(session.busy() || review ? View.GONE : View.VISIBLE);
        if (bar.getVisibility() == View.GONE) return;
        for (Recognition item : Recognition.values()) {
            Button b = chips[item.ordinal()];
            boolean selected = session.recognition() == item;
            boolean ready = item.missing(session) == null;
            b.setSelected(selected);
            b.setText(item.label + (ready ? "" : "＋"));
            b.setContentDescription(item.label + "，" + item.description
                    + (selected ? "，当前方案" : "") + (ready ? "，已安装" : "，需要导入"));
            Design.paint(b, selected, false);
        }
    }
}
