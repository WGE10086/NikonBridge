# Huevia-next-405.apk 静态分析报告

分析对象：`D:/Users/jia19/Downloads/Huevia-next-405.apk`（59.9 MB）
分析方式：离线静态分析（自写 Python AXML 解析器 + DEX/ELF 字符串提取），未安装、未联网运行、未脱壳。

---

## 1. 基本信息

| 项 | 值 |
|---|---|
| 包名 | `cc.huevia.next` |
| 应用名 | Huevia |
| 版本 | 0.32.0 (versionCode 405) |
| 构建 | compileSdk 36 / minSdk 26 / targetSdk 35 |
| 技术栈 | Flutter (`libflutter.so` + `libapp.so` Dart AOT)，arm64-v8a |
| 入口 | `cc.huevia.sharedapp.MainActivity` |
| 其他组件 | `cc.huevia.HueviaApplication`、`CameraRetentionService`（前台保活）、`UpdatePackageProvider`、QQ 登录 `AuthActivity` |

## 2. 权限与能力

- 网络：INTERNET、ACCESS/CHANGE_WIFI_STATE、CHANGE_WIFI_MULTICAST_STATE、NEARBY_WIFI_DEVICES、ACCESS_NETWORK_STATE
- 发现：BLUETOOTH / BLE 扫描与连接、ACCESS_FINE/COARSE_LOCATION
- 相机连接：USB host（`android.hardware.usb.host`，可选）、`USB_DEVICE_ATTACHED`
- 存储：READ_MEDIA_IMAGES / READ_MEDIA_VISUAL_USER_SELECTED、READ_EXTERNAL_STORAGE(max 32)
- 前台服务：`FOREGROUND_SERVICE_CONNECTED_DEVICE`、POST_NOTIFICATIONS、WAKE_LOCK
- 安装更新：REQUEST_INSTALL_PACKAGES

## 3. 核心功能模块

从 Dart 类名与字符串还原出的功能面：

| 模块 | 证据（类名/字符串） |
|---|---|
| 相机连接 | `CameraConnectChoice`、`CameraConnectionView`、`CameraHotspotDiscovery`、`camera-hotspot-connect`、`camera-phone-hotspot`、`camera-own-hotspot`、`CameraConnectionHistory`、`ConnectionProtectionPage` |
| 相机遥控 | `CameraRemotePage`、`CameraRemoteTools`、`CameraLive`、`CameraLiveWorkbenchPage`、`CameraFocus`、`CameraRemoteWhiteBalancePresets` |
| 照片传输 | `CameraTransfer`、`CameraDownloadsPage`、`CameraPhotoGrid`、`camera.catalog.prepareDownload`、`.part` 续传 |
| 尼康定位协议 | `NikonLocationProtocol`、`nikonLocationPairing.v1`、`nikonLocationPhone.v1`、`nikonSendQueue`、`stopCameraLocation` |
| RAW 处理 | `libraw.so`、`libhuevia_raw.so`、`huevia_raw.cpp`、LibRaw 0.22.3、NEF/ARW/CR3/DNG 等格式 |
| AI 修图 | `AiRetouchApi`、`/ai-recipes`、Face Landmarks TFLite + portrait 模型、多模态生成 API |
| 相框/品牌 | `assets/photo-borders/nikon-wordmark-*.png`（Nikon 官方商标素材，含版权声明） |
| 账号/更新 | QQ 登录、`huevia.cc/preset-library`、`/camera-exports/quota/*`、`/api/v1/tasks` |

## 4. 相机连接方式（关键结论）

1. **Wi-Fi 热点直连**：扫描 `NIKON *` SSID（如 `NIKON D850`、`NIKON Z 8` 等），支持「相机热点」与「手机热点」两种模式，含配对码流程（`confirmNikonHotspotPairing`、`nikon-hotspot-pair-code`）。
2. **PTP/IP（ISO 15740）**：DEX 中出现 `15740` 端口、`_ptp._tcp.local` mDNS 服务发现、`NsdManager`、`camera-hotspot-mdns`。
3. **USB PTP**：`UsbManager`/`UsbDevice`/`UsbEndpoint`、`camera.usb.devices`、`cc.huevia/usb-attachment`、`requestUsbPermission`。
4. **前台保活**：`CameraRetentionService`（foregroundServiceType=connectedDevice）维持相机会话与 Wi-Fi。
5. **厂商指令**：DEX 中出现 `NIKON_PC_*`、`NIKON_QUEUE_*`、`CameraSettingsIFDPointer` 等，表明使用尼康厂商扩展命令。

## 5. 支持的尼康机型（从字符串提取）

`NIKON D750`、`NIKON D850`、`NIKON Z 5`、`NIKON Z 50`、`NIKON Z 6_2`、`NIKON Z 6_3`、`NIKON Z 7_2`、`NIKON Z 8`、`NIKON Z 9`、`NIKON Z f`、`NIKON Z fc`

## 6. 与 NikonBridge 的关系

NikonBridge 仅借鉴其**功能框架**（连接 → 传输 → 遥控 → 参数）与已公开的行业通用协议，全部代码、界面、命名、图标均独立编写，未使用原 APK 的任何代码或资产。

按需求，NikonBridge **明确不纳入**以下原 APK 能力：

| 原 APK 功能 | NikonBridge 处理 |
|---|---|
| QQ 登录 / 账号体系 | 未实现（无登录页、无账号） |
| AI 修图 / 多模态生成 API | 未实现（无 AI、无云端处理） |
| 在线更新 / preset-library / quota / tasks 接口 | 未实现（无任何在线业务） |
| RAW 冲印（LibRaw）/ 相框品牌素材 | 未实现（避免第三方资产与版权） |

保留并强化的是**本地能力**：相机连接、**读取相册**、**照片同步**（含 `.part` 断点续传、去重、自动导入）、遥控拍摄与参数读取。Manifest 中的 `INTERNET` 权限仅用于本机 Wi-Fi 局域网 PTP/IP socket（端口 15740），App 不访问任何外部服务器。

## 7. 分析方法局限

- Flutter/Dart AOT 代码为编译产物，类名与字符串可读但函数逻辑不可直接反编译；协议细节以公开标准与开源实现为准。
- 未进行动态抓包，实际网络请求时序需在真机上进一步验证。
