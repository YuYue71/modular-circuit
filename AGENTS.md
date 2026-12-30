# AGENTS.md

給 AI 程式助手的專案說明. 協作規則全文在 [CONTRIBUTING.md](CONTRIBUTING.md), 動手前必讀; 兩份有出入時以 CONTRIBUTING.md 為準

## 專案

原初 (Origo) 是 Minecraft Java 1.20.4 的 Fabric 客戶端模組, 專為設計機器的輔助工具, 依賴 Fabric API 與 MaLiLib. 同一個 Repo 建置兩個版本綁定的 JAR: 原初 (根專案) 與選用擴充 OrigoBlack (`origoblack/`)

## 指令

- 建置: `./gradlew build` (Windows 為 `.\gradlew.bat build`)
- 遊戲內實測: `./gradlew runClient`, 用開發專用的世界
- 原版原始碼: `./gradlew genSources`, 依原版行為設計前先讀, 不憑印象

Repo 不含單元測試; 驗證靠建置與遊戲內實測, 維護者合併前另做檢查

## 程式地圖

`src/main/java/tw/yuyue/origo/`

| 位置 | 內容 |
| --- | --- |
| `Origo.java` | 客戶端進入點: 初始化, 每刻排程, `/origo` 指令, 載入擴充 |
| `Features.java` | 註冊所有內建功能 |
| `api/` | 功能介面 (ToggleFeature, HoldFeature, ActionFeature 等), `Setting`, 擴充 API (`OrigoAddon`, `OrigoHost`) |
| `core/` | `FeatureManager` (開關, 快捷鍵, 設定存檔與遷移), 指令巨集與指令輪盤 |
| `gui/` | 設定畫面 `OrigoScreen`, 分頁與排序 `Catalog`, 快捷面板 |
| `visual/` | 世界內的疊加顯示與視覺資訊功能 |
| `analysis/` | 訊號與紅石讀值的純邏輯 |
| `calculator/` | 計算器畫面與演算法 |
| `editor/` | 方塊, 實體, 物品資料 (NBT) 編輯器 |
| `play/` | 輔助操作功能; `Act` (點擊與放置的共用規則), `Pace` (毫秒排程), `LocalServer` (整合伺服器查詢) |
| `sequence/` | 操作錄製與回放 |
| `control/` | `Control`: 自動化宣告要寫入的輸入, 玩家手動操作優先 |
| `flight/` | 鞘翅體驗強化: 飛行特效, 鏡頭, 儀表, 音效, 360 度翻滾與煙火疊加加速 |
| `mixin/`, `net/` | Mixin 與 mixin 讀取的掛鉤, 清單在 `src/main/resources/origo.mixins.json` |

- 語言檔: `src/main/resources/assets/origo/lang/` (en_us, zh_tw, zh_cn)
- 開發文件: [新增功能教學](docs/adding-a-feature.md), [API](docs/feature-api.md), [翻譯指南](docs/localization.md)
- `origoblack/`: 選用擴充, 只透過 `api.OrigoHost` 接入原初, 有自己的 mixin 與語言檔

## 絕對不要

- 推送或強制推送 main, 合併 PR, 改標籤, Release, Repo 設定或 CI 權限
- 提交密鑰, Token, 個人路徑, 本機設定, 建置產物, 日誌, 測試, 筆記或交接檔
- 改功能 ID 或設定 ID 卻不加遷移
- 做必須安裝伺服器端或需要伺服器權限才能用的功能, 或繞過伺服器檢查, 反作弊的手法; 可以讀取伺服器主動提供的許可 (例如 High Speed Chunk Guard 開放的飛行速度), 沒有許可時行為不變
- 在 README, CHANGELOG, 發行說明或模組描述寫出 OrigoBlack 的功能內容
