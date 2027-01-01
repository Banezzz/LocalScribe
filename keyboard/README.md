# 手机键盘离线索引

应用只需映射 `mobile.lex`。引擎接受普通文件和文件内非页对齐的指定区间，兼容只有原四个索引的 LSK1。每次查询只返回候选，不保留输入或跨次学习。前端负责等待点选、维护本地偏好，换框、取消和重置时丢弃未确认的轨迹与候选。

## 复现

在仓库根目录使用 Python 3。首次加 `--fetch` 下载并核对 [sources.json](sources.json) 中的固定公开输入，缓存齐备后可去掉该参数。构建应用和运行引擎均不下载数据。

```bash
dir=build/typing
mkdir -p "$dir"
cmd=(python3 -B keyboard/build.py --cache "$dir/words")
"${cmd[@]}" --fetch --output "$dir/mobile.lex"
cmp keyboard/mobile.lex "$dir/mobile.lex"
bash tests/keyboard.sh
```

[数据声明](../licenses/Keyboard-words.txt)列出各来源和授权。五笔取自 [python-wubi](https://github.com/sfyc23/python-wubi/tree/42c6ac6b4d2285acc7f39594274a4644cdd358ff) 的 MIT 码表。手写只取 [Make Me a Hanzi 的 graphics.txt](https://github.com/skishore/makemeahanzi/blob/00a40192cc20ebf7d44fcd2978fba3a72cee798a/COPYING) 笔画中线，不使用该项目的字典。手写数据段独立适用 [Arphic Public License](../licenses/ARPHICPL.TXT)，内含修改日期、修改说明和未经改动的[上游许可原文](https://github.com/skishore/makemeahanzi/blob/00a40192cc20ebf7d44fcd2978fba3a72cee798a/APL/zh_CN.UTF-8/ARPHICPL.TXT)。仅凭分发的词库即可提取全部修改过的笔画数据。以下命令还可与上一步缓存的原始输入独立重建比对。

```bash
dir=build/typing
mkdir -p "$dir"
cmd=(python3 -B keyboard/strokes.py)
"${cmd[@]}" --extract keyboard/mobile.lex > "$dir/ink"
src="$dir/words/graphics.txt"
"${cmd[@]}" --graphics "$src" > "$dir/rebuilt"
cmp "$dir/ink" "$dir/rebuilt"
```

| 产物 | 字节数 | SHA-256 |
| --- | ---: | --- |
| mobile.lex | 37,702,715 | `d777d8c938f43100aa22343138a1c21b2b19ac81661f63b83ef214e9294f2cc1` |
| 五笔索引段 | 1,813,368 | `3f1ed86feb7de2c4d7441277cd3a803df763102743a3d3cc462bd3255fad888f` |
| 手写模板段 | 710,559 | `f68bf70cf5487062808ecf968a3109543567996084915df8083c8866e08f7242` |

## 输入与格式

[engine.h](engine.h) 定义查询协议。新增模式的每一行均消费完整输入的 ASCII 字节数。旧的拼音、九宫格、英文输入和中文联想保持原语义。

- 五笔 86 使用 1–4 个小写字母。20,884 个单字保留简码和全码。201,604 个词组从单字全码生成，二字各取前两码，三字取首、首、前两码，更长词取前三字和末字的首码。先列精确匹配，再按已有词频列前缀补全。第三列为候选编码。
- 英文滑行复用 63,804 条英文记录。原输入最多 64 字节，连续重复折叠后至少 3 个键。首尾键须吻合，按顺序匹配词中的字母，跳过直线经过的键比跳过拐点代价低。重复字母和撇号无需单独滑出。
- 手写收单字，横向从左到右、纵向从上到下均映射为 a–z。每笔按弧长重采样为六个点，按整字缩放，与同笔数的模板比较位置、笔形和方向，并用已有字频调整近似结果。当前 9,565 个模板，按标准笔顺书写。连笔、笔数或笔顺不同可能无法匹配。滑行与手写第三列均为候选本身，未命中返回空串。

LSK2 保留 LSK1 的 80 字节头布局、词条、四个索引和字符串池。末尾两个小端 uint32 分别指向五笔和手写段的起始位置，均相对于映射区间。五笔段按编码和词条序号排序，每项含 4 字节补零编码和一个小端 uint32 词条序号。手写段末尾 41 个小端 uint32 为 1–40 笔各组的相对起点及末组结束位置。每条模板以三字节 UTF-8 单字开头，每点一字节，高四位为 x，低四位为 y。
