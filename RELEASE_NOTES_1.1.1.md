# MIKASA OPTIMIZER v1.1.1

Windows 与 Android 同步迭代版本。

## 本次更新

- 恢复 IP 延迟稳定性复测：对通过下载测速的候选追加短期复测，计算稳定性百分比。
- 稳定性复测默认 1 轮，可在设置中调整 0–5 轮；0 表示关闭。稳定性仅用于展示与参考，不参与是否导出的判定。
- 地区排名详情新增稳定性指标，与延迟、抖动、下载速度、丢包率一并展示。
- 来源全量刷新改为替换式写入：社区源、CM、Cloudflare、FOFA、Censys 与网络链接在每次成功刷新后覆盖旧候选，避免候选池无限增长。
- Android 端同步稳定性复测逻辑；一键刷新全部来源时先清理旧候选，再写入本轮抓取结果。
- 版本号更新至 1.1.1（Android versionCode 3）。

## 下载

- `MIKASA_OPTIMIZER_1.1.1_x64_setup.exe`：Windows 安装版，双击安装，无需管理员权限。
- `MIKASA_OPTIMIZER_1.1.1_x64_portable.zip`：Windows 便携版，解压后运行 `三笠优选.exe`。
- `MIKASA_OPTIMIZER_1.1.1_android.apk`：Android 8.0 及以上，arm64 手机；安装时允许未知来源。

## 系统要求

Windows 10 / 11 x64（需要 WebView2）；Android 8.0–15。

## 许可证

CC BY-NC-ND 4.0，禁止商用，转载需注明项目名称与来源。
