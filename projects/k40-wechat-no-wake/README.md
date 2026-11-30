# 微信来电息屏 v0.1.0-rc1

作者：闲鱼 心中都是莫（xiaomo）

## 功能

Redmi K40／Android 13／微信 8.0.74／Vector 2.2 的单作用域候选补丁。

微信的 VoIP 来电界面若尝试通过 Activity.setTurnScreenOn(true)、旧版 Window.FLAG_TURN_SCREEN_ON 或 VoIP 带亮屏效果的 WakeLock 主动点亮手机，补丁会删除这部分亮屏请求。**不修改微信铃声/通知/麦克风、系统电源键和屏幕实际熄灭状态。**

其他普通微信 Activity、其他 App 和 com.android.systemui 进程不在作用域。

## 安装

1. 保留现有银杏 2.5.1、微信 APK 和原来的联系人、电话及小米语音引擎，**无需重新签名或卸载任何原有应用**。
2. 安装本 APK（仅是 Vector/Xposed 插件，不是可刷入 SukiSU 模块 ZIP）。
3. 打开 Vector → 模块 → 微信来电息屏，启用后**只勾选微信 com.tencent.mm**；不要把 Android 系统框架、系统界面、银杏桌面或电话 App 加入本模块作用域。
4. 在 Vector 中确认此前的「银杏亮屏接听」模块若启用，作用域只为银杏 com.yinxing.launcher；**必须先单独验证黑屏阻断成功**，否则银杏仍可能把微信/MIUI 自行亮屏误当作人工唤醒。
5. 强制停止微信，然后重启手机，使用另一部手机进行微信语音、视频来电测试。

## 必测情形

1. 手机息屏时发起微信来电：响铃正常但屏幕保持熄灭；在不碰手机的情况下观察是否会自动接听。
2. 来电仍在响铃时，主动按电源键或使用已设置的双击亮屏：屏幕可被正常唤醒；银杏保持原倒计时（3/5 秒）判断，再确认仍在呼入才接听。
3. 另一方取消呼叫、微信拒接、当前通话、普通电话、其他应用通知均不能受影响。
4. 如果仍自动亮屏，先保持银杏旧自动接听规则关闭，避免无人接听。查看 Vector 中的 `WeChatDarkRing:` 日志：有过滤记录说明微信本身的唤醒请求已被阻断；仍亮屏意味着还有系统通知/MIUI SystemUI 的外部唤醒路径。

## 局限

这是针对**微信应用进程**的 Hook；MIUI 的 `com.android.systemui` 如自行因微信全屏来电通知唤醒屏幕，则此模块不能保证阻止。不能擅自禁用全屏通知或粗暴熄屏，因为可能影响铃声、手动接听和手机电源键。这个问题需要用真实屏幕唤醒来源的 PowerManager/WindowManager 日志进一步定位。

不开机常驻，不轮询，不安装 Root 服务，不修改系统分区，不需要 Root 授权对话框。Vector 自身需要由用户在已 Root 手机上启用。

## 回退

在 Vector 中停用「微信来电息屏」，重启手机或强制停止微信即可恢复原来行为。没有覆盖微信或银杏 APK，原来的 3/5 秒规则和签名不会被改写。

## 开源复用

- Hook 方法与 Window/WakeLock 层面的策略参考 `ncyxie/KeepScreenOff`（GPL-3.0）：https://github.com/ncyxie/KeepScreenOff
- Android 官方 Activity.setTurnScreenOn：https://developer.android.com/reference/android/app/Activity#setTurnScreenOn(boolean)
- Android Window FLAG_TURN_SCREEN_ON：https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_TURN_SCREEN_ON
- 源码按 GPL-3.0 分发，见 LICENSE。
