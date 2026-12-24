# soundcore 私有协议笔记（V1，Liberty 5 Pro / D1203）

> 全部来自对 soundcore App 5.0.40 的内存 dex 反编译 + 真机 RFCOMM 抓包，并在真机上逐条验证。
> 仅记录本项目用到的部分。

## 1. 传输

- 经典蓝牙 **RFCOMM / SPP**，SDP UUID `0cf12d31-fac3-4553-bd80-d6832e7b3956`（service `com.anker.soundcore`），
  实际 **channel = 15**。不是 BLE GATT（GATT 只做配对/少量信息）。
- 另有 OTA 专用 SPP 服务 `66666666-6666-6666-6666-666666666666` (channel 4, `com.anker.soundcore.stream`)，本项目未实现。

## 2. 帧格式

```
手机 → 耳机 :  08 EE 00 00 00 | cmdSet | cmdId | LEN | payload … | CRC
耳机 → 手机 :  09 FF 00 00 01 | cmdSet | cmdId | LEN | payload … | CRC
```
- `cmdSet` 第 5 字节，**不是序号**（同一条命令每次都是固定值）
- `LEN` = 整帧字节数（含头到 CRC）；`CRC` = 它之前所有字节求和 & 0xFF
- **payload 前面有 1 个 0x00 字节**（App 的 `V1FrameEncoder` 统一加的），下面写的 payload 都含这个 0x00

## 3. 设备信息（TLV）

请求 `cmdSet 0x01 / cmdId 0x01 / payload 00` → 回复一条 155 字节的 TLV 列表（`tag:1B len:1B value`）

| tag | 含义 |
|---|---|
| `0x03` `0x04` `0x08` | 左耳 / 右耳 / 充电仓 电量（2B，高字节 0x80 是标志位，低 7 位是百分比） |
| `0x05` `0x06` | 左/右 固件版本 ASCII（`06.67`） |
| `0x07` | 序列号 |
| `0x09` | 充电仓固件（`01.54`） |
| `0x0b` | 当前 EQ 索引（`FE FE` = HearID/自定义） |
| `0x0c` | 8 个 float = 当前 EQ 曲线 |
| `0x0d`–`0x18` | 一组 2 字节对，含义未完全解出 |

**电量推送**：`cmdSet 0x01 / cmdId 0x03 / payload 00 LL RR CC`（设备主动发，边充边变会自己推）

## 4. 环境音（ANC）

- 设置：`cmdSet 0x06 / cmdId 0x81 / payload 00 | mode`
- `mode`（APK 枚举 `AncMode`）：**0 = 降噪 (ANC) · 1 = 通透 · 2 = 正常 · 3 = 自适应**
- ack：`06 81 0A 00`；随后设备推状态帧 `… 06 01 11 00 MM 00 00 01 01 00 …`（`payload[1] = mode`）
- 查询状态：`08 EE 00 00 00 06 01 0A 00 07` → 回上一条状态帧

## 5. FuncSwitch（功能开关）· cmdSet 0x41

| 动作 | cmdId | payload |
|---|---|---|
| 设开关 | `0x88` | `00 | funcId | 01/00` → ack 同形 |
| 查开关 | `0x08` | `00 | funcId` → 回 `00 | funcId | 01/00` |
| 设提示音 | `0x87` | `00 | toneId | 01/00` |
| 查提示音 | `0x07` | `00 | toneId` → 回 `00 | toneId | 01/00` |

`FuncSwitchId`（APK 枚举）：

