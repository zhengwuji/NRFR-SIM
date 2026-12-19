<div align="center">
  <h1>NRFR-SIM</h1>
  <p>🌍 免 Root 的 SIM 卡国家码修改工具，让你的网络更自由</p>

  <p>
    <img src="https://img.shields.io/badge/platform-Android-3DDC84?logo=android" alt="Platform">
    <img src="https://img.shields.io/badge/Android-8%20~%2016-3DDC84?logo=android" alt="Android Version">
    <img src="https://img.shields.io/badge/CI%20自动编译-每次代码变更-2088FF?logo=githubactions" alt="CI Auto Build">
  </p>

  <div style="display: flex; justify-content: center; align-items: center; gap: 20px; margin: 20px 0;">
    <img src="docs/images/app.png" alt="Android 应用界面" width="220">
  </div>
   <br>
</div>

NRFR-SIM 是一款免 Root 的 SIM 卡国家码修改工具，无需 Root 权限即可修改 SIM 卡国家码。本项目完全基于 Android 系统原生 API 实现，不依赖
Xposed、Magisk 等任何第三方框架，仅通过调用系统级接口实现功能。通过修改国家码，你可以：

- 🌏 解锁运营商限制，使用更多本地功能
- 🔓 突破某些区域限制的应用和服务
- 🛠️ 解决国际漫游时的兼容性问题
- 🌐 帮助使用海外 SIM 卡获得更好的本地化体验
- ⚙️ 解决部分应用识别 SIM 卡地区错误的问题

> 💡 **推送到 `main` 或 `v*` 标签都会通过 GitHub Actions 自动编译 APK 与桌面端并发布到
> [Releases](../../releases) 页面**，修改 README 等文档不会触发构建。所有发布版本都会附带中文更新内容，直接下载最新 Release 对应平台的产物即可。

## 📱 使用案例

### 运营商配置优化

- 手机无法正确识别运营商配置
- 某些运营商特定功能无法使用
- 网络配置与当地运营商不匹配

### 运营商参数适配

- 运营商功能配置不完整
- 网络参数与运营商默认配置不匹配
- 运营商特定服务无法正常启用

### 漫游网络识别

- 漫游时运营商名称显示异常
- 网络配置与漫游地运营商不匹配
- 运营商特定功能无法正常启用

### TikTok 区域限制解除

- TikTok 网络错误
- 无法正常使用 TikTok 的完整功能

### Samsung Health 区域限制解除

- 无法通过 Samsung Health 的首次 SIM 卡检测
- 无法同步健康数据
- 无法正常使用 Samsung Health 的完整功能

解决办法：使用 NRFR-SIM 修改 SIM 卡国家码为支持的地区（如 JP、US 等），然后重新打开对应应用即可。

## 💡 实现原理

NRFR-SIM 通过调用 Android 系统级 API（CarrierConfigLoader）修改系统内的运营商配置参数，而**不是直接修改 SIM 卡**。这种实现方式：

- 完全在系统层面工作，不会对 SIM 卡本身进行任何修改或造成损坏
- 仅改变系统对 SIM 卡信息的读取方式
- 基于 Android 原生 API 实现，不依赖任何第三方框架（如 Xposed、Magisk 等）
- 通过 Shizuku 仅提供必要的权限支持
- 所有修改都是可逆的，随时可以还原

## ✨ 特性

- 🔒 安全可靠
   - 无需 Root 权限
   - 不修改系统文件
   - 不影响系统稳定性
   - 不会对 SIM 卡造成任何影响
- 🔄 功能完善
   - 支持随时还原修改
   - 支持双卡及多卡设备，可分别配置
   - 自动适配最新 Android 系统（支持到 Android 16）
   - 一次修改永久生效，重启后保持
- 🚀 简单易用
   - 智能检测设备和 SIM 卡状态
   - 操作过程有加载指示，写入后自动确认生效
   - 内置常见运营商预设，也支持自定义
   - 界面支持中文 / 英文
   - 轻量且高效，安装包体积小

## 📲 使用方法（手机 + 电脑）

推荐使用「快速启动工具」，它会自动帮你完成安装和授权：

1. **准备手机**
    - 启用开发者选项（连续点击「设置 → 关于手机 → 版本号」7 次）
    - 进入开发者选项，开启 **USB 调试**
    - 如有「USB 调试（安全设置）」也一并开启
    - 开启 **USB 安装**（允许通过 USB 安装应用）

