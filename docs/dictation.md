# 从打开应用到写回文字

## 手机输入法 0.10

打开主应用可直接进入「听写」。打字请到「键盘」页启用和试写，暂时不用给麦克风权限。另两页分别负责本机模型和偏好设置。[Android 界面](android.md) · [输入与手势](typing.md)

| 场景 | 参考的公开操作 | LocalScribe 的处理 |
| --- | --- | --- |
| 说完就输入 | [Typeless](https://www.typeless.com/help/quickstart/dictate) 在键盘上点一次说话，再点一次停止 | 同一位置开始和停止。录音中显示电平、计时和取消，出现重要差异时先核对 |
| 从打字切换到听写 | [Gboard](https://support.google.com/gboard/answer/2781851?co=GENIE.Platform%3DAndroid) 在键盘上方放麦克风，[候选词](https://support.google.com/gboard/answer/7068415)也在按键上方 | 拼写时显示候选词，确认后可以继续听写。Android 用同一行切换两种状态，保留字母键位置 |
| 跨应用发起 | [Wispr Flow Android](https://wisprflow.ai/android) 提供随输入框出现的语音浮窗 | 保留输入法内的麦克风按钮，在键盘页引导启用，不需要悬浮窗权限。iOS 键盘页单独显示会话倒计时和结束按钮 |

## 桌面与早期版本

以下对照以公开操作指南和 LocalScribe 0.4 预览版为准。没有在同一台设备上测过三款竞品的识别耗时。示例图片由 macOS 的实际 SwiftUI 视图和虚构句子离屏生成，不包含用户语音或会话。

| 阶段 | 竞品做法 | LocalScribe 之前的障碍 | 0.4 中的操作 |
| --- | --- | --- | --- |
| 第一次使用 | [Superwhisper](https://superwhisper.com/docs/modes/modes) 把语音模型和文字处理放进模式 | 从模型列表开始要先理解文件格式 | 主页推荐约 60 MB 的 Base Q5。可从已有文件开始。选择缺包档位时提示所需权重 |
| 开始和停止 | [Typeless](https://www.typeless.com/help/quickstart/dictate) 在原输入框两次触发，出现语音条后说话 | Mac 新增波形后停止按钮移位，Android 冷启动要等权重加载 | Mac 录音前后主按钮位置相同，Windows 录音区固定，Android 预检后边开麦边加载。红色按钮、文字和计时共同标记录音 |
| 按场景切换 | [Superwhisper 的模式](https://superwhisper.com/docs/modes/modes) 可关联应用、快捷键和语言 | 找语音方案时容易误改文字处理设置 | 经典、极速、均衡、精准只切换语音识别。文字预设和自托管授权独立，桌面保留按应用切换预设 |
| 处理和取消 | [Wispr Flow](https://docs.wisprflow.ai/articles/6391241694-Use-Flow-hands-free) 在录音、处理时提供取消入口 | 停止后容易混淆校对、改写、等待用户选择 | 显示所选处理位置和处理状态。双识别出现风险时拦截后续改写及自动输入，用户可在本机选择 |
| 提交和恢复 | [Superwhisper 的历史](https://superwhisper.com/docs/get-started/history) 支持回看结果 | 原有改写核对位于录音区下方，小窗口看不到选稿按钮 | Mac 在核对时把两份结果置顶，Windows 选稿仅更新本机页面。手机键盘显示限时核对，目标改变或逾时丢弃。默认不保存录音，无法回放重试 |
| iOS 键盘 | [Superwhisper](https://superwhisper.com/docs/get-started/ios) 与 [Wispr Flow](https://docs.wisprflow.ai/articles/6391241694-Use-Flow-hands-free) 都提供键盘听写入口 | 启动会话、切换键盘、失效后恢复难发现 | 主 App 提供三步引导和 3 分钟倒计时。超时需重新打开会话，校对窗口最长 30 秒，受剩余会话时间限制 |

## 三条常用路径

1. **首次听写**　[准备轻量模型](studio.png)，选「仅转录」。等到显示录音中再说话。第一次请核对麦克风和草稿。在桌面快捷键操作中，开启自动写回之前只会保留草稿。
2. **中英混合**　[准备 X-ASR](../models/README.md)，选极速。需要重听时再装对应校对包。你可以从[内存实测](hardware.md)判断自己的设备适合哪一档。电脑上的校对包可以传给手机离线导入。
3. **敏感内容**　检查「本机处理」或「仅转录」。自托管会向你配置的服务发送文字，请按[隐私说明](../PRIVACY.md)选择。两次识别对时间、数量、方向或部分缩写意见不一致时，请逐句对照。选择前请确认输入框没有改变。

## 已验证范围

[Android 0.5 模拟器检查](android.md)补充了真实输入法窗口、系统导航栏避让、深色大字、合成语音跨应用写回及切换焦点验证。

在 620 × 640 的 Mac 最小窗口检查首次使用、深色录音及核对状态。核对示例可在首屏读到两稿和两个选择按钮。在 720 × 800 窗口对比开始和停止按钮，第一轮渲染两者纵向相差 86 pt，调整后两者均位于 187 至 235 pt 范围。波形和动态文字出现在按钮下方。[深色录音示例](dark.png)与[核对示例](review.png)均采用模拟数据。

尚需[设备验证](../BUILD.md#真机验收)的范围包括 Windows 最小窗口和缩放、Android 首次采集与软键盘尺寸、iOS 麦克风切换和跨应用交接。系统权限、音频中断、设备散热及具体目标应用都可能改变体验。
