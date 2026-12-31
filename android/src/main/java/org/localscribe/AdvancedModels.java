package org.localscribe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.*;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;

final class AdvancedModels {
    private static final int PICK = 2400;
    private final Studio owner;
    private final Session session;
    private final ModelPack[] packs;
    private final Spinner selection;
    private final TextView information;
    private final Button download, importParts;

    AdvancedModels(Studio owner, Design panel, Session session) {
        this.owner = owner;
        this.session = session;
        panel.title("实时听写与其他语音模型", 18);
        ModelPack[] loaded;
        try { loaded = ModelPack.load(owner.getAssets()); }
        catch (IOException e) { loaded = new ModelPack[0]; }
        packs = loaded;
        String[] names = new String[packs.length];
        int selected = 0;
        for (int i = 0; i < packs.length; i++) {
            names[i] = packs[i].name;
            if (packs[i].id.equals(session.prefs.getString("pack", ""))) selected = i;
        }
        selection = panel.add(new Spinner(owner), 6);
        selection.setContentDescription("实时或其他语音模型");
        selection.setAdapter(new ArrayAdapter<>(owner, android.R.layout.simple_spinner_dropdown_item, names));
        information = panel.title("模型清单不可用，可导入已有的 .lsasr 文件", 14);
        LinearLayout row = panel.row();
        download = panel.button(row, ModelFetch.available() ? "下载并安装" : "下载源文件", false, this::get);
        importParts = panel.button(row, "选择源文件", false, this::pick);
        selection.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(AdapterView<?> v) {}
            @Override public void onItemSelected(AdapterView<?> v, View view, int i, long id) {
                session.prefs.edit().putString("pack", packs[i].id).apply();
                explain(packs[i]);
            }
        });
        if (packs.length > 0) {
            selection.setSelection(selected);
            explain(packs[selected]);
        }
        setEnabled(true);
    }

    private void explain(ModelPack pack) {
        String mode;
        switch (pack.tag) {
            case 3: case 4: mode = "极速 · 中英实时听写。两个版本选一个"; break;
            case 5: mode = "均衡 · 还需 X-ASR，建议可用内存 3 GB"; break;
            case 6: mode = "精准 · 社区量化，还需 X-ASR，建议可用内存 4.5 GB"; break;
            case 1: mode = "经典 · 中英粤日韩，替换当前经典模型"; break;
            default: mode = "经典 · 普通话轻量听写，替换当前经典模型";
        }
        String available = String.format(Locale.ROOT, "模型 %.1f MB · 安装预留 %.2f GB",
                pack.bytes / 1e6, Math.ceil(pack.requiredSpace() / 1e7) / 100);
        String action = ModelFetch.available() ? "可直接下载，也可选择已下载的源文件。"
                : "用浏览器下载 " + pack.urls().length + " 个文件，回来一次选中全部。压缩包不必解压。";
        information.setText(mode + "\n" + available + "\n" + action);
    }

    void select(Recognition mode) {
        int wanted = mode == Recognition.FAST || !session.has(SpeechModel.X160.slot)
                ? 3 : mode == Recognition.BALANCED ? 5 : 6;
        for (int i = 0; i < packs.length; ++i) {
            if (packs[i].tag == wanted) {
                selection.setSelection(i);
                explain(packs[i]);
                return;
            }
        }
    }

    void setEnabled(boolean enabled) {
        boolean allowed = enabled && packs.length > 0;
        selection.setEnabled(allowed);
        download.setEnabled(allowed);
        importParts.setEnabled(allowed);
    }

    private void get() {
        int i = selection.getSelectedItemPosition();
        if (session.busy() || i < 0) return;
        ModelPack pack = packs[i];
        if (ModelFetch.available()) {
            String site = pack.urls()[0].startsWith("https://github.com/") ? "GitHub" : "Hugging Face";
            confirm(owner, pack.name, site, () -> session.installPack(pack, ModelFetch::open));
            return;
        }
        String[] names = pack.filenames();
        if (names.length == 1) { browse(pack.urls()[0]); return; }
        new AlertDialog.Builder(owner).setTitle("在浏览器中逐个下载")
                .setItems(names, (dialog, n) -> browse(pack.urls()[n]))
                .setNegativeButton("返回", null).show();
    }

    static void confirm(Studio studio, String name, String host, Runnable begin) {
        new AlertDialog.Builder(studio).setTitle("安装 " + name + "？")
                .setMessage("将连接 " + host + " 下载公开权重。请保持应用在前台。校验通过后替换相同类型的模型。")
                .setPositiveButton("下载并安装", (d, i) -> begin.run())
                .setNegativeButton("取消", null).show();
    }

    private void browse(String url) {
        try {
            owner.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(owner, "未找到浏览器，可导入已下载的文件", Toast.LENGTH_LONG).show();
        }
    }

    private void pick() {
        int i = selection.getSelectedItemPosition();
        if (session.busy() || i < 0) return;
        ModelPack pack = packs[i];
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, pack.urls().length > 1);
        new AlertDialog.Builder(owner).setTitle("选择 " + pack.urls().length + " 个文件")
                .setMessage(String.join("\n", pack.filenames()) + "\n\n核验后会替换同类模型。")
                .setPositiveButton("选择文件", (d, n) -> {
                    try { owner.startActivityForResult(intent, PICK + pack.tag); }
                    catch (ActivityNotFoundException e) { owner.state("未找到系统文件选择器", 0); }
                }).setNegativeButton("取消", null).show();
    }

    boolean onResult(int request, int code, Intent data) {
        if (request <= PICK || request > PICK + 6) return false;
        if (code != Activity.RESULT_OK || data == null || session.busy()) return true;
        for (ModelPack pack : packs) {
            if (pack.tag + PICK != request) continue;
            List<Uri> uris = new ArrayList<>();
            ClipData items = data.getClipData();
            if (items == null) uris.add(data.getData());
            else for (int i = 0; i < items.getItemCount(); ++i) uris.add(items.getItemAt(i).getUri());
            if (uris.size() != pack.urls().length) {
                owner.state("请一次选齐 " + pack.urls().length + " 个源文件", 0);
                return true;
            }
            for (Uri uri : uris) if (uri == null || !"content".equals(uri.getScheme())) {
                owner.state("请选择本机文件", 0);
                return true;
            }
            session.installPack(pack, new Files(owner.getContentResolver(), uris));
            break;
        }
        return true;
    }

    // The provider may return multiple documents in arbitrary order. A displayed
    // file name is only a lookup key. Every stream is checked by size and SHA-256.
    private static final class Files implements ModelPack.Source {
        private final ContentResolver resolver;
        private final List<Uri> uris;
        private final Map<String, Uri> byName = new HashMap<>();

        Files(ContentResolver resolver, List<Uri> uris) {
            this.resolver = resolver;
            this.uris = uris;
        }

        public InputStream open(String url) throws IOException {
            if (uris.size() == 1) return resolver.openInputStream(uris.get(0));
            if (byName.isEmpty()) {
                for (Uri uri : uris) {
                    try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (cursor == null || !cursor.moveToFirst() || cursor.isNull(0)) throw new IOException();
                        if (byName.put(cursor.getString(0), uri) != null)
                            throw new ModelCopy.Problem("文件名重复，请重新选择");
                    }
                }
            }
            Uri chosen = byName.get(url.substring(url.lastIndexOf('/') + 1));
            if (chosen == null) throw new ModelCopy.Problem("缺少所需文件，请保留下载的原文件名");
            return resolver.openInputStream(chosen);
        }
    }
}