```
0 TOUCH_LOCK 触控锁定      1 GAME_MODE 游戏模式       2 LDAC
3 DUAL_CONNECT 一拖二       4 THREE_D_EFFECT 3D音效    5 BASS_UP
6 ADAPTIVE_VOLUME 自适应音量 7 ANC_ENHANCED 聆听增强    8 WEAR_DETECTION 佩戴检测
9 LEAKY_COMPENSATION 漏音补偿 10 SIDE_TONE            11 WIND_NOISE_SUPPRESSION 防风噪
12 ADAPTIVE_EQ 自适应EQ*    13 HEAR_ID                14 EASY_CHAT
15 SLEEP_DATA              16 AUTO_OPTIMIZE_PRESSURE   17 SPATIAL 空间音频
18 LARGE_NOISE_SUPPRESSION 19 VOICE_CONTROL 语音控制    20 SUPER_AUDIO 超分音频
21 ENC_WHISPER             31 AI_SOUND_EFFECT
```

\* `ADAPTIVE_EQ` 只在 A3130/A3133/A3135 的 `AdaptiveSoundActivity` 出现，**D1203 没有这个入口**。
Liberty 5 Pro 上用到的是 `17, 2, 8, 3, 14, 20`。

`PromptToneId`：`0 TOUCH_TONE · 1 LOW_BATTERY_TONE · 2 SHUTDOWN_TONE · 3 IN_EAR_TONE · 4 CONNECT_TONE · 5 MODE_SWITCH_TONE · 6 AMBIENT_SWITCH_TONE`

## 6. 自动关机

`cmdSet 0x01 / cmdId 0x86 / payload 00 | 01 | index`
index 对应 `A3952PowerOffModel.POWER_OFF_OPTIONS = {30, 60, 90, 120}`（A3953 系列是 `{10,20,30,60}`）。
设备**不回报**当前值（TLV 里也没有），模块用本地 prefs 记住上次选择。

## 7. 逐段 EQ（音效预设）

`cmdSet 0x03 / cmdId 0x8A`

```
00 | eqIndex(u16 LE) | switchState | hearIdTestState | hearIdTime(u32 LE)
   | bandCount | [type:1B | gain:f32 | freq:f32 | Q:f32] × bandCount
```

D1203 的四个预设（来自 `D1203HearId5EqPresets.PRESETS`）：

| eqIndex | 名称 | 频段 (type, gain, freq, Q) |
|---|---|---|
| 0 | Anker 经典 | (1,3.0,30,0.3) (1,1.0,50,1.0) (2,1.5,7500,0.7) |
| 1 | 人声清晰 | (0,-0.9,374,0.7) (1,2.4,607,0.3) (2,3.0,7024,0.7) (1,5.0,3200,0.7) |
| 2 | 澎湃低音 | (1,6.0,80,0.5) (1,2.0,200,2.5) (1,-1.5,522,1.3) (1,1.5,3900,0.5) |
| 3 | 舒缓静谧 | (1,3.0,75,0.7) (1,4.0,197,2.5) (1,-5.0,3040,1.3) (2,1.0,5600,0.7) |

（4 段时整帧 = 71 字节（`0x47`），和 App 抓到的帧逐字节一致。）

## 8. 空间音频 / 3D Dolby

`cmdSet 0x10 / cmdId 0x81 / payload 00 | open | effect | sound`

- `effect` (`SpatialEffectMode`)：1 = 固定，2 = 头部追踪
- `sound` (`SpatialSoundMode`)：0 音乐 · 1 播客 · 2 电影 · 3 游戏

抓包例子：`… 10 81 0d 00 01 02 00 97` = open=1, effect=2, sound=0。

## 9. 查找设备

`cmdSet 0x10 / cmdId 0x89 / payload 00 | left | right | box` → ack `10 89 0A 00`。

- App 对这个型号只提供左/右耳（`A3936FindDeviceVM` 只有 isLeftFinding / isRightFinding）；
- 入仓/充电的耳机不会响；充电仓没有蜂鸣器，`box` 位对 D1203 无效果。

## 10. 没做的事

- OTA（走另一条 SPP 服务，固件包来自 Anker 服务器，需要账号）——未实现
- 设备名称、充电仓语言、贴合度测试 —— 未实现
- HearID 测听流程 —— 未实现
