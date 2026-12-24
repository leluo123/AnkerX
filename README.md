# AnkerX

> 把系统的「设备空间」变成 soundcore 耳机控制中心。
> 一个只作用于 `com.heytap.mydevices` 的 LSPosed 模块。

<p align="center">
  <img src="media/screenshot.png" width="320" alt="AnkerX 卡片"/>
</p>

<p align="center">
  <a href="media/AnkerX_intro.mp4">▶ 观看 42 秒产品介绍视频</a>（1080×1920 · 30fps · 字幕 <a href="media/AnkerX_intro.srt">srt</a>）
</p>

---

## 这是什么

在 realme / ColorOS 的「设备空间」里，耳机详情页原本只显示电量，想切降噪、换音效只能跳去
soundcore App。**AnkerX 只改这一个页面**：在耳机图标下面注入一张和系统原生卡片同款的卡片——

- **左耳 / 右耳 / 充电仓**三格电量（随设备上报实时刷新）
- **环境音**：降噪 · 自适应 · 正常 · 通透 四档
- **音效**：Anker 经典 · 人声清晰 · 澎湃低音 · 舒缓静谧 四个预设
- **空间音频**：关 · 固定 · 头部追踪
- **自动关机**：30 / 60 / 90 / 120 分
- **提示音**：佩戴提示音 · 触控提示音 · 低电提示音
- **更多功能**：空间音频、LDAC、佩戴检测、一拖二、EasyChat、超分音频
- **查找设备**：左耳 / 右耳 / 充电仓

所有按钮的状态**不是本地猜的**：连接后逐项向耳机查询（FuncSwitch `0x08` / 提示音 `0x07`），
按设备回报高亮。

> 测试机型：realme RMX5090（Android 17 / API 37）· LSPosed 2.2.2 (API 102) · KernelSU
> 耳机：soundcore Liberty 5 Pro（代号 D1203）· 固件 06.67

## 它是怎么工作的

```
设备空间详情页 (com.heytap.mydevices)
        │  LSPosed hook: BluetoothDeviceDetailPanelFragment.initView(View)
        ▼
   DeviceHub  ──  在 links_preference_container 之前插入卡片 (同容器、一起滚动)
        │
   AnkerBle   ──  RFCOMM/SPP 直连耳机 (SDP UUID 0cf12d31-…，channel 15)
        │
   Proto      ──  soundcore 私有 V1 帧: 08 EE 00 00 00 | cmdSet | cmdId | LEN | payload | CRC
```

- **不用 soundcore App**：不开 App、不登录账号、不占后台
- **不改系统**：不 hook SystemUI，作用域只有 `com.heytap.mydevices` 一个包
- **纯 Java**：无第三方依赖，`javac + d8 + aapt2 + apksigner` 即可构建

协议的完整拆解（命令号、payload 布局、TLV 字段、D1203 的 EQ 预设表……）见
[docs/PROTOCOL.md](docs/PROTOCOL.md)。

## 安装

1. 手机已 root 并安装 **LSPosed**（Zygisk 或 Riru 版皆可）。
2. 安装 `AnkerX.apk`（Release 里有，或自己构建）。
3. LSPosed → 模块 → 勾选 AnkerX → **作用域只勾「设备空间」(com.heytap.mydevices)**。
4. 重启设备空间进程（或重启手机），打开「设备空间 → 你的耳机」即可看到卡片。

## 构建

```bash
cd module
bash build.sh          # 需要 Android SDK build-tools 36.x 和 JDK 11+ (javac)
# 产物: module/AnkerX.apk
```

`build.sh` 使用 `src/` 下自带的 Xposed API stub 编译，然后删掉 stub 的 class，
再把 `assets/xposed_init` 写成入口类，最后 `zipalign` + `apksigner` 签名。

## 目录结构

```
AnkerX/
├── module/
│   ├── src/com/hermes/ankerx/
│   │   ├── MainHook.java     LSPosed 入口（只分发给 com.heytap.mydevices）
│   │   ├── MyDevices.java    hook 设备空间详情页 → 挂卡片 / 启动蓝牙 / RAW 调试广播
│   │   ├── DeviceHub.java    卡片 UI：电量 / 环境音 / 折叠菜单（手风琴）/ 状态高亮
│   │   ├── AnkerBle.java     RFCOMM 客户端：连接、收帧、轮询、状态查询
│   │   ├── Proto.java        V1 帧编解码：TLV 电量、环境音模式、各命令 payload
│   │   └── T.java            日志
│   ├── res/values/strings.xml
│   ├── assets/xposed_init
│   ├── AndroidManifest.xml
│   └── build.sh
├── docs/PROTOCOL.md          蓝牙协议逆向笔记
├── media/                    截图 / 产品视频
└── README.md
```

## 调试

往设备空间进程发一条任意 hex 帧（会原样经 RFCOMM 发给耳机）：

```bash
adb shell su -c 'am broadcast -a com.hermes.ankerx.RAW -p com.heytap.mydevices \
  --es hex "08 ee 00 00 00 06 81 0b 00 01 89"'   # 切到「降噪」
```

模块日志在 LSPosed 的 verbose log，关键字 `AnkerX`：

```bash
adb shell su -c 'ls -t /data/adb/lspd/log/verbose_*.log | head -1 | xargs grep -a AnkerX | tail -30'
```

## 免责声明

本项目与 Anker / soundcore、OPPO / realme 均无关联。协议信息来自对已购设备与
已安装 App 的互操作分析，仅供学习、个人使用与研究。使用本模块造成的任何问题
由使用者自负；请勿用于商业分发或破坏设备。

## License

[MIT](LICENSE)
