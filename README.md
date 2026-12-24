# KiteNextApp

`KiteNext` 的独立 Android 配套客户端（`a.moxue.kitenext`，无 Gradle 依赖、SDK 34 原生 `aapt2` + `javac` + `d8` 构建）。

## 功能概览

- **3-Tab 现代界面**（首页 / 节点 / 设置），支持跟随系统 / 亮色 / 暗色主题切换
- **零 `su` 轮询控制面**：通过 Linux abstract namespace UDS `@kitenext_ctl`（`SO_PEERCRED` 鉴权）与 `kite-next` 守护进程通信，实时展示 `↑/↓` 速率、累计流量、当前节点与最近分流连接（反查真实应用名）
- **订阅与协议**：通过 Android 原生 `HttpURLConnection` 拉取 `https://` 订阅或单条 `vless://`（Reality）/ `hysteria2://` 链接，调用 `kite-next sync-sub --from-file` 写入配置；节点列表支持按 `全部` / `抗封 (Reality)` / `极速 (Hy2)` 筛选
- **规则自动更新**：内置纯 Java Protobuf 解析器，从 `geosite.dat` 导出 `cn_direct.txt` 与 `proxy_domains.txt` 并触发守护进程无感热更新（`reload`），保留运行期应用节点锁定
- **应用专属节点与绕过**：展示用户应用图标与中文名（可选显示系统应用），支持按应用锁定专属节点或内核直连绕过
- **共享与常驻**：局域网 mixed HTTP/SOCKS5 代理（`:7890`）、热点透明 `REDIRECT`（`:12348`，独立 `KITENEXT_AP` NAT 链）、前台保活服务（`KiteKeepAliveService`）、Magisk 开机自启（`/data/adb/service.d/99-kitenext.sh`）、快捷设置磁贴（`KiteTileService`）

## 构建

```bash
# 可选环境变量：ANDROID_HOME, KITE_NEXT_DIR, JAVA_BIN
python3 build.py
```

输出位于 `dist/KiteNext-v<version>.apk`。构建产物、签名密钥（`private/`）、二进制与大规则文件（`assets/*`）均已在 `.gitignore` 中忽略。

> **构建约束**：SDK 34 内置的 D8 `8.2.2` 在处理 `javac --release 11` 生成的匿名内部类时存在已知 NPE，因此源码中统一使用 lambda 或具名 `static final class`。

## 源码结构

- `src/a/moxue/kitenext/MainActivity.java`：主界面与全部交互弹窗
- `src/a/moxue/kitenext/KiteCtl.java`：UDS 控制客户端、资源安装、守护进程启停、共享/开机自启配置
- `src/a/moxue/kitenext/SubFetcher.java`：订阅与单链接拉取器
- `src/a/moxue/kitenext/RuleUpdater.java`：纯 Java `geosite.dat` 规则更新器
- `src/a/moxue/kitenext/ThemePalette.java`：主题配色与控件绘制辅助
- `src/a/moxue/kitenext/KiteKeepAliveService.java`：前台保活服务
- `src/a/moxue/kitenext/KiteTileService.java`：系统快捷设置磁贴

## 待审查重点

- `KiteCtl.java`：root shell 命令拼接与参数校验安全性（特别是 `setBootAutoStart`、`applyHotspotIptables`、`installAssets` 与 `skipUids` / 路径处理）
- `SubFetcher.java` / `RuleUpdater.java`：网络超时、重定向、文件写入与异常恢复、Protobuf 解析边界
- `MainActivity.java`：UI 线程与后台线程边界、状态同步、内存/视图复用
