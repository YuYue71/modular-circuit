# 原初 Origo

[![Build](https://img.shields.io/github/actions/workflow/status/YuYue71/origo/build.yml?branch=main&label=build)](https://github.com/YuYue71/origo/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
![Fabric](https://img.shields.io/badge/Fabric-client-475569)

[中文](#中文) | [English](#english)

## 中文

[簡介](#簡介) | [功能](#功能) | [安裝](#安裝) | [使用方式](#使用方式) | [授權](#授權)

### 簡介

原初 (Origo) 是一款專為設計 Minecraft 機器而生的輔助模組, 適用於 Java 版 Fabric. 從構思, 搭建到除錯, 設計機器需要的資訊和工具都收在同一個介面裡. 只要裝在自己的遊戲裡, 伺服器不需安裝.

設計機器時, 很多關鍵是看不見的: 訊號走哪條路, 哪個元件先更新, 活塞會推動哪些方塊, 容器要放幾個物品才會輸出想要的訊號. 原初把這些直接標在世界裡, 再配上示波器, 計算器與資料編輯器, 讓你少靠猜測和反覆試錯, 把時間留給設計本身.

### 功能

功能分在五個分頁, 全部預設關閉, 需要哪個開哪個, 每個都能單獨綁快捷鍵.

| 分頁 | 能做什麼 |
| --- | --- |
| 視覺資訊 | 看清機器怎麼運作: 訊號路徑, 更新範圍, 計劃刻優先級, 活塞推動預覽, 準連接 (QC), 爆炸範圍, 生怪光照與實體資訊. 也有方塊, 實體與物品資料 (NBT) 編輯器, 用介面查看與修改, 不必手寫指令 |
| 輔助功能 | 搭建時少做重複操作, 也有日常小工具: 連鎖挖掘, 防生怪鋪設, 液體填充, 自動釣魚, 音符盒演奏 (文字樂譜, NBS 與 MIDI), 翻箱倒櫃 (標出裝有指定物品的容器) 與靈魂出竅 |
| 原版修正 | 修正原版的小麻煩: 互動防誤觸, 方塊同步校驗, Boss 血條合併, 音效過濾與伽瑪值覆寫 |
| 輔助工具 | 動手前先算好, 測試時量清楚: 紅石示波器與事件時間軸, 優先級排列, 進制與位元, 時脈頻率, 容器訊號, 珍珠炮, 訊號編碼, 比較器鏈與邏輯化簡 |
| 通用功能 | 指令巨集與指令輪盤 (常用的測試指令可綁成快捷鍵或放進輪盤), 快捷面板, 自動重連, TPS 與效能監視, 鞘翅體驗強化 (鞘翅與激流飛行的特效, 鏡頭, 儀表與音效) |

- 每個功能在遊戲內都附有說明與用法.
- 介面跟隨遊戲語言, 提供繁體中文, 簡體中文與英文.
- 想加入自己的功能, 可從 [新增功能教學](docs/adding-a-feature.md) 與 [API](docs/feature-api.md) 開始.

**選用擴充 OrigoBlack**. 另外提供的附加模組, 和原初在同一個 Release 發布, 不裝也不影響原初. 要使用時, 把同版本的 OrigoBlack JAR 和原初一起放進 `mods`. 預設權限等級 2 以上才會顯示它的分頁; 輸入 `/origo restrict off` 解除這項限制, `/origo restrict on` 恢復, `/origo restrict` 查看目前狀態. 請只在自己或允許的伺服器使用.

**伺服器選用 High Speed Chunk Guard**. 給允許高速飛行的伺服器使用的伺服器模組, 和原初在同一個 Release 發布: 玩家飛得太快時伺服器暫停跟隨, 不在沿路載入區塊, 慢下來後再放回. 原初不需要它, 只裝在伺服器上. 原初在別人的伺服器上限速一倍音速 (每秒 314 格); 伺服器用它的 `client-speed-limit` 開放速度後 (1.1.0 起), 原初 4.2.0 以上會改用開放的上限. 原始碼與設定見 [high-speed-chunk-guard](https://github.com/YuYue71/high-speed-chunk-guard).

### 安裝

1. 到 [Releases](https://github.com/YuYue71/origo/releases) 下載符合你 Minecraft 版本的 JAR, Release 標籤就是 Minecraft 版本.
2. 在同一個遊戲實例安裝 [Fabric Loader](https://fabricmc.net/use/installer/), [Fabric API](https://modrinth.com/mod/fabric-api) 與 [MaLiLib](https://modrinth.com/mod/malilib). 所需版本寫在該發行說明.
3. 關閉遊戲, 把原初的 JAR 放進實例的 `mods` 資料夾.
4. 進入世界輸入 `/origo`, 看到功能清單就完成了.

**更新**. 先備份 `config/origo/`, 再移除舊的 JAR, 每個實例只留一份原初. 從舊版更新時, 設定會自動沿用. 各版變更見 [CHANGELOG](CHANGELOG.md).

**自行建置**. 在專案根目錄執行 `./gradlew build` (Windows 為 `.\gradlew.bat build`), 原初的 JAR 在 `build/libs/`, OrigoBlack 的在 `origoblack/build/libs/`. 所需的 JDK 見 [build.gradle](build.gradle).

### 使用方式

| 操作 | 作用 |
| --- | --- |
| `Y + C` | 按住 Y 再按 C, 開啟功能清單 |
| `Y` | 單按 Y, 暫停或恢復所有功能, 個別設定會保留 |
| `/origo` | 用指令開啟功能清單, 快捷鍵衝突時使用 |

在清單中直接打字可搜尋全部分頁. 點功能列會展開說明, 快捷鍵與設定, 底部的 **說明** 有完整用法. 點快捷鍵欄位, 按下組合鍵後放開即可綁定.

遇到問題請到 [Issues](https://github.com/YuYue71/origo/issues) 回報, 附上遊戲, 載入器, 模組與相依模組的版本, 以及重現步驟.

### 授權

本專案採用 [MIT 授權](LICENSE).

- 優先級排列產生器源自 [Redstone Priority Calculator](https://github.com/YuYue71/redstone-priority-calculator).
- 珍珠炮計算器的砲台模型與設定檔格式來自 LegendsOfSky 的 [PearlCalculatorCore](https://github.com/LegendsOfSky/PearlCalculatorCore), 自訂 FTL 的計算方法移植自 DichuuCraft 的 [Pearl Calculator](https://github.com/DichuuCraft/pearl-calculator) (作者 Hadron67, hadroncfy), 兩者皆為 MIT 授權, 授權聲明保留在對應原始檔的檔頭. 功能參考 [Pearl Calculator RS](https://pcrs.lolicon.best/) (PCRS), 未使用其程式碼.

## English

[About](#about) | [Features](#features) | [Installation](#installation) | [Usage](#usage) | [License](#license)

### About

Origo (原初) is a helper mod made for designing Minecraft machines, for Fabric on Java Edition. From the first idea through building to debugging, it puts the information and tools machine design needs in one interface. Install it in your own game; servers need nothing.

Much of what matters in a machine is invisible while you design it: where a signal goes, which component updates first, which blocks a piston will push, how many items a container needs for the signal you want. Origo marks these in the world and adds a scope, calculators and data editors, so you spend less time guessing and retrying and more on the design itself.

### Features

Features sit in five tabs. All start off: turn on what you need, and give any of them its own key.

| Tab | What it does |
| --- | --- |
| Visuals | Shows how a machine works: signal paths, update ranges, scheduled tick priority, piston previews, quasi-connectivity (QC), explosion ranges, spawn light levels and entity info. Also block, entity and item data (NBT) editors to view and change data without typing commands |
| Assist | Cuts repetitive work while you build, plus everyday helpers: vein miner, spawn proofer, liquid filler, auto fish, notebot (text songs, NBS and MIDI), Rummage (marks containers holding the items you want) and Freecam |
| Vanilla fixes | Smooths small vanilla annoyances: interaction guard, block sync, boss bar stacking, sound filter and gamma override |
| Tools | Work it out before you build and measure it while you test: redstone scope with an event timeline, priority permutations, base and bitwise, clock frequency, container signal, pearl cannon, signal encoder, comparator chain and logic minimizer |
| General | Command macros and the command wheel (put the test commands you use often on a key or the wheel), quick panels, auto reconnect, tick and performance monitors, Elytra experience (effects, camera, HUD and sounds for elytra and riptide flight) |

- Every feature has its description and instructions in game.
- The interface follows the game's language, with Traditional Chinese, Simplified Chinese and English.
- To add your own features, start with the [worked example](docs/adding-a-feature.md) and the [API](docs/feature-api.md).

**OrigoBlack, an optional add-on**. A separate mod released with Origo in the same release; Origo works the same without it. To use it, put the OrigoBlack JAR of the same version in `mods` next to Origo. By default its tab shows only at permission level 2 or higher; run `/origo restrict off` to lift that, `/origo restrict on` to bring it back and `/origo restrict` to see the current state. Use it only on your own servers or where it is allowed.

**High Speed Chunk Guard, an optional server mod**. For servers that allow very fast flight, released with Origo in the same release: while a player flies too fast the server stops following them and loads no chunks along the way, then puts them back once they slow down. Origo does not need it; it goes on the server only. Origo keeps under Mach 1 (314 blocks per second) on other people's servers; once a server opens a speed with its `client-speed-limit` (since 1.1.0), Origo 4.2.0 and later take that limit instead. Source and settings: [high-speed-chunk-guard](https://github.com/YuYue71/high-speed-chunk-guard).

### Installation

1. Download the JAR for your Minecraft version from [Releases](https://github.com/YuYue71/origo/releases). Release tags are Minecraft versions.
2. Install [Fabric Loader](https://fabricmc.net/use/installer/), [Fabric API](https://modrinth.com/mod/fabric-api) and [MaLiLib](https://modrinth.com/mod/malilib) in the same game instance. The release notes list the versions it needs.
3. Close the game and put the Origo JAR in the instance's `mods` folder.
4. Enter a world and run `/origo`. When the feature list opens, you are done.

**Updating**. Back up `config/origo/`, then remove the old JAR; keep one copy of Origo per instance. Updating from an older version, your settings carry over by themselves. See the [changelog](CHANGELOG.md) for each version's changes.

**Building**. Run `./gradlew build` (on Windows `.\gradlew.bat build`) in the repository root; Origo's JAR lands in `build/libs/` and OrigoBlack's in `origoblack/build/libs/`. See [build.gradle](build.gradle) for the JDK it needs.

### Usage

| Input | Action |
| --- | --- |
| `Y + C` | Hold Y and tap C to open the feature list |
| `Y` | Tap Y alone to pause or resume all features, keeping their settings |
| `/origo` | Open the feature list by command, for when a key conflicts |

Type in the list to search every tab. Click a feature row to open its description, key and settings; **Help** at the bottom has the full instructions. Click a key field, press a combination and release it to bind it.

Report problems under [Issues](https://github.com/YuYue71/origo/issues) with your game, loader, mod and library versions and the steps to reproduce.

### License

Origo uses the [MIT license](LICENSE).

- The priority permutation tool comes from [Redstone Priority Calculator](https://github.com/YuYue71/redstone-priority-calculator).
- The pearl cannon calculator takes its cannon model and settings file format from [PearlCalculatorCore](https://github.com/LegendsOfSky/PearlCalculatorCore) by LegendsOfSky, and its Custom FTL method is ported from [Pearl Calculator](https://github.com/DichuuCraft/pearl-calculator) by DichuuCraft (author Hadron67, hadroncfy). Both are under the MIT license, and their notices are kept in the headers of the matching source files. Its features follow [Pearl Calculator RS](https://pcrs.lolicon.best/) (PCRS); none of its code is used.