2. **连接手机到电脑**
    - 使用数据线将手机连接到电脑
    - 在手机上弹出的授权框中允许 USB 调试

3. **下载并启动快速启动工具**
    - 从 [Releases](../../releases) 页面下载对应平台的快速启动工具压缩包（Windows `.zip` / Linux `.tar.gz` / macOS `.zip`）并解压
    - 运行其中的 Nrfr 快速启动工具，工具会自动检测已连接的设备

4. **安装必要组件**
    - 工具会自动安装 Shizuku 到手机，按照提示启用 Shizuku
    - 等待工具自动安装 NRFR-SIM 应用

5. **修改国家码**
    - 在手机上打开 NRFR-SIM，授予 Shizuku 权限
    - 选择需要修改的 SIM 卡
    - 选择目标国家码（或自定义输入两位字母代码，如 `JP`、`US`）
    - 可同时自定义运营商名称（可选）
    - 点击「保存生效」，提示成功后即完成

修改完成后无需重启设备，设置会立即生效并永久保持。如需还原，点击「还原默认」即可恢复原始状态。

## 📲 使用方法（仅手机，APK 直装）

1. 从 [Releases](../../releases) 下载最新 `nrfr-*.apk` 安装到手机
2. 安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku/releases/latest)：
   - 有 Root：直接在 Shizuku 内启动
   - 无 Root：按 Shizuku 应用内提示，通过「无线调试」配对启动（Android 11+），或连接电脑用 ADB 启动
3. 打开 NRFR-SIM，授予 Shizuku 权限后按上面的步骤选择国家码保存即可

## 🚨 常见问题

- **提示需要 Shizuku / 授权失败**：确认 Shizuku 正在运行且已给本应用授权；Shizuku 重启后需重新授权
- **保存失败（权限不足）**：部分系统限制了 shell 权限，应用会自动尝试提权方式，如仍失败请重启 Shizuku 后重试
- **修改后不生效**：开关一次飞行模式，或等待片刻让系统重新加载运营商配置
- **想恢复原状**：使用应用内的「还原默认」按钮
- **双卡设备**：可在应用内分别选择每张卡单独设置

## ⚠️ 注意事项

- 需要安装并启用 Shizuku
- 修改国家码可能会影响运营商服务，请谨慎操作
- 部分设备可能不支持修改国家码
- 如需还原设置，请使用应用内的还原功能

## 📦 构建

项目包含手机应用（Android）和快速启动工具（桌面端）两部分。**推送到 `main` 或推送 `v*` 标签后 GitHub Actions
会自动构建**；Pull Request 仅做编译与单元测试校验，不发布 Release。以下为本地构建方式。

### 手机应用 (app)

> 仓库不包含 Gradle Wrapper（没有 `gradlew` / `gradlew.bat`），请使用 Android Studio 自带的 Gradle，或本机安装的 Gradle 8.14+ / 9.x（CI 固定使用 Gradle 8.14.3），不要执行不存在的 `./gradlew`。需要 JDK 17+（推荐 21）和 Android SDK（compileSdk 36）。

```bash
# 构建 Release 版本
gradle assembleRelease

# 构建 Debug 版本
gradle assembleDebug

# 运行单元测试
gradle testDebugUnitTest
```

> 无签名配置时会自动使用 debug 签名，生成的 release APK 仍可直接安装。
> 版本号统一在根目录 `gradle.properties` 的 `APP_VERSION_NAME` / `APP_VERSION_CODE` 中维护。
> 如需正式签名，在仓库根目录放置 `keystore.properties`（`storeFile` / `storePassword` / `keyAlias` / `keyPassword`）及对应 keystore 文件；CI 可通过 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` 四个 Secrets 自动注入并解码。

### 快速启动工具 (nrfr-client)

桌面端使用 Wails 构建，本地需要 Go 1.23+、Node.js 22+ 以及 Wails CLI（`go install github.com/wailsapp/wails/v2/cmd/wails@v2.9.2`）。

构建前先把两个 APK 放入 `nrfr-client/resources/`，文件名固定为 `nrfr.apk` 与 `shizuku.apk`：

```bash
# 1. 准备桌面端资源（在仓库根目录执行）
mkdir -p nrfr-client/resources
cp app/build/outputs/apk/release/app-release.apk nrfr-client/resources/nrfr.apk
cp /path/to/shizuku-v13.6.0.r1086.2650830c-release.apk nrfr-client/resources/shizuku.apk

