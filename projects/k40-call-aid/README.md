# 长辈来电助手 v0.2.1-rc1

作者：闲鱼 心中都是莫（xiaomo）

适配目标：红米 K40、MIUI14 RUN-ROM、SukiSU Nova、Vector v2.2。

## 本版变化

- 原 MIUI 全屏来电 Hook 不变
- 大号绿色「接听」按钮改为右下角，宽度最多 208dp、高度 96dp，靠右 9dp；左侧原拒接按钮仍然可用
- 中文 TTS 从单一默认引擎检查改为逐个检测已安装的 TTS 引擎，优先离线中文 voice
- 独立大字体试听页面增加检查状态、重新检测、安装语音数据与系统设置
- 来电优先播报通讯录备注，接通、拒接或挂断停止，不自动接听
- 继续沿用 GKD 的自动免提规则

## 安装与签名

旧版 v0.2.0-rc1 通过 GitHub Actions 的临时 Debug 签名构建，原构建机的签名私钥未被保存；无法由旧 APK 提取私钥，因此**不能制作与旧版同签名的覆盖包**。

本版暂时使用独立包名 com.xiaomo.callaid.v021，可直接安装在旧版旁边，不必卸载正常工作的旧版。测试时请在 Vector 停用旧版作用域、启用本版作用域（仅 com.android.incallui），然后重启。**不要同时启用两个版本**，否则可能重复注入。

未来正式发布应由用户自行保管固定签名 keystore，并将其配置为 GitHub Actions 加密 Secret。当前构建仍是调试签名，不应误认为已具备后续稳定覆盖更新能力。

## 测试步骤

1. 先打开新版应用，点「重新检查语音」；待显示具体结果后再点「试听播报」
2. 如果显示没有中文 TTS，引导用户安装中文语音数据或支持中文的 TTS 引擎；不能只靠 Root 强制生成语音
3. 检查试听是否实际发声，是否使用铃声通道与足够铃声音量；TTS speak 返回成功并不保证扬声器实际发声
4. 用另一部手机分别拨打保存备注的联系人和陌生号码，测试亮屏与锁屏
5. 检查绿色按钮位于右侧、不挡拒接；点击后真正接通，并停止来电播报；拒接也应停止
6. 如果点击失败或来电页面崩溃，在 Vector 停用新版模块、启用旧版模块并重启即可回退。不刷写系统或内核

## 验证范围

GitHub Actions 的成功只证明编译、单元测试和输出文件生成；中文 TTS 在 RUN-ROM 里的兼容性、真实语音和按键位置仍需手机实测。

## 来源

- MonwF/CustoMIUIzer MIUI 全屏 Hook（GPL-3.0）
  https://github.com/MonwF/customiuizer/blob/a13/app/src/main/java/name/monwf/customiuizer/mods/Various.java
- Android 官方 TextToSpeech API
  https://developer.android.com/reference/android/speech/tts/TextToSpeech
- 项目许可证沿用 GPL-3.0，见 LICENSE
