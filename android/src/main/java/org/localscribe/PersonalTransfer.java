package org.localscribe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.*;
import java.io.*;
import java.util.function.BooleanSupplier;

// A user-picked local file is the only source or destination. The app does
// not retain URI permissions, launch a network request or apply imported text.
final class PersonalTransfer {
    private static final int EXPORT = 4, IMPORT = 5;
    private final Studio owner;
    private final SharedPreferences prefs;
    private final EditText terms, style;
    private final BooleanSupplier locked;
    private int pending;
    private PersonalFile snapshot;
    private boolean transferring;

    PersonalTransfer(Studio owner, Design panel, SharedPreferences prefs,
                     EditText terms, EditText style, BooleanSupplier locked) {
        this.owner = owner;
        this.prefs = prefs;
        this.terms = terms;
        this.style = style;
        this.locked = locked;
        panel.title("本机迁移", 17);
        panel.title("仅导出已保存的词典、短语、纠错规则和写作风格。文件未加密，请妥善保管。", 13);
        LinearLayout row = panel.row();
        panel.button(row, "导出文件", false, () -> choose(EXPORT));
        panel.button(row, "导入文件", false, () -> choose(IMPORT));
    }

    private void notifyUser(String message) {
        Toast.makeText(owner, message, Toast.LENGTH_LONG).show();
    }

    private boolean clean() {
        return prefs.getString("terms", "").contentEquals(terms.getText())
                && prefs.getString("style", "").contentEquals(style.getText());
    }

    private void choose(int request) {
        if (locked.getAsBoolean() || pending != 0 || transferring) return;
        if (!clean()) {
            notifyUser("请先保存编辑中的词典和风格");
            return;
        }
        Intent picker = new Intent(request == EXPORT ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .setType(request == EXPORT ? "application/json" : "*/*");
        if (request == EXPORT) {
            try {
                snapshot = new PersonalFile(terms.getText().toString(), style.getText().toString());
            } catch (IOException invalid) {
                notifyUser("请检查词典与风格的长度和字符");
                return;
            }
            picker.putExtra(Intent.EXTRA_TITLE, "LocalScribe-dictionary.json");
        }
        pending = request;
        try { owner.startActivityForResult(picker, request); }
        catch (ActivityNotFoundException | SecurityException ex) {
            pending = 0;
            snapshot = null;
            notifyUser("无法打开本机文件选择器");
        }
    }

    boolean onResult(int request, int code, Intent data) {
        if (request != IMPORT && request != EXPORT) return false;
        if (pending != request) {
            if (code == Activity.RESULT_OK) notifyUser("操作已中断，请重新选择文件");
            return true;
        }
        pending = 0;
        PersonalFile source = snapshot;
        snapshot = null;
        if (code != Activity.RESULT_OK || locked.getAsBoolean()) return true;
        Uri uri = data == null ? null : data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) {
            notifyUser("请选择本机文件");
            return true;
        }
        transferring = true;
        new Thread(() -> {
            try {
                if (request == EXPORT) {
                    byte[] bytes = source.encode();
                    try (OutputStream out = owner.getContentResolver().openOutputStream(uri, "wt")) {
                        if (out == null) throw new IOException();
                        out.write(bytes);
                    }
                    complete(null, "词典和风格已导出");
                } else {
                    PersonalFile imported;
                    try (InputStream in = owner.getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new IOException();
                        imported = PersonalFile.read(in);
                    }
                    complete(imported, null);
                }
            } catch (IOException | RuntimeException ex) {
                complete(null, request == EXPORT ? "导出失败，请检查文件位置和可用空间" :
                        "无法导入，请选择有效的 LocalScribe 词典文件");
            }
        }, "personal-file").start();
        return true;
    }

    private void complete(PersonalFile imported, String message) {
        owner.runOnUiThread(() -> {
            transferring = false;
            if (owner.isFinishing() || owner.isDestroyed()) return;
            if (imported == null) { notifyUser(message); return; }
            if (locked.getAsBoolean() || !clean() || !terms.isShown()) {
                notifyUser("词典编辑区已变化，请重新导入");
                return;
            }
            new AlertDialog.Builder(owner)
                    .setTitle("将导入内容放入编辑框？")
                    .setMessage("仅替换编辑框中的词典和风格，暂不写入设置。请核对全部词条、快捷短语和纠错规则，再点「保存词典和风格」。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("先查看", (dialog, which) -> {
                        if (locked.getAsBoolean() || !clean()) return;
                        terms.setText(imported.terms);
                        style.setText(imported.style);
                        terms.requestFocus();
                        terms.setSelection(0);
                        notifyUser("内容尚未生效，请核对后手动保存");
                    }).show();
        });
    }
}
