# 手机输入法 0.9

[下载 Android APK](https://github.com/Banezzz/LocalScribe/releases/download/mobile-v0.9.0-preview.1/LocalScribe-Android-arm64.apk) · [Android 安装](android.md) · [iOS 构建](../BUILD.md) · [隐私边界](../PRIVACY.md)

在普通输入框里可以直接打字，选好词再点听写。没有录音权限、语音模型或网络也能使用随包词库。macOS 和 Windows 继续用原来的系统输入法和听写快捷键。

| 全拼 | 九键 | 英文候选 |
| --- | --- | --- |
| [![nihao](typing-pinyin.png)](typing-pinyin.png) | [![64426](typing-nine.png)](typing-nine.png) | [![helo](typing-english.png)](typing-english.png) |

图为 0.9 的 Android 15 测试界面，底部为系统导航栏预留。输入编码后，[工具栏](android-keyboard.png)原位变为候选栏，首选词突出显示，字母键位置保持不变。另见[深色窄屏](typing-dark.png)和[布局菜单](typing-layouts.png)。

## 开启

**Android** 安装「LocalScribe 输入法」。打开主应用，在「键盘」页点「启用键盘」，在系统中启用该名称，再返回点「切换键盘」。选中后点「开始试写」。本版可重新录入个人声纹，见[只听我](voice.md)。普通打字不需要开启此功能。

**iOS** 自行签名安装含键盘扩展的 App。在「设置 → 通用 → 键盘 → 键盘 → 添加新键盘」中选择 LocalScribe。长按地球键切换。打字可以关闭完全访问。跨应用听写才需要完全访问、同一个 App Group、语音模型，以及主 App「键盘」页的三分钟麦克风会话。会话结束可继续打字。密码、部分电话键盘和禁止第三方键盘的 App 受 [iOS 键盘限制](https://developer.apple.com/documentation/uikit/creating-a-custom-keyboard)影响。

## 切换输入方式

在普通输入框点 Android 工具栏的四格布局图标或 iOS 键盘当前输入方式旁的下拉箭头。若还有待选文字，先选词或取消。手写与滑行都要点选候选才写入，换框会丢弃未确认的笔迹和滑行结果。

| 输入方式 | 怎么试 |
| --- | --- |
| 五笔 86 | 输入 `gggg` 选「王」，或输入 `khlg` 选「中国」。每次输入一至四码，简码和词组均可查 |
| 手写 | 在书写区按笔顺写单字，试写「十」。写错一笔可点「撤笔」，重写点「清空」。收录 9,565 个字形，连笔或笔顺不同可能找不到目标字 |
| 英文滑行 | Android 切到英文，iOS 选择「英文滑行」。从 `w` 连滑到 `e → r → e`，抬手后点 `were`。重复字母不必重复划过 |

## 按键示例

| 操作 | 试一试 |
| --- | --- |
| 全拼和简拼 | 输入 `nihao` 或 `nh`，点「你好」或空格。也可输入 `mtxwsd`，选「明天下午三点」。用 `v` 代替 ü |
| 分词和分段选字 | 用分隔键输入 `xi'an` 得到「西安」。输入 `nihao` 后先选「你」，剩下 `hao` 仍可选。点向下箭头展开更多同音字 |
| 九键 | Android 点「九键」，iOS 轻点左上当前布局名切换。依次按 `64426` 得到「你好」。切回全拼用同一位置 |
| 保留拼写 | 中文拼写尚未确认时点「原文」或「原样」，不会同时触发发送。要修改就按退格。确认后可选择联想词 |
| 英文 | 切到「英」，输入 `helo`，点 `hello` 才会改成建议拼写，空格保留原拼写。双击 Shift 锁定大写。iOS 可从输入方式菜单选择英文直输 |
| 编辑 | 长按退格连续删除。确认选词后，在空格上左右滑动移光标，或用 Android 布局菜单和 iOS 工具栏中的左右箭头。点 123 切数字和符号，点笑脸选表情 |
| 换框与听写 | 手机切换输入目标会清空待选词。中文拼写期间先选词或取消，麦克风入口会重新出现。录音或核对期间先取消或完成听写，再继续打字 |

键盘根据宿主声明的输入类型显示数字、电话、网址或邮箱常用键。Android 密码框仅直输，不显示候选、不启动听写。宿主负责选中、复制、粘贴等系统菜单。键盘不读取剪贴板或附近对话。联想只使用刚选的词，最多列出 96 个候选。中文和英文补全的待选拼写最多 64 个按键，约 45 秒未操作即清空，已交付给宿主的文字保留。

## 让常用候选排在前面

本机选词默认关闭。要启用，在 Android 的「布局」或 iOS 的输入方式菜单里选择「本机选词」。在普通输入框输入 `ni`，主动点选「泥」，下次再输 `ni` 时查看排序。可以单独清除记录，停用也会清除。系统或宿主限制个性化时，键盘会暂停使用和记录偏好。

最多保存 256 个候选标识及次数。记录仅在本机使用，不保存按键顺序、手写轨迹或完整输入。词频信息依然可能反映个人偏好，详见[隐私说明](../PRIVACY.md)。没有云候选和剪贴板历史。

## 词库和复现

[只读词库](../keyboard/mobile.lex)随两个移动端分发，包含 292,945 个读音和词条组合，含 27,535 个单字读音、201,606 个中文词组读音和 63,804 个英文条目。数字包含多音字的不同读音。同一文件还有五笔索引与手写模板，合计 37,702,715 字节。Android 在后台校验并展开至应用私有缓存，缓存丢失可从包内重建。iOS 从键盘扩展内直接映射。[索引格式与复现](../keyboard/README.md)列出各部分的校验值。来源、改动及许可证见[数据声明](../licenses/Keyboard-words.txt)和[固定来源与 SHA-256](../keyboard/sources.json)。应用本身不下载键盘词库。

以下命令供维护者在仓库根目录复现。首次使用 `--fetch` 需要联网，缓存齐备后可去掉此参数。默认应用构建不需要这一步。

```bash
mkdir -p build/typing
python3 -B keyboard/build.py --cache build/words --fetch
git diff --exit-code -- keyboard/mobile.lex
bash tests/keyboard.sh
```

加入日常词语可修改 [everyday.tsv](../keyboard/everyday.tsv) 后重新打包。词库生成和验证使用 Python 3、C++17，macOS 还运行 Swift 的真实查词、候选过期和拼写确认测试。

## Android 模拟器回归

使用专用 Android 15 arm64 模拟器，竖屏 720 × 1600、320 dpi、三键导航、默认字号。先安装 0.9 APK，选中它的全拼布局并保持本机选词关闭。设置 `ANDROID_SERIAL` 指向该模拟器。下面的测试只在模拟器上执行，并需要 Android SDK、Gradle 8.11.1 和 JDK 17。

```bash
gradle -p tests/ime assembleDebug
apk=tests/ime/build/outputs/apk/debug/TypingFixture-debug.apk
adb -s "$ANDROID_SERIAL" install -r "$apk"
python3 -B tests/ime/check.py
python3 -B tests/ime/check.py --extended
```

独立的空白试写应用没有权限，测试会重启此应用并检查真实编辑框。覆盖重复点同一键 20 次、连续简拼与全拼、工具栏与候选栏切换、按键位置稳定、展开首选和中途换框。扩展测试还会检查本机选词、私人输入框、五笔、英文滑行和手写。测试工具不进入发布包。真人收音、不同手机的触控手感、目标应用兼容性及 iOS 真机仍需单独验证。