# 2. 构建前端并做 Go 静态检查
cd nrfr-client
(cd frontend && npm install && npm run build)
go test ./... && go vet ./...

# 3. 构建桌面端（appVersion 与 gradle.properties 的 APP_VERSION_NAME 保持一致）
wails build -ldflags "-X main.appVersion=1.3.0"

# 4. 把资源放到可执行文件同级的 resources/ 目录（Windows 示例）
mkdir -p build/bin/resources
cp resources/nrfr.apk resources/shizuku.apk build/bin/resources/
```

> 桌面端运行时从可执行文件同级的 `resources/nrfr.apk` 与 `resources/shizuku.apk` 读取安装包：只把 APK 放进 `nrfr-client/resources/` 还不够，还需让 `resources/` 与可执行文件一起分发（本地构建放到 `build/bin/resources/`，CI 打出的平台压缩包已自动包含并校验）。`appVersion` 可在本地构建时自行指定，CI 会自动与 `gradle.properties` 的 `APP_VERSION_NAME` 同步注入。

构建完成后，可以在以下位置找到生成的文件：

- 手机应用: `app/build/outputs/apk/`（Release：`release/app-release.apk`，Debug：`debug/app-debug.apk`）
- 快速启动工具: `nrfr-client/build/bin/`（Windows 为 `.exe`，macOS 为 `.app`，Linux 为可执行文件）

## 🤖 CI 自动编译说明

- **触发条件**：推送到 `main` 分支的代码变更（修改 `*.md`、`docs/` 不会触发）或推送 `v*` 标签；Pull Request 只做编译与单元测试校验，不发布 Release
- **版本与标签**：
  - `main` 分支构建：版本号为 `<APP_VERSION_NAME>-r<构建号>`（如 `1.3.0-r123`），Release 标签为 `v<APP_VERSION_NAME>-r<构建号>`（如 `v1.3.0-r123`）
  - 推送 `v*` 标签（如 `v1.3.0`）：版本号取标签去掉前导 `v` 后的值，Release 标签统一规范化为单个 `v` 前缀（不会出现 `vv1.3.0`）
- **更新内容**：Release 说明由上一版 tag 之后的提交记录自动生成（中文），并附各平台安装说明
- **Android 产物**：`nrfr-<版本号>.apk` + 配套的 `shizuku-<版本>.apk`
- **桌面端产物**（压缩包内已内置并经校验的 `resources/nrfr.apk`、`resources/shizuku.apk`）：
  - Windows：`nrfr-client-windows-amd64-<版本号>.zip`
  - Linux：`nrfr-client-linux-amd64-<版本号>.tar.gz`（运行时需要 GTK3 与 WebKit2GTK 4.0，CI 安装 `libgtk-3-dev libwebkit2gtk-4.0-dev` 构建）
  - macOS：`nrfr-client-darwin-arm64-<版本号>.zip`（Apple Silicon）
- **签名**：配置 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` 后自动解码并使用正式 release keystore；未配置时安全回退到 debug 签名
- **容错**：单个桌面平台依赖或构建异常只记录日志并跳过该平台产物，不影响其他平台和 Release
- 也可在 Actions 页面手动触发（workflow_dispatch）

## 📋 更新日志

### v1.3.0（2026-12）

**新增功能**

- 开机 / 换卡后按 ICCID 自动重放已保存的配置方案
- 双卡 / 多方案磁贴与快捷方式，一键切换常用方案
- 新增自动化广播与 DeepLink 入口
- 专家模式新增配置 Diff 对比与快照回滚
- 新增脱敏诊断报告与刷新配置
- 桌面端新增直控 SIM、无线 ADB 记忆重连与日志导出

**稳定性与修复**

- 修复 Root / Shizuku 并发竞态，优化读写性能
- 修复打 tag 构建时出现双 `v` 前缀（`vv1.3.0`）的问题；修复 release keystore 解码条件，未配置 Secrets 时安全回退 debug 签名
- 版本号升级至 `1.3.0`（versionCode 6）；CI 新增 macOS / Linux 桌面端构建，与 Windows 一起发布跨平台压缩包

### v1.2.0（2026-12）

**核心功能升级**

