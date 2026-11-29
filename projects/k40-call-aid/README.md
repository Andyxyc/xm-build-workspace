# 长辈来电助手 v0.2.0-rc1

作者：闲鱼 心中都是莫（xiaomo）

目标：Redmi K40、MIUI14 RUN-ROM、SukiSU Nova、Vector v2.2。基于已能打开全屏来电的 v0.1.0-rc1 增量修改。

## 功能

1. **来电全屏**：保留原版已工作的 MIUI InCallPresenter Hook，不替换拨号器
2. **点一下接听**：在原来电界面下部添加大号绿色“接听”按钮，点击后仅对仍处于响铃状态的普通电话调用 Telecom 接听接口；原来的上滑接听和拒接按钮不删除
3. **联系人姓名播报**：优先从手机通讯录匹配号码读取备注，其次读取系统来电显示名，未知号码播报“陌生号码来电话了”。接通或挂断后停止，最多重复 8 次
4. **试听页面**：打开应用，点击“大字体试听播报”，检查系统是否具有简体中文 TTS 引擎

全部逻辑本机处理，无网络权限，不保存号码或联系人资料，不自动接听，不修改系统分区、内核、Root 和现有模块。只作用于普通电话的 com.android.incallui，不针对微信。

## 安装与测试

请先备好另一台手机测试来电；**不能把 CI 编译成功等同于在 RUN-ROM 验证成功**。

1. Github Actions 中下载 K40CallAid-debug-APK，解压取得 app-debug.apk
2. GitHub Actions 每次构建的 debug 签名可能变化：如果覆盖安装报签名不匹配，**先在 Vector 停用老版模块并重启**，卸载老版 APK，再安装新版；重新在 Vector 中启用新版模块。不要清理/重装 Root
3. 打开“长辈来电助手”，点击“试听播报”。若没有声音，先检查系统设置里的文字转语音是否有中文引擎与语音包，并确认铃声音量
4. 在 Vector 作用域仅勾选 com.android.incallui，重启手机
5. 用另一台手机拨打：联系人备注、陌生号码，分别测试亮屏/锁屏。要确认全屏、大绿键点击接听、拒接、接通即停播、重复来电都正常
6. 如果大绿键不出现，查看 Vector 日志里 K40CallAid 文案；如电话闪退、无法接听，立即在 Vector 停用模块并重启，恢复旧版

**注意**：新增大绿键在屏幕下方中心，位置因 RUN-ROM 可能需适配。它不替换原滑动组件。未找到系统铃响状态时，不会尝试接听。

## 现有自动免提

继续使用已成功的 GKD 订阅“功能类-通话时自动开[免提]”；本模块不重复点击免提开关。

## 开源复用

- MIUI 全屏来电 Hook 思路：MonwF/CustoMIUIzer，GPL-3.0
  https://github.com/MonwF/customiuizer/blob/a13/app/src/main/java/name/monwf/customiuizer/mods/Various.java
- Android 官方 Call.answer(int) 只对响铃 Call 有效：
  https://developer.android.com/reference/android/telecom/Call
- TextToSpeech 和语音引擎可见性：
  https://developer.android.com/reference/android/speech/tts/TextToSpeech
- 许可证：GPL-3.0，详见 LICENSE

## 范围与局限

此包是 RC 候选版，Actions 校验仅覆盖 APK 编译和基础测试。系统内部 CallList、TelecomAdapter 等方法无法脱离当前 ROM 确认兼容；若无法调用，显示提示并保留原滑动方式，不假装已接通。系统 TTS 引擎或中文语音包缺失时，无法语音播报。
