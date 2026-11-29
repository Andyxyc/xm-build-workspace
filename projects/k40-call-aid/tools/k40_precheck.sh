#!/system/bin/sh
# 只读检查，不需要 root。
set -u
echo '=== 红米 K40 来电助手 ==='
command -v getprop >/dev/null 2>&1 || { echo '当前环境不是 Android shell'; exit 2; }
printf 'Android: %s (API %s)\n' "$(getprop ro.build.version.release)" "$(getprop ro.build.version.sdk)"
printf 'MIUI: %s\n' "$(getprop ro.miui.ui.version.name)"
printf '型号: %s\n' "$(getprop ro.product.model)"
command -v pm >/dev/null 2>&1 || { echo 'pm 不可用'; exit 3; }
if ! pm path com.android.incallui; then
    echo '未找到 com.android.incallui；停止安装候选模块'
    exit 3
fi
echo '请另外确认系统 TTS 可以正常朗读中文。'
echo '检查结果不能证明 MIUI 内部方法与本模块兼容。'