- 新增进阶运营商开关：免 Root 解锁 VoLTE、VoWiFi、5G NR (NSA+SA)、VoNR、隐藏漫游标志（强制归属网）、显示首选网络类型
- 新增 SIM 实时诊断与生效验证面板：直观展示 `simCountryIso`、`networkCountryIso`、`MCC/MNC`、覆盖明细与持久化状态，提供网络设置快捷跳转
- 新增一键场景预设（TikTok 日本/美国、Samsung Health、海外卡全能解锁）与自定义方案管理（支持 JSON 导出/导入与磁贴默认方案）
- 新增专家模式：支持浏览当前卡全部系统 CarrierConfig 键值（带搜索）并自由添加 Boolean / String / Int / Int[] / String[] 自定义覆盖
- 新增通知栏下拉快捷磁贴（Quick Settings Tile），支持一键切换方案与还原
- 支持 Shizuku（含 Sui）与原生 Root (`su`) 双特权后端，未就绪页提供安装/启动/授权/切 Root 引导

**稳定性与体验修复**

- 修复写入配置时互相清空原有覆盖的问题，切换 SIM 卡自动回填当前覆盖与开关状态
- 提权 Instrumentation 接入同步结果监听（`IInstrumentationWatcher`），精准回传异常与持久化模式，消除误报成功
- 修复主界面小屏/键盘遮挡、SIM 下拉框弹出「全选」气泡、关于页返回键直接退出、自定义国家码放行非 ASCII 字符等问题
- 国家与运营商选择器全面支持搜索、国旗显示、跟随系统语言本地化，以及按所选国家智能推荐运营商
- 新增 `:hidden-api` compileOnly stub 模块，标准 Android SDK 即可零配置本地编译

**桌面端与 CI**

- 桌面快速启动工具新增无线 ADB 配对/连接、手机 SIM 状态实时诊断，修复 ADB 未就绪与 Shizuku v13.6 检测兼容性
- CI 支持固定 Release keystore Secrets、PR 校验与 Windows 桌面端自动编译打包发布

### v1.1.0（2026-09）

**适配最新 Android 系统**

- compileSdk / targetSdk 升级到 36（Android 16），逐项验证隐藏 API 在新系统上签名未变
- AGP 8.13.2 · Kotlin 2.2.21 · Compose BOM 2026.06.01（material3 1.4.0）· Gradle 8.14.3 · JDK 21
- SIM 卡枚举改为 `activeModemCount` 动态探测，支持任意卡槽数，无需 READ_PHONE_STATE 权限
- Shizuku 配套升级：应用分发给 v13.6.0（首个支持 Android 16 QPR1 的版本），API 保持 13.1.5

**稳定性与体验**

- 所有系统服务调用移入 IO 协程，操作过程显示加载状态，写入后自动轮询确认生效
- 修复 Shizuku 监听器泄漏；Shizuku 服务被杀时自动回到未就绪界面
- 「无覆盖配置」与「读取失败」状态区分显示，失败时提示具体原因
- 新增英文界面（系统语言自动切换）

**桌面快速启动工具**

- adb 命令全部带超时保护，设备掉线不再卡死
- 只回收本程序启动的 adb server，不影响其他工具的 adb 会话
- Shizuku 启动改为轮询服务就绪，兼容 v13.6 新的启动脚本路径
- 版本号与 Android 端单源统一维护，不再三处硬编码
- 修复 Windows 控制台黑窗、生产版本误开调试器问题

**CI / 发布**

- 每次代码变更自动编译 release APK 并发布到 Releases（中文更新说明），README 等文档变更不触发
- release 构建自动回退 debug 签名，保证任何环境产出可安装的 APK
- Shizuku APK 固定版本 + SHA-256 校验，保证分发内容可复现

### v1.0.x（历史版本）

- 基础功能：SIM 卡国家码与运营商名称修改、还原
- 双卡支持、运营商预设列表、自定义国家码 / 运营商名
- 桌面快速启动工具（自动安装 Shizuku 与应用）

## 📝 依赖项

- [Shizuku](https://shizuku.rikka.app/) - 用于提供特权服务
- [ADB](https://developer.android.com/tools/adb) - Android 调试桥接

## 📄 许可证

本项目采用 [Apache-2.0](LICENSE) 许可证。

## ⚠️ 免责声明

本工具仅供学习和研究使用。使用本工具修改系统设置可能会影响设备的正常使用，请自行承担风险。作者不对任何可能的损失负责。

## 🙏 鸣谢

- 原项目 [Nrfr](https://github.com/Ackites/Nrfr) by [@Ackites](https://github.com/Ackites)
- [Shizuku](https://shizuku.rikka.app/) - 感谢 Shizuku 提供的特权服务支持
