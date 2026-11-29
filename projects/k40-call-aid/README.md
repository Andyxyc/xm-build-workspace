# K40 长辈来电助手

作者：闲鱼 心中都是莫（xiaomo）
版本：0.1.0-rc1（未完成实机适配的候选版本）

目标环境：Redmi K40、MIUI 14 RUN-ROM、SukiSU Nova、Vector v2.2。

功能：普通手机号来电时尝试展开 MIUI 原生全屏通话界面；本地查询联系人备注并语音播报“某某来电话了”。接通或挂断后停止。保留原系统绿色接听键，**不自动接听**。不处理微信通话，不联网，不存储号码，不改内核与 Root。

## GitHub Actions
此项目位于 projects/k40-call-aid，工作流位于仓库根目录 .github/workflows/k40-callaid.yml。提交到 k40-callaid/ 开头分支会运行构建。通过后到 Actions 对应运行下载 K40CallAid-debug-APK，解压取得调试签名 APK 与 SHA-256。编译成功不能证明在 RUN-ROM 上成功强制全屏或读取联系人。

## 安装与验证
1. 先确认手机原生电话可正常拨打接听，备好另一台测试手机；不要让奶奶首次使用未经验证的软件。
2. 用 adb push tools/k40_precheck.sh /sdcard/Download/，再运行 adb shell sh /sdcard/Download/k40_precheck.sh。
3. 确认系统电话包 com.android.incallui 存在，系统文字转语音输出能够朗读中文。
4. 安装生成的 APK，进入 Vector 启用“长辈来电助手”，**作用域仅勾选 com.android.incallui**，重启。
5. 分别测试亮屏、锁屏、已存联系人、未知号码；确保全屏、接听按键、播报、接通即停播和取消来电均正常。现有 GKD 自动免提仍可单独使用。
6. 如电话程序崩溃、无法接听或一直播报：立即在 Vector 关闭本模块并重启。不得删系统电话或刷写其他分区。

## 兼容性与许可
全屏 Hook 参考 MonwF/customiuizer 的 GPL-3.0 公开源码：https://github.com/MonwF/customiuizer/blob/a13/app/src/main/java/name/monwf/customiuizer/mods/Various.java
本项目按 GPL-3.0 分发，完整许可：https://www.gnu.org/licenses/gpl-3.0.txt
依赖的 Xposed API 编译桩仅为 compileOnly，不打入最终 APK；运行中由 Vector 提供接口。

**未验证**：真实 Android SDK 构建（由 Actions 完成）、MIUI14 RUN-ROM 内部方法、Vector 框架加载、中文 TTS 与实际通话效果。
