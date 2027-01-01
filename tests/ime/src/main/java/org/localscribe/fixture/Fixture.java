package org.localscribe.fixture;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

// A separate application with no permissions. Only synthetic test editors are inspected.
public final class Fixture extends Activity {
    final EditText[] fields = new EditText[5];

    @Override public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(35, 90, 35, 10);
        TextView title = new TextView(this);
        title.setText("LocalScribe QA");
        title.setTextSize(20);
        form.addView(title);
        int normal = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
        int[] types = {normal, normal, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS};
        String[] hints = {"普通试写框", "私人试写框", "密码试写框", "数字试写框", "邮箱试写框"};
        for (int i = 0; i < types.length; i++) {
            EditText field = new EditText(this);
            fields[i] = field;
            field.setSaveEnabled(false);
            field.setHint(hints[i]);
            field.setInputType(types[i]);
            field.setImeOptions(EditorInfo.IME_ACTION_NONE |
                    (i == 1 ? EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING : 0));
            field.setTextSize(18);
            form.addView(field, new LinearLayout.LayoutParams(-1, 132));
        }
        setContentView(form);
    }
}
