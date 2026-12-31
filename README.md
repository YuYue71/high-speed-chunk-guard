# High Speed Chunk Guard

![Version](https://img.shields.io/badge/version-1.2.0-2563eb)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
![Fabric](https://img.shields.io/badge/Fabric-server-475569)
![Minecraft](https://img.shields.io/badge/Minecraft-1.20.4-16a34a)

[中文](#中文) | [English](#english)

## 中文

[簡介](#簡介) | [功能](#功能) | [安裝](#安裝) | [使用方式](#使用方式) | [授權](#授權)

### 簡介

High Speed Chunk Guard 是 Minecraft Java 1.20.4 的 Fabric 伺服器模組, 給允許玩家高速飛行的伺服器使用. 玩家用鞘翅飛到每秒數百甚至數千格時, 原版伺服器會跟著載入, 生成並傳送沿路的區塊, 整台伺服器因此卡頓. 這個模組在玩家飛得太快時暫停跟隨, 等他慢下來再把他放到自己畫面上的位置, 沿路不再載入區塊.

它是為 [原初 Origo](https://github.com/YuYue71/origo) 的鞘翅體驗強化而做, 但玩家不必安裝原初, 原初也不需要它.

### 功能

- 停住: 滑翔速度超過 `start-speed` (預設每秒 200 格) 時, 伺服器不再移動這位玩家, 身體留在原處; 玩家在自己的畫面上照常飛, 只是這段期間看不到新地形.
- 看得到飛行 (1.2.0 起): 其他玩家看到的是他真正飛到的位置, 不是留在原處的身體, 沿路仍不載入區塊. 以旁觀者模式附身他, 或用原版騎乘機制坐在他身上的玩家 (例如透過 Player Ladder) 會跟著飛, 中途離開則回到身體所在的起點.
- 放回: 速度低於 `resume-speed` (預設每秒 67 格), 落地, 不再滑翔, 5 秒沒有移動封包或下線時, 身體移到玩家畫面上的位置. 會先在背景載好終點的區塊 (最多等 10 秒) 再放人, 落在地形裡或世界底部以下時放到正上方的地表.
- 停住中的身體不移動, 也不累積摔落距離; 伺服器傳送玩家, 玩家死亡或換世界時立刻結束停住.
- 預設不在地獄這類有頂的維度啟動, 可設定讓管理員略過, 每次停住與放回都寫進伺服器日誌.
- 開放速度 (1.1.0 起, 預設關閉): 設定 `client-speed-limit` 後, 伺服器告訴玩家的客戶端模組在這裡可以飛多快. 原初在別人的伺服器預設限速一倍音速 (每秒 314 格), 4.2.0 起收到後改用伺服器開放的上限, 玩家不必另裝擴充. 只在玩家會被停住的地方生效 (略過的管理員與預設的有頂維度不算).

### 安裝

1. 到原初的 [Release 1.20.4](https://github.com/YuYue71/origo/releases/tag/1.20.4) 下載 `high-speed-chunk-guard-1.2.0+mc1.20.4.jar`.
2. 伺服器需要 Fabric Loader 0.15 以上與 Fabric API. 把 JAR 放進伺服器的 `mods` 資料夾後重啟.
3. 第一次啟動會建立設定檔 `config/high-speed-chunk-guard.yml`. 從 1.0.0 升級時既有設定檔不會自動加新項目, 要用 `client-speed-limit` 時請自己加一行.

玩家端不必安裝. 模組只在專用伺服器載入, 單人與區網世界不受影響.

> **注意**: 放回時伺服器採信玩家客戶端回報的位置, 所以只適合本來就信任玩家移動的伺服器, 例如已開啟 Carpet 的 `antiCheatDisabled`. 需要防作弊的伺服器請不要安裝.

**自行建置**. 執行 `./gradlew build` (Windows 為 `.\gradlew.bat build`), JAR 在 `build/libs/`. 需要 JDK 17.

### 使用方式

設定檔 `config/high-speed-chunk-guard.yml`, 改完用 `/chunkguard reload` 重新讀取:

| 設定 | 預設 | 作用 |
| --- | --- | --- |
| `enabled` | `true` | 開啟或關閉 |
| `start-speed` | `200` | 滑翔速度超過這個值 (格/秒) 就停住 |
| `resume-speed` | `67` | 速度低於這個值 (格/秒) 就放回, 必須小於 `start-speed` |
| `ceiling-dimensions` | `false` | 在地獄這類有頂的維度也停住 |
| `exempt-ops` | `false` | 管理員 (權限等級 2 以上) 永遠不停住 |
| `log` | `true` | 每次停住與放回都寫進伺服器日誌 |
| `client-speed-limit` | `0` | 開放給玩家客戶端模組的速度 (格/秒): `0` 不告知, `-1` 不限; 開放時 `start-speed` 請保持在 340 以下, 超過約 340 格/秒原版會把玩家拉回 |

| 指令 | 作用 |
| --- | --- |
| `/chunkguard` 或 `/chunkguard status` | 顯示使用中的設定, 各世界目前載入的區塊數與停住中的玩家 |
| `/chunkguard reload` | 重新讀取設定檔, 讀不懂的值保留預設並列出 |

指令需要權限等級 2.

遇到問題請到 [Issues](https://github.com/YuYue71/high-speed-chunk-guard/issues) 回報, 附上伺服器, 載入器與模組的版本, 以及伺服器日誌裡 High Speed Chunk Guard 的紀錄.

### 授權

本專案採用 [MIT 授權](LICENSE).

## English

[About](#about) | [Features](#features) | [Installation](#installation) | [Usage](#usage) | [License](#license)

### About

High Speed Chunk Guard is a Fabric server mod for Minecraft Java 1.20.4, for servers that let players fly very fast. When a player flies an elytra at hundreds or thousands of blocks per second, a vanilla server loads, generates and sends every chunk along the way, and the whole server lags. This mod stops following a player who flies too fast and, once they slow down, puts them where their own screen shows them, so no chunks load along the way.

It was made for the Elytra experience of [Origo](https://github.com/YuYue71/origo), but players do not need Origo, and Origo does not need it.

### Features

- Park: while a player glides faster than `start-speed` (200 blocks per second by default), the server stops moving them and their body waits where it was. They keep flying on their own screen, but see no new terrain meanwhile.
- Visible flight (since 1.2.0): other players see them where they really fly, not the body that waits, and still no chunks load along the way. A spectator looking through their eyes, or a player riding them by vanilla's riding (for example with Player Ladder), flies along, and is back at the start, where the body waits, when they let go midway.
- Resume: when they slow below `resume-speed` (67 blocks per second by default), land, stop gliding, send no movement for 5 seconds or leave the game, their body moves to where their screen shows them. The chunks there load in the background first (for up to 10 seconds); a spot inside terrain or below the bottom of the world is moved up to the surface above it.
- A parked body does not move or build up fall distance. A teleport by the server, death or a change of world ends the park at once.
- Off in dimensions with a roof such as the Nether by default, with an option to never park operators, and each park and resume written to the server log.
- Open speed (since 1.1.0, off by default): with `client-speed-limit` set, the server tells players' client mods how fast they may fly here. Origo keeps under Mach 1 (314 blocks per second) on other people's servers, and from 4.2.0 takes the server's limit instead once told, so players need no add-on. It holds only where players are parked (not for exempt operators, nor in roofed dimensions by default).

### Installation

1. Download `high-speed-chunk-guard-1.2.0+mc1.20.4.jar` from Origo's [release 1.20.4](https://github.com/YuYue71/origo/releases/tag/1.20.4).
2. The server needs Fabric Loader 0.15 or newer and Fabric API. Put the JAR in the server's `mods` folder and restart it.
3. The first start writes the settings file `config/high-speed-chunk-guard.yml`. An upgrade from 1.0.0 does not add new settings to an existing file; add a `client-speed-limit` line yourself to use it.

Players need nothing. The mod loads on dedicated servers only; singleplayer and LAN worlds are not affected.

> **Note**: on resume the server takes the player's client at its word for where it ended up, so use this only on a server that already trusts players' movement, for example one with Carpet's `antiCheatDisabled` on. Do not install it on a server that needs to stop cheating.

**Building**. Run `./gradlew build` (on Windows `.\gradlew.bat build`); the JAR lands in `build/libs/`. It needs JDK 17.

### Usage

The settings file is `config/high-speed-chunk-guard.yml`; after editing it, run `/chunkguard reload`:

| Setting | Default | Effect |
| --- | --- | --- |
| `enabled` | `true` | Turns the guard on or off |
| `start-speed` | `200` | A gliding player faster than this (blocks per second) is parked |
| `resume-speed` | `67` | A parked player slower than this (blocks per second) is put back; must be lower than `start-speed` |
| `ceiling-dimensions` | `false` | Also park players in dimensions with a roof, such as the Nether |
| `exempt-ops` | `false` | Never park operators (permission level 2 and up) |
| `log` | `true` | Write each park and resume to the server log |
| `client-speed-limit` | `0` | The speed opened to players' client mods (blocks per second): `0` tells nothing, `-1` means no limit. While it is open, keep `start-speed` under 340; past about 340 blocks per second vanilla pulls players back |

| Command | Effect |
| --- | --- |
| `/chunkguard` or `/chunkguard status` | Shows the settings in use, the chunks each world holds loaded now and the players parked |
| `/chunkguard reload` | Reads the settings file again; values that do not parse keep their defaults and are listed |

The commands need permission level 2.

Report problems under [Issues](https://github.com/YuYue71/high-speed-chunk-guard/issues) with your server, loader and mod versions and the High Speed Chunk Guard lines from the server log.

### License

High Speed Chunk Guard uses the [MIT license](LICENSE).
