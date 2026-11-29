# 中文语音自动初始化 0.1.0-rc1

作者：闲鱼 心中都是莫（xiaomo）

## 原因

ChineseTtsTflite 0.5.0 原始源码在 MainActivity.onCreate 中才调用 TtsManager.initModels，而 TtsService.onSynthesizeText 看到 TtsManager.isReady 为 false 时直接返回语音错误。重启后如果没有手动打开主界面，就可能无法合成来电播报。

## 使用方法

1. 保留已验证能全屏来电和获取联系人备注的长辈来电助手；无需卸载旧 APK。
2. 安装本 APK。进入 Vector → 模块 → 中文语音自动初始化，启用作用域：只勾选 ChineseTtsTflite（com.benjaminwan.chinesettstflite）。不要勾选电话或微信。
3. 保持之前已设置的中文 TTS 引擎首选项，重新启动手机。
4. 不要手动打开 ChineseTtsTflite。直接用另一台手机打一个已保存联系人的来电，检查是否自动读出备注、接通后是否停止。
5. 如果失败，在 Vector 日志搜索 K40TtsInit，查看是否出现“已注入中文引擎服务自动初始化”“模型已自动加载”或加载失败。

## 原理

只有系统唤醒中文语音服务进程时才运行。第一次查询中文语音能力时开始后台模型加载；真正请求发声时等待模型加载，最长 18 秒；如果失败，原始 TTS 服务照常处理错误，不干预电话 UI。每个服务进程最多尝试两次加载，避免重复启动模型。

这不是一直驻留后台的开机服务，也不会修改系统分区、SukiSU、电话和微信。引擎模型较大，冷启动可能存在延迟。没有 K40 真机验证前只能作为候选版。

## 回退

出现延迟严重、TTS 卡住或无声时，在 Vector 里停用本模块并重启即可。电话模块与原始中文语音应用均不需卸载。

## 来源

- 上游中文 TTS：https://github.com/benjaminwan/ChineseTtsTflite （Apache-2.0；本项目不复制它的代码与模型）
- Xposed API：https://github.com/rovo89/XposedBridge
- 本补丁源码：MIT，详见 LICENSE。
