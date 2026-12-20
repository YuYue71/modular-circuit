# Modular Circuit | 模組電路

[![Build](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml/badge.svg)](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
![Fabric](https://img.shields.io/badge/Fabric-client-475569)

[中文](#中文) | [English](#english)

## 中文

[專案簡介](#專案簡介) | [功能](#功能) | [安裝與更新](#安裝與更新) | [使用方式](#使用方式) | [疑難排解](#疑難排解) | [建置與擴充](#建置與擴充) | [授權與來源](#授權與來源)

### 專案簡介

Modular Circuit (模組電路) 是 Minecraft Java 版的 Fabric 客戶端模組. 你可以在同一份清單搜尋紅石工具, 調整快捷鍵, 也能用總開關暫停功能並保留偏好. 伺服器無須安裝.

專案持續維護, 將逐步擴充模擬電路, 數位電路與訊號編碼工具, 並規劃支援更多 Minecraft 版本. 實際支援範圍以你選用的建置為準.

### 功能

- **功能管理**. 依名稱, 說明或 ID 搜尋, 依分類瀏覽, 或只看已啟用及已修改的項目.
- **紅石優先級排列計算器**. 輸入元件標籤, 逐筆比較排列順序, 選取結果查看流程並複製.
- **介面語言**. 跟隨 Minecraft 語言設定, 提供繁體中文, 簡體中文與英文. 缺少翻譯的項目使用英文.
- **開發者介面**. 以原始碼註冊開關型, 按住型或單次執行的功能, 共用設定, 快捷鍵和管理介面.

### 安裝與更新

1. **確認遊戲實例**. 在啟動器查看你要使用的 Minecraft 版本與模組載入器. 同一台電腦的不同實例可以使用不同版本.
2. **選擇相符的檔案**. 在 [Releases](https://github.com/YuYue71/modular-circuit/releases) 查找符合該實例的 JAR. 若尚無合適的發行檔, 可在 [GitHub Actions](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml) 選擇本庫成功的建置, 核對該次提交支援的遊戲版本後下載並解壓縮 `modular-circuit` 產物. 也可以自行建置.
3. **核對相依需求**. 依所選檔案的發行說明或 JAR 內的 `fabric.mod.json` 查看 `depends`. 使用與該遊戲版本相容的 Java, [Fabric Loader](https://fabricmc.net/use/installer/), [Fabric API](https://modrinth.com/mod/fabric-api) 和 [MaLiLib](https://modrinth.com/mod/malilib). 從原始碼建置時, 請查看對應提交的 [模組宣告](src/main/resources/fabric.mod.json) 和 [建置設定](gradle.properties).
4. **安裝到客戶端**. 關閉遊戲, 將模組 JAR 和所需的前置模組放進該實例的 `mods` 目錄. Prism Launcher 使用者也可以在實例的模組頁面加入檔案. 請勿將原始碼壓縮檔或 `-sources.jar` 當作模組安裝.
5. **進入世界驗證**. 輸入 `/modularcircuit`. 若能看到管理清單, 就可以選取工具開始使用.

**更新時**先備份 `config/modular_circuit/`, 再停用或移出舊 JAR. 每個實例只保留一份啟用的 Modular Circuit. 跨遊戲版本更新時, 建議先複製實例測試, 並重新核對所有相依需求. 版本變更可查閱 [CHANGELOG](CHANGELOG.md).

### 使用方式

| 預設操作 | 用途 |
| --- | --- |
| `Y + C` | 按住 Y 再按 C, 開啟管理清單 |
| `Y + X` | 暫停或恢復功能, 保留個別設定 |
| `P` | 開啟紅石優先級排列計算器 |
| `/modularcircuit` | 使用客戶端指令開啟清單, 適合快捷鍵衝突時使用 |

在清單點選快捷鍵欄位, 按下組合鍵後放開即可儲存. 錄製時按 `Backspace` 清除, 按 `Esc` 取消. 點選 `...` 可調整該功能提供的設定. **重設結果**會重設所有符合篩選條件的功能, 包含其他頁面的項目.

#### 試算一組排列

1. 開啟計算器, 把輸入欄改成 `A,B,C`, 點選 **產生排列**.
2. 清單會列出 6 組結果. 選取 `B, A, C` 那一列, 右側會依序顯示 B, A, C.
3. 點選 **複製目前** 取得選取的順序. 若要保留完整清單, 可在畫面允許的筆數內使用 **複製全部**.

`ABC` 會拆成三個單字元標籤. 多字元名稱請使用半形逗號分隔, 例如 `Input,Clock,Output`. 每個標籤必須唯一且不可留空. 若排列過多, 請減少元素.

**結果如何解讀**. 計算器依模型列舉可能順序, 供你比較電路假設. 它沒有讀取世界的計劃刻佇列, 因此無法用排列結果判定實際執行順序.

### 疑難排解

| 情況 | 處理方式 |
| --- | --- |
| 啟動器提示缺少依賴 | 對照錯誤訊息與該 JAR 的 `depends`, 確認所有檔案屬於同一個遊戲版本與載入器. |
| 按 P 開啟其他介面 | 用指令開啟清單並改綁快捷鍵. 若從獨立版計算器升級, 可先停用舊模組. |
| 找不到計算器 | 切回 **全部**, 清空搜尋及篩選. **已啟用** 只顯示已開啟的開關型功能. |
| 工具無法啟動 | 檢查總開關, 關閉聊天輸入欄後再試. 部分功能需要先進入世界. |
| 想復原設定 | 關閉遊戲並另存目前的 `config/modular_circuit/config.json`. 若有可用的 `config.json.bak`, 可將副本還原為 `config.json`. |

如需[回報問題](https://github.com/YuYue71/modular-circuit/issues), 請附上遊戲, 載入器, 模組及相依模組版本, 重現步驟, 預期與實際結果, 以及已移除個人資訊的相關紀錄.

### 建置與擴充

依所選提交的 [Gradle 建置檔](build.gradle) 準備相容的 JDK. 在專案根目錄執行 Windows 的 `.\gradlew.bat build` 或 macOS / Linux 的 `./gradlew build`. 可安裝的 JAR 位於 `build/libs/`.

新增工具時, 先選擇功能介面, 再於 [Features.register](src/main/java/tw/yuyue/modularcircuit/Features.java) 註冊並補上語系文字. 可從 [新增功能教學](docs/adding-a-feature.md) 開始, 並參閱 [API](docs/feature-api.md), [翻譯指南](docs/localization.md) 與 [貢獻方式](CONTRIBUTING.md).

### 授權與來源

本專案採用 [MIT 授權](LICENSE). 排列計算器源自 [Redstone Priority Calculator](https://github.com/YuYue71/redstone-priority-calculator).

## English

[About](#about) | [Features](#features) | [Installation and updates](#installation-and-updates) | [Usage](#usage) | [Troubleshooting](#troubleshooting) | [Building and extending](#building-and-extending) | [License and credits](#license-and-credits)

### About

Modular Circuit is a client-side Fabric mod for Minecraft Java Edition. Search for redstone tools, change keyboard shortcuts and pause tools together without losing individual preferences. No server installation is required.

The project is actively maintained. Plans include tools for analog circuits, digital logic and signal encoding, along with builds for additional Minecraft versions. Check the build you choose for actual compatibility.

### Features

- **Feature manager**. Search by name, description or ID. Browse by category or filter for enabled and modified features.
- **Redstone priority calculator**. Enter labels, compare permutations, inspect a sequence and copy results.
- **Language support**. The interface follows Minecraft's language setting. Traditional Chinese, Simplified Chinese and English are available, with English fallback for missing translations.
- **Source API**. Register toggle, hold and one-shot tools that share the same settings, hotkeys and menu.

### Installation and updates

1. **Check your instance.** Find the Minecraft version and mod loader in your launcher. Different instances can target different versions.
2. **Choose a matching build.** Look for a compatible JAR under [Releases](https://github.com/YuYue71/modular-circuit/releases). If none is available, open a successful [GitHub Actions build](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml) from this repository. Check the Minecraft target of that commit, then download and extract the `modular-circuit` artifact. You can also build from source.
3. **Match the dependencies.** Check the release notes or the `depends` section of `fabric.mod.json` inside your chosen JAR. Use compatible versions of Java, [Fabric Loader](https://fabricmc.net/use/installer/), [Fabric API](https://modrinth.com/mod/fabric-api) and [MaLiLib](https://modrinth.com/mod/malilib). For source builds, check the [mod metadata](src/main/resources/fabric.mod.json) and [build properties](gradle.properties) at the same commit.
4. **Install on the client.** Close the game. Place the mod JAR and required library mods in the instance's `mods` folder. In Prism Launcher, you can also add the files through the instance's Mods page. Skip source archives and `-sources.jar` files.
5. **Verify installation.** Enter a world and run `/modularcircuit`. The feature manager should open.

**Before updating**, back up `config/modular_circuit/` and disable or move the old JAR. Keep only one copy of Modular Circuit enabled per instance. When changing Minecraft versions, try a copy of the instance first and check all dependencies again. See the [changelog](CHANGELOG.md) for changes.

### Usage

| Default input | Action |
| --- | --- |
| `Y + C` | Hold Y and tap C to open the feature manager |
| `Y + X` | Suspend or resume tools while keeping preferences |
| `P` | Open the redstone priority calculator |
| `/modularcircuit` | Open the menu even if the keyboard shortcut conflicts |

Click a binding, press the new combination and release to save. During recording, `Backspace` clears the binding and `Esc` cancels. Click `...` for feature-specific settings when available. **Reset results** affects every matching feature, including those on other pages.

#### Try a permutation

1. Open the calculator, replace the input with `A,B,C` and click **Generate**.
2. You should see six rows. Select the row for `B, A, C` to see B, A and C in that order on the right.
3. Use **Copy row** to copy the selected sequence. **Copy all** copies the list when it fits within the limit shown by the tool.

`ABC` splits into three single-character labels. For longer names, use commas as in `Input,Clock,Output`. Labels must be unique and nonempty. If there are too many permutations, reduce the number of labels.

**Interpreting results.** The calculator uses a model to enumerate possible orders for comparing circuit hypotheses. It has no access to the world's scheduled tick queue, so these results cannot establish the actual execution order.

### Troubleshooting

| Symptom | What to check |
| --- | --- |
| The loader reports a missing dependency | Compare the error with the JAR's `depends` entries. Check the game version and loader for every file. |
| P opens a different screen | Open the menu with the command and rebind the key. If migrating from the standalone calculator, disable the old mod. |
| The calculator is missing | Select **All** and clear the search and filters. **Enabled** shows only toggles that are on. |
| A tool does not run | Check the master switch and close chat. Some tools require an active world. |
| You need to restore preferences | Close the game and save a copy of `config/modular_circuit/config.json`. If a usable `config.json.bak` exists, copy it to `config.json`. |

When [reporting an issue](https://github.com/YuYue71/modular-circuit/issues), include game, loader, mod and library versions, reproduction steps, expected and actual behavior, and relevant log excerpts with personal information removed.

### Building and extending

Choose a JDK compatible with the selected commit's [Gradle build](build.gradle). Run `.\gradlew.bat build` on Windows or `./gradlew build` on macOS or Linux from the repository root. Find the installable JAR under `build/libs/`.

Choose a feature interface, register your tool in [Features.register](src/main/java/tw/yuyue/modularcircuit/Features.java) and add translations. Start with the [worked example](docs/adding-a-feature.md), then see the [API](docs/feature-api.md), [localization guide](docs/localization.md) and [contributing guide](CONTRIBUTING.md).

### License and credits

Modular Circuit uses the [MIT license](LICENSE). The calculator originates from [Redstone Priority Calculator](https://github.com/YuYue71/redstone-priority-calculator).
