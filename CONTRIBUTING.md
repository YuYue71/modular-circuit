# 參與開發

原初 (Origo) 的協作規範, 人與 AI 都適用. 用 AI 寫程式時, 讓它先讀 [AGENTS.md](AGENTS.md) 與這份文件

## 開發環境

- JDK 17, 使用專案附的 Gradle wrapper
- 建置: `./gradlew build` (Windows 為 `.\gradlew.bat build`); 原初的 JAR 在 `build/libs/`, OrigoBlack 的在 `origoblack/build/libs/`
- 遊戲內實測: `./gradlew runClient`, 用開發專用的世界, 不用自己正式的存檔
- 要依原版行為設計時, 用 `./gradlew genSources` 產生原版原始碼來讀, 不憑印象猜

## 工作流程

1. 開工前先開 Issue, 或在既有 Issue 留言認領, 寫明要做什麼, 大概會改哪些檔案. 兩人不同時改同一個檔案; 非改不可時先在 Issue 講好分工
2. 從最新的 main 開分支, 名稱用 `feat/主題`, `fix/主題` 或 `docs/主題`
3. 一個 PR 只做一件事, 不順手重構, 不重排沒改到的程式
4. 推送分支並開 PR 到 main. CI 會自動建置, 沒通過不能合併; main 前進後要先把分支更新到最新
5. 維護者 (YuYue71) 審查並核准後合併. 核准後再推新提交, 需要重新核准
6. main 受保護: 只能透過 PR 修改, 不能強制推送或刪除

以下變更先開 Issue 討論, 維護者同意後才動手:

- 架構調整或大範圍重構
- 改存檔格式, 功能 ID 或設定 ID
- 新增或升級依賴 (Minecraft, Fabric, MaLiLib 等版本)
- 會連網, 回傳資料, 自動更新或下載程式碼的功能

## PR 描述

- 改了什麼, 為什麼要改
- 怎麼測的: 遊戲版本, 步驟與結果; 有介面或連線相關的改動, 也檢查視窗縮放, 切換語言與重新連線; 沒測到的部分照實寫出
- 總開關關閉時的行為
- 已知限制
- 是否用 AI 產生, 用在哪些部分
- 給玩家看的一兩句變更摘要

CHANGELOG, 版本號與發布由維護者處理, PR 不用改

## 程式規範

- 只在客戶端運作: 不做伺服器端元件, 功能不依賴伺服器安裝或伺服器權限
- 送出的操作要在原版伺服器接受原版客戶端的範圍內, 不做繞過伺服器檢查或反作弊的手法
- 可以讀取伺服器主動提供的許可, 在許可內放寬限制 (例如 High Speed Chunk Guard 開放的飛行速度); 沒有許可時行為不變
- 自動化不在紅石元件與其相鄰位置放置, 挖掘或點擊 (`play.Act` 的 `circuit` 與 `nearCircuit`)
- 自動化寫入的輸入透過 `control.Control` 宣告, 玩家手動操作優先
- 延遲, 間隔與冷卻設定用毫秒 (`Setting.millis`), 排程用 `play.Pace`; 本來就以遊戲刻或物理單位計算的值維持原單位
- 功能 ID 與設定 ID 存在玩家的設定檔裡, 不改名; 非改不可時加遷移: 設定用 `was`, `ticks` 等轉換, 整個功能在 `FeatureManager` 搬移 (見 [API](docs/feature-api.md) 的 Timing settings 一節)
- 新功能預設關閉, 狀態放在功能自己身上, onDisable 時放掉世界參照
- 程式註解用英文, 沿用現有格式: 檔頭寫用途與 `Depends on:`, 方法寫職責與邊界, 有風險處就地寫 `Risk:`, 依原版行為設計時寫出依據的原版 `Class.method`; 不註解簡單語法
- 修 Bug 時把根因寫進相關註解, 不只寫在 PR
- 修改要最小但完整, 不留死碼, 保留各檔原本的換行格式
- 新功能照 [新增功能教學](docs/adding-a-feature.md) 與 [API](docs/feature-api.md)
- 提交的程式以 MIT 授權釋出; 移植別人的程式碼要先確認授權相容, 並在檔頭保留原授權聲明

## 翻譯

- 三種語言 (en_us, zh_tw, zh_cn) 在同一個 PR 一起改, 鍵要一致, 見 [翻譯指南](docs/localization.md)
- 中文沿用遊戲內既有的譯名, 介面與文件用半形標點
- 原初的語言檔在 `src/main/resources/assets/origo/lang/`, OrigoBlack 的在 `origoblack/src/main/resources/assets/origoblack/lang/`

## OrigoBlack

`origoblack/` 是選用擴充, 透過 `api.OrigoHost` 接入原初, 兩個 JAR 版本綁定

- 原初不依賴 OrigoBlack; 擴充需要的掛鉤由原初以通用 API 提供
- README, CHANGELOG, 發行說明, 模組描述等公開文字不描述 OrigoBlack 的功能內容, 只寫安裝方式與 `/origo restrict` (維護者決定)
- 擴充有些類別與原初同名, 在擴充裡呼叫原初的同名類別時寫完整套件名稱

## 使用 AI 協作

- AI 產生的變更由使用那個 AI 的人負責: 送 PR 前自己讀過整份 diff, 確定看得懂, 也實際測過
- 每次開工讓 AI 先讀 AGENTS.md 與本文件, 再讀要改的程式, 不讓它憑猜測修改
- AI 只改這次任務需要的檔案, 不大範圍改寫, 不重排格式, 不刪看不懂的程式或註解
- 進度與交接寫在 Issue 或 PR 描述, 不在 Repo 新增交接檔, 筆記或對話紀錄
- 同一個方向試兩次沒進展就停, 在 Issue 或 PR 說明卡在哪裡, 不讓 AI 反覆亂試
- AI 回報 "已測試" 不算數, 以實際執行的建置與遊戲內結果為準
- 不把密鑰, Token, 帳號資料或別人的私人資訊交給 AI, 也不寫進 Repo
- AI 不推送或強制推送 main, 不強制推送別人的分支, 不合併 PR, 不改標籤, Release, Repo 設定或 CI 權限

## 不要提交

Repo 只放產品本身與必要的公開文件

- 建置產物, 日誌, `run/` 與測試世界
- IDE 與 AI 工具的本機設定和記憶檔 (例如 `.idea/`, `.vscode/`, `.claude/`, `.codex/`)
- 密鑰, Token, 個人路徑
- 單元測試 (只放在自己本機的 `src/test/`, 已被忽略), 個人筆記與交接文件

## 回報問題

到 [Issues](https://github.com/YuYue71/origo/issues) 回報, 附上遊戲, 載入器, 模組與相依模組的版本, 以及重現步驟
