# NikonBridge

一个**原创**的安卓相机连接 App，通过 Wi-Fi (PTP/IP) 连接尼康相机，**读取相机相册并把照片同步到手机**。

本项目是参考 APK（Huevia）的**功能架构**后独立编写的原创实现，未复制其代码、品牌标识、图标或任何私有资产。协议实现基于公开的 ISO 15740 / CIPA DC-005 标准与开源 AeroShutter（MIT）公开的尼康厂商操作码。

## 功能范围（重要）

本 App **只做本地功能**，不含任何在线/账号/智能服务：

| 类别 | 状态 | 说明 |
|---|---|---|
| ✅ 读取相册 | 保留 | 列出相机存储中的照片、读取缩略图、查看拍摄参数 |
| ✅ 照片同步 | 保留（本次补齐） | 断点续传、已同步去重、自动导入、导入到系统相册 |
| ✅ 相机连接 | 保留 | 自动发现热点 / mDNS / 局域网扫描 + 手动 IP |
| ✅ 遥控拍摄 | 保留 | 本地 PTP 快门、实时取景、参数读取（不涉及网络服务） |
| ❌ 账号登录 | **无** | 无登录页、无账号体系、无第三方登录 |
| ❌ AI 服务 | **无** | 无 AI 修图、无多模态 API、无云端处理 |
| ✅ 在线更新 | 保留（本次新增） | 仅检查 GitHub Release 并下载**本应用自身**的新 APK；无云端照片业务 |
| ❌ 在线业务 | **无** | 无云端存储、无数据上传；照片只留在手机本地，不上传任何服务器 |

> 说明：`INTERNET` 权限用于两处——① 本机 TCP socket 连接相机（PTP/IP 走 Wi-Fi 局域网，端口 15740）；② 在线更新时访问 GitHub Releases API 下载新 APK。App 不会上传任何照片或个人数据。

## 1. 功能

| 模块 | 说明 |
|---|---|
| 连接 | 自动发现（相机热点 SSID / mDNS `_ptp._tcp` / 局域网 15740 端口扫描）+ 手动 IP 输入 |
| 读取相册 | 读取相机存储中的照片列表与缩略图 |
| 同步导入 | 多选批量导入到 MediaStore；`.part` 断点续传；按「名称+尺寸+日期」去重；失败可续传；可配置自动导入与保存目录 |
| 遥控 | 通过 PTP 厂商指令释放快门，读取事件队列获取新照片句柄 |
| 实时取景 | 轮询 `0x9428`（Z 系）/ `0x9203`（旧机型）取帧 |
| 参数 | 读取 ISO / 光圈 / 快门 / 白平衡等设备属性 |
| 在线更新 | 设置页「检查更新」→ 比对 GitHub Release versionCode → 下载并安装新 APK（需允许安装未知来源应用） |

## 2. 技术栈

- Kotlin + Jetpack Compose (Material 3)
- PTP/IP 协议栈自研（`ptp/` 包），双 TCP 连接（命令 + 事件），端口 15740
- Wi-Fi：`WifiNetworkSpecifier` 加入相机热点 / `NsdManager` 发现 mDNS / 子网并发端口探测
- 前台服务保活、DataStore 持久化设置与同步记录

## 3. 目录结构

```
app/src/main/java/com/example/nikonbridge/
├── ptp/          Ptp.kt（常量） PtpIo.kt（小端/数据集） PtpClient.kt（协议栈）
├── net/          CameraWifi.kt LanScanner.kt NsdDiscovery.kt
├── camera/       CameraModels.kt CameraRepository.kt（连接/相册/同步）
├── data/         SettingsStore.kt（设置 + 已同步记录 + 断点偏移）
├── service/      ConnectionService.kt
├── ui/           Theme / AppRoot / Connect / Browse / Remote / Settings
└── MainActivity.kt  NikonBridgeApp.kt
```

## 4. 构建与下载

### 仓库与在线自动编译

- 仓库：<https://github.com/WGE10086/NikonBridge>
- **CI 自动编译**：每次 push 到 `main` 由 GitHub Actions（`.github/workflows/build.yml`）自动配置 JDK 17 + Android SDK 35，编译 Debug APK、运行单元测试，并把 APK 发布到 Release。
- **直接下载 APK**（最新成功构建）：<https://github.com/WGE10086/NikonBridge/releases/latest/download/app-debug.apk>
- 编译记录：<https://github.com/WGE10086/NikonBridge/actions>
- **版本规则**：每次 CI 构建号 `N` 作为 `versionCode`，Release tag 为 `vN`。App 内「设置 → 检查更新」会比对本地 versionCode 与最新 Release，发现更新后可下载安装（首次需允许「安装未知来源应用」）。

### 本地构建

需要 **JDK 17 + Android SDK 35 + Android Studio**：

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

首次运行会请求定位 / 附近设备 / 通知权限。

## 5. 使用方法

1. 在相机上开启 Wi-Fi（热点模式或连接同一路由器）。
2. 打开 App → 「连接」页，等待自动发现，或手动输入相机 IP。
   - 热点模式网关通常是 `192.168.0.1`。
3. 首次连接新机型时，在相机屏幕确认配对请求。
4. 「照片」页：
   - 点按选择照片，右下角「导入 N 张」批量同步；
   - 右上角同步按钮可「同步全部」未导入照片；
   - 已同步照片带绿色对勾，不会重复导入；
   - 中断后重新进入，未完成的照片从断点继续，界面显示「已暂停·可续传」或「失败·点按重试」。
5. 「设置」页可开启连接后自动导入、修改分块大小与保存目录、清除同步记录。

## 6. 已验证 / 未验证

- **已验证**：
  - **CI 真实编译通过**：GitHub Actions 在云端完成了 JDK 17 + SDK 35 环境搭建、`assembleDebug` 编译 APK、`testDebugUnitTest` 单元测试，全部成功（见 Actions 记录）；此前本地无法编译的 Kotlin 语法/类型问题已全部修复。
  - PTP/IP 线格式的 Python 模拟器回环测试（握手、操作请求、数据相位、响应、DeviceInfo 解析、分块传输）——`docs/ptpip_simulator.py` 全部通过。
- **未验证**（受测试条件限制）：
  - 无真实尼康相机，厂商指令（配对、快门、实时取景）**未在真机验证**；
  - 不同机型固件对厂商操作码支持存在差异，需按机型适配。
- 具体机型支持参考（公开资料）：Z9/Z8/Z7II/Z6III/Z6II/Z6/Z5II/Z50II/Z30/Zf/ZR/D6/D780 支持取景；Z5/Z50/Zfc 不支持取景。

## 7. 已知限制

- 实时取景与参数页目前是骨架 UI，帧轮询与参数写入的完整交互需进一步打磨。
- USB PTP 仅在 Manifest 中声明了权限，未实现传输层（当前以 Wi-Fi PTP/IP 为主）。
- 断点续传的分块偏移以 DataStore 记录，若相机在传输中更换照片顺序（handle 变化），需以「名称+尺寸+日期」为准重新匹配。

## 8. 协议参考

- ISO 15740 (PTP) / CIPA DC-005 (PTP-IP)
- AeroShutter (MIT) — 尼康厂商操作码
- 参考 APK 分析见 `docs/APK_ANALYSIS.md`
