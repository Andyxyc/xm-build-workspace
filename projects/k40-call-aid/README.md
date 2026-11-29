# 长辈来电助手 v0.2.2-rc1

作者：闲鱼 心中都是莫（xiaomo）

本次仅改中文 TTS 安装引导。保留原 MIUI 全屏来电和右侧绿色单击接听功能。

## 安装中文引擎

RUN-ROM 目前没有被助手识别到的中文语音引擎。旧版“安装中文语音数据”仅调用 Android ACTION_INSTALL_TTS_DATA，设备上没有对应处理程序时会报错。本版改为打开官方 F-Droid 下载页。

https://f-droid.org/packages/com.benjaminwan.chinesettstflite/

安装 ChineseTtsTflite 后在系统设置的文字转语音输出中选择该引擎，再返回本助手重新检查和试听。可以先不安装本版 APK，仅给已经安装的 v0.2.1 增加系统 TTS 引擎，同样能测试语音。

## 签名

旧版 GitHub Actions debug 签名私钥未保存，不能生成与旧版同签名的覆盖更新。本版使用独立包名 com.xiaomo.callaid.v022 与旧版并存，Vector 内不得同时启用两个版本。测试时仅作用于 com.android.incallui，重启生效。

## 验证与回退

构建通过仅代表编译与单元测试成功，不代表 K40 真机中文播报已通过。先在应用内试听，再分别测试联系人来电、接听后停止、左侧拒接和右侧接听按键。异常时在 Vector 停用本版并恢复已工作的旧版，重启即可。

## 来源

全屏来电方案参考 MonwF/CustoMIUIzer（GPL-3.0）：https://github.com/MonwF/customiuizer
中文语音引擎为独立开源项目 benjaminwan/ChineseTtsTflite（Apache-2.0）：https://github.com/benjaminwan/ChineseTtsTflite
本 APK 不内置其模型和文件，也不授予联网权限。
