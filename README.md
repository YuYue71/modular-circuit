# Modular Circuit

[![Build](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml/badge.svg)](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
![Fabric](https://img.shields.io/badge/Fabric-client-475569)

[中文](#中文) | [English](#english)

## 中文

[專案簡介](#專案簡介) | [功能](#功能) | [安裝與更新](#安裝與更新) | [使用方式](#使用方式) | [疑難排解](#疑難排解) | [建置與擴充](#建置與擴充) | [授權與來源](#授權與來源)

### 專案簡介

Modular Circuit 是 Minecraft Java 版的 Fabric 客戶端模組. 你可以在同一份清單搜尋紅石工具, 調整快捷鍵, 也能用總開關暫停功能並保留偏好. 伺服器無須安裝.

專案持續維護, 將逐步擴充模擬電路, 數位電路與訊號編碼工具, 並規劃支援更多 Minecraft 版本. 實際支援範圍以你選用的建置為準.

### 功能

- **功能管理**. 依名稱, 說明或 ID 搜尋, 依分類瀏覽, 或只看已修改的項目.
- **視覺**. 各項疊加顯示預設關閉. 在齒輪中調整顯示方式, 按 F1 可暫時隱藏. 每項的文字背景不透明度可獨立設定為 0-100%, 0 會隱藏底色並保留文字.
  - **實體資訊**. 實體標籤固定於頭頂, 半徑獨立設定. 自身 ID 在第一人稱顯示於左上角, 第三人稱顯示於頭頂. 顯示已載入的實體, 可只看掉落物. `#1001 G1 x3` 代表遊戲執行期 ID 1001, 四分組 1, 堆疊 3 件. G0-G3 為 ID 除以 4 的餘數, 可單獨篩選. 齒輪可開啟近靜止掉落物的移動相位 P = (實體年齡 + ID) % 4, P0 符合該項週期判斷. 單人使用最近伺服器快照, 多人 ~P 依本地年齡估算. ID 可跳號, 重新載入可能改變. 不代表合併或漏斗吸取順序.
  - 方塊方位標示貼在準星所指方塊的四個側面. 元件延遲刻數顯示標稱 GT 與 RT, 脈寬和冷卻另有標記.
  - 訊號強度可切換進位制. I 表示輸入, O 表示輸出, C 表示比較器可讀值. 例如 `~I 12` 是推估輸入 12. `~` 表示推估, `?` 表示客戶端資料不足.
  - 供電外框以紅色表示強充能, 黃色表示弱充能, 綠色表示機構輸入. 箭頭指向接收端.
  - 獨立開啟 QC 準連接偵測後, 指向活塞, 發射器或投擲器時, 紫框標出可能透過 QC 供電的位置. QC 有訊號時仍可能需要方塊更新才會觸發.
  - 比較器沿輸出方向標記後方 A, 左側 L, 右側 R 和輸出 O. 單人遊戲可取得整合伺服器的輸出快照. 多人遊戲依可見輸入推算, 容器等資料不足時仍可能顯示 `?`.
  - 講台翻頁脈衝與頁碼強度不同. 在訊號強度齒輪開啟 **比較器可讀強度 (C)**. 多人遊戲可開書一次取得頁碼, 觀察到其他人翻頁後需重新開書. 直接相鄰的比較模式比較器若接有獨立紅石粉, 也可由粉線反推. 推估值以 `~` 標示.
  - 指向活塞或活塞頭預覽下一次伸縮. 綠框為推拉方塊, 藍框為黏連方塊, 紫框為新占用位置, 黃框為將破壞的方塊, 紅框為阻擋. 預覽依目前結構推估, 不考慮短脈衝等時序變化.
- **指令快捷鍵與巨集**. 為常用指令命名, 錄製組合鍵並設定使用範圍和執行前確認.
- **電路診斷**. 追蹤訊號路徑, 檢視更新順序與優先級, 記錄操作, 繪製多通道波形或化簡邏輯式.
- **進位與位元計算器, 時脈頻率計算器**. 支援位元運算, 進位轉換, 頻率與脈衝時間換算.
- **優先級排列產生器**. 輸入元件標籤, 逐筆比較排列順序, 選取結果查看流程並複製.
- **環境與預測** (視覺). 生怪亮度, 伏聆振測器範圍, 流體流向, 通道與孔洞掃描, 投射物軌跡, 重力方塊落點, 爆炸範圍與移動向量. 全部依客戶端已載入的資料推估.
- **框型, 顏色與圖例** (視覺). 有畫框的疊加功能可各自選擇完整外框, 虛線框, 角落框, 半透明填色或縮小內框, 顏色可用原色, 自訂顏色或 RGB 循環閃爍, 並可加上發光效果. 疊加圖例列出正在繪製的功能, 單獨顯示快捷鍵可輪流突顯其中一個並淡化其他.
- **畫面與物品** (視覺). 伽瑪值覆蓋, 隱藏畫面效果, Boss 血條合併, 隱藏玩家名稱, 物品提示的堆疊比例與容器訊號, 容器物品標亮.
- **操作輔助** (其他). 互動防誤觸, 視角鎖定, 終界使者對視提醒, 音效過濾, 副手快速切換, 鞘翅 / 胸甲切換, 自動鞘翅與自動不死圖騰. 只改變你自己的輸入與畫面.
- **修正** (修正). 穿透實體挖掘與液體表面放置. 創造模式飛行, 鞘翅定速巡航, 激流加速, 無水激流與擊退控制. 任何伺服器皆可用, 伺服器裝有元件時以其規則為準.
- **介面語言**. 跟隨 Minecraft 語言設定, 提供繁體中文, 簡體中文與英文. 缺少翻譯的項目使用英文.
- **開發者介面**. 以原始碼註冊開關型, 按住型或單次執行的功能, 共用設定, 快捷鍵和管理介面.

### 安裝與更新

1. **確認遊戲實例**. 在啟動器查看你要使用的 Minecraft 版本與模組載入器. 同一台電腦的不同實例可以使用不同版本.
2. **選擇相符的檔案**. 在 [Releases](https://github.com/YuYue71/modular-circuit/releases) 查找符合該實例的 JAR. 若尚無合適的發行檔, 可在 [GitHub Actions](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml) 選擇本庫成功的建置, 核對該次提交支援的遊戲版本後下載並解壓縮 `modular-circuit` 產物. 也可以自行建置.
3. **核對相依需求**. 依所選檔案的發行說明或 JAR 內的 `fabric.mod.json` 查看 `depends`. 使用與該遊戲版本相容的 Java, [Fabric Loader](https://fabricmc.net/use/installer/), [Fabric API](https://modrinth.com/mod/fabric-api) 和 [MaLiLib](https://modrinth.com/mod/malilib). 從原始碼建置時, 請查看對應提交的 [模組宣告](src/main/resources/fabric.mod.json) 和 [建置設定](gradle.properties).
4. **安裝到客戶端**. 關閉遊戲, 將模組 JAR 和所需的前置模組放進該實例的 `mods` 目錄. Prism Launcher 使用者也可以在實例的模組頁面加入檔案. 請勿將原始碼壓縮檔或 `-sources.jar` 當作模組安裝.
5. **進入世界驗證**. 輸入 `/modularcircuit`. 若能看到管理清單, 就可以選取工具開始使用.

Release 標籤對應 Minecraft 版本. 同一頁可有多個模組版本, 請依說明選用一個 JAR.

**更新時**先備份 `config/modular_circuit/`, 再停用或移出舊 JAR. 每個實例只保留一份啟用的 Modular Circuit. 跨遊戲版本更新時, 建議先複製實例測試, 並重新核對所有相依需求. 版本變更可查閱 [CHANGELOG](CHANGELOG.md).

**移動類修正與伺服端元件 (選用)**. 飛行, 鞘翅巡航, 激流與擊退控制在沒有元件的伺服器以客戶端模式運作. 客戶端飛行需伺服器 `server.properties` 設定 `allow-flight=true`, 否則原版會因飛行踢出. 反作弊插件可能偵測這些移動, 請只在自己或允許的伺服器使用. 伺服器安裝 `modular-circuit-<版本>-server.jar` (只需 Fabric API) 後, 依 `config/modular_circuit/server.json` 為每項設定 `all`, `op` (預設, 權限等級 2) 或 `off`, 被拒絕的功能會停用; 由伺服器授權的飛行不需 allow-flight. 單人世界的房主一律可用. 請勿把伺服端 JAR 放進客戶端.

### 使用方式

| 預設操作 | 用途 |
| --- | --- |
| `Y + C` | 按住 Y 再按 C, 開啟管理清單 |
| `Y + X` | 暫停或恢復功能, 保留個別設定 |
| `P` | 開啟優先級排列產生器 |
| `/modularcircuit` | 使用客戶端指令開啟清單, 適合快捷鍵衝突時使用 |

每個功能的齒輪旁有 **!** 按鈕, 可看介紹、用法和目前快捷鍵. 在清單點選快捷鍵欄位, 按下組合鍵後放開即可儲存. 錄製時按 `Backspace` 清除, 按 `Esc` 取消. 點選快捷鍵右側的齒輪可展開設定. 在 **工具** 中可調整計算器的預設輸入和流程卡顯示順序. **重設結果**會重設所有符合篩選條件的功能, 包含其他頁面的項目.

#### 綁定指令

在功能清單或快捷鍵頁面點選按鍵旁的模式按鈕即可輪換. **切換** 保持開關狀態. **按住** 暫時啟用, **反向按住** 暫時停用, 放開恢復原狀. **按下** 與 **放開** 各觸發一次. **雙擊** 要在 300 毫秒內按兩次. 每項只列適用模式. 工具選按住時放開會關閉, 選切換時再按同一組合鍵會關閉. 建議工具使用含修飾鍵的組合, 避免輸入時誤觸.

**使用指令圓盤**

1. 啟用 **功能 > 指令快捷鍵與巨集**. 在 **指令圓盤** 那一列綁定快捷鍵, 預設未綁定.
2. 點 **配置** 新增或編輯指令, 填入分頁名稱並點 **位置** 選擇格位. 第 1 格在正上方, 順時針排列. 同一筆可同時綁定直接快捷鍵, 也可以只選圓盤位置. 直接指令提供按下, 放開與雙擊, 長按不會連發.
3. 回到遊戲按住圓盤快捷鍵, 移動滑鼠選擇, 放開執行. 切換模式下可左鍵點選或再按一次快捷鍵. 滾輪或左右方向鍵換頁. 回到中央放開, 右鍵或 Esc 取消. 指令範圍與執行確認設定同樣適用.
4. 齒輪可調整 4, 6, 8, 12, 16 格, 大小, 背景, 取消半徑, 名稱, 預覽, 音效和滾輪. 縮減格數會隱藏超出範圍的位置, 保留原配置. 可編輯既有格位並確認交換位置.

**指令巨集**

新增或編輯指令時點 **巨集**. 每行一步, 指令可省略開頭的 `/`. 空行和以 `#` 開頭的註解行會略過. 編輯框最多 65536 字元, 每份最多 128 個有效行. 每條指令不含開頭的 / 最多 255 字元, @message 後的本機文字最多 1024 字元. 點上方模式按鈕切換, 再點 **套用**. 設定名稱, 頁面與格位或直接快捷鍵後 **儲存**. 指令以明文保存在本機, 請勿輸入密碼.

- **全部執行** 依序執行各步驟. **間隔執行** 在兩條伺服器指令之間額外等待 1-72000 個客戶端遊戲刻, 預設 10. 再次觸發同一巨集或輸入 `/modularcircuit cancel` 可取消剩餘指令. 停用功能, 切換世界或斷線也會停止.
- **逐次輪替** 每次觸發發送下一條, 到底後回到第一條. **隨機執行** 每次抽一條. **填入聊天框** 只填入第一條, 由你決定是否送出.
- 客戶端無法保證伺服器在同一刻完成所有指令. 伺服器可能限速或拒絕個別指令, 已發送的指令不會回滾. 請依伺服器規則設定間隔.

**全部執行** 和 **間隔執行** 支援本機控制語法. 點 **語法** 查看範例. 控制行不加 `/`, 也不會傳給伺服器.

- `@wait 20` 等待 20 GT. 也可寫 `@wait 10gt`, `@wait 5rt`, `@wait 2s` 或 `@wait 500ms`. 使用正整數, 1 RT = 2 GT, 1 秒換算 20 GT, 毫秒向上取整到整刻. 每次限 1-72000 GT. 固定間隔 10 GT 加上 `@wait 20` 共等待 30 GT.
- `@repeat 3` 到 `@end` 之間的步驟執行 3 次. 限 1-64 次, 區段不可留空或巢狀. 展開後含控制動作最多 256 步, 至少要有一條指令或訊息.
- `@message 文字` 只在本機聊天欄顯示訊息. `@stop` 結束整份巨集.

以下範例每隔 1 秒在本機顯示一次提示, 共 3 次.

```text
@repeat 3
@wait 1s
@message 測試
@end
```

在 **功能 > 指令快捷鍵與巨集** 開啟開關, 點齒輪選 **新增**. 輸入名稱與指令 (例如 `/time query daytime`), 點 **未綁定** 錄製組合鍵並儲存. 回到遊戲後按組合鍵, 確認才會送出. 功能清單那一列的快捷鍵控制整組綁定的開關.

新增時預設限目前世界或伺服器, 可改為所有單人世界或不限範圍. 可逐筆關閉確認. 伺服器未列出的指令仍會詢問, 能否執行由伺服器決定. 模組會檢查內部組合鍵衝突. 指令以純文字保存在 `config/modular_circuit/commands.json` 和備份中, 請勿填入密碼. 重設開關會保留清單, 可在齒輪內逐筆刪除.

#### 試用計算工具

- **工具 > 進位與位元計算器**. 輸入 `(0xF + 0b1) * 3 >> 1` 按 Enter, 十進位結果為 24. 點 HEX 會顯示 `0x18`. 位元運算限整數, `^` 代表 XOR, 小數結果以十進位呈現. 上下鍵回看本次遊戲的算式.
- **工具 > 時脈頻率計算器**. 輸入週期 8 GT, 工作週期 25%, TPS 20, 可得到 2.5 Hz, 高電位 2 GT, 低電位 6 GT. 點選輸入欄旁的單位切換計算方式. TPS 是手動設定的假設值.
- **工具 > 容器訊號計算器**. 點容器名稱切換種類. 依每組上限輸入物品總數, 例如在 27 格箱子的上限 64 欄填 124, 輸出為 2. 將目標調到 2, 其餘兩欄留空或填 0, 可得 124-246 個. 點反推按鈕可換欄, 套用最少數量會取代該欄. 假設同欄可合併堆疊, 未模擬熔爐等特殊槽位的放入限制.
- **容器訊號計算器 > 強模**. 填寫單一物品的正常堆疊上限 (1-64), 每格實放上限 (1-127), 總物品數和目標. 例如 27 格木桶, 正常上限 1, 每格 64, 總數 1728 時輸出 897. 反推按順序填滿各格, 最後一格可放餘數. 僅模擬數值, 不會產生物品或驗證取得方式.
- **工具 > 訊號編碼與拆合**. 點左側格式切換輸入. 右上位寬填 0 自動選擇 (至少 4 位), 或指定 1-31 位. 多路拆合每路 0-15, 高位在左, 例如 897 拆成 `3,8,1`. One-Hot 從右側第 0 位起算, 超出畫面時以 `@897` 標示亮起位置, 超過 128 路時也用此格式複製. 長結果可懸停在複製按鈕查看.
- **工具 > 比較器串接模擬**. 可串接 1-32 級. 點每級模式切換比較或減法. 例如後方 29, 左側 15, 右側 0, 減法輸出 14. 每級輸出傳至下一級後方, 僅計算穩態, 不處理延遲和回授.
- **視覺 > 紅石訊號強度**. 在齒輪中設定超過 15 的標示顏色. 比較器類比讀值和一般受電值分開處理. 多人遊戲仍可能缺少容器或比較器資料.

#### 追蹤訊號與更新順序

- **視覺 > 方塊高亮**. 選電路, 容器, 路徑或自訂方塊, 可同時篩選朝向, 強度, 延遲, 鎖定及露出表面. 可合併已開啟的訊號路徑. 青色代表路徑, 紫色代表鎖定, 橙色代表容器, 綠色代表中繼器或比較器. 預設穿透方塊顯示. 半徑 1-255 格, 依區段掃描並略過沒有目標方塊的區段, 只涵蓋已載入區塊. 框數上限 64-8192 (預設 2048), 由近到遠保留, 另顯示符合總數. 雙箱計一次, 不讀取內容.
- **視覺 > 實體資訊**. 可選碰撞箱輪廓或立體框, 依類別與相機視線篩選, 顯示距離及可取得的所有者 ID. 引導線優先連接範圍內最近的符合對象, 數量與距離可調.
- **視覺 > 位置標記**. 開啟並在齒輪內綁定標記快捷鍵. 選擇點, 方框或水平圓, 設定名稱和顏色, 瞄準方塊按鍵放置. 方框需要兩角, 指向空氣按鍵取消選角. 再對起點按鍵移除. 每個維度最多 64 筆, 離線清空.
- **其他**. 七個群組可各自篩選, 只列出註冊在其他的功能, 已在其他分頁的功能不重複列出. 尚無功能的群組保留空白. 渲染類功能統一在視覺, 改變原版遊戲機制的功能在修正.
- **視覺 > 方塊顯示篩選**. 在齒輪選紅石電路, 模擬電路, 機械結構, 物流系統, 全礦物, 訊號路徑或自訂方塊 ID (例如 `repeater,comparator`). 路徑預設需要另開訊號路徑追蹤並指向目標. 可只顯示所選, 隱藏所選, 或把其餘方塊半透明化. 範圍預設為 **無限**. 也可跟隨玩家所在方塊 (各軸 1-32 格, 預設 32), 固定在啟用位置, 或輸入兩角絕對座標 (每邊最多 65 格). **全礦物** 包含一般與深層礦石, 地獄金礦, 地獄石英礦及遠古深淵殘骸. 另辨識 ID 結尾為 `_ore` 或具常用 c/forge 礦石標籤的模組方塊. 如需看見埋藏礦石, 選只顯示所選並關閉僅露出表面. 選擇 **無限** 可套用至所有已載入與後續載入的區塊. 進出無限範圍會重建地形網格, 可能短暫掉幀. 僅露出表面要求至少一面鄰接非不透明方塊. 關閉設定套用, 按住停用可暫時還原. 只改畫面, 隱藏方塊仍有碰撞和互動. 半透明預覽限相機各軸 16 格內的模型表面, 最多 8192 個四邊形, 不重畫流體或特殊方塊實體. 請遵守伺服器規則.
- **視覺 > 實體資訊 > 掉落物合併範圍**. 顯示掉落物碰撞箱水平各延伸 0.5 格的搜尋範圍. 其他物品的碰撞箱相交仍需通過物品種類, 資料, 數量及擁有者等檢查.
- **工具 > 容器訊號計算器**. 在齒輪啟用即時預覽, 開啟箱子, 界伏盒, 漏斗, 投擲器, 發射器, 熔爐或釀造台時, 物品欄標題旁顯示等效訊號. 不計玩家背包或游標, 虛擬選單的數值不代表實體方塊輸出.
- **路徑規模**. 預設 65535, 可設 8 到 2147483647. 舊版預設 256 會改用新預設. 分刻追蹤已載入區域, 記憶體不足時提早停止. 每幀最多繪製 4096 個節點和 4096 個箭頭. 充能實心方塊可驅動機構, 紅石粉不能透過實心方塊再推動另一段粉. 鐵軌連通不表示訊號一定可達.
- **視覺 > 訊號路徑追蹤**. 指向起點, 在齒輪切換正向或反向. 顏色區分起點 (黃), 分支 (綠) 與可能回授 (粉). 帶電模式追蹤相鄰紅石粉逐格衰減及可讀輸出. 單人開啟路徑更新順序時, 灰色保留未帶電路段. 單人遊戲先指向起點再觸發, N 為鄰居回呼, W 為方塊狀態寫入. N123:4x2 表示第 123 GT 首次回呼為路徑內第 4 個事件, 共 2 次. 兩種事件共用每刻序號. 只顯示實際捕捉到的事件, 改變起點或路徑會重新監測. 數字表示目前讀值, `?` 表示未知, `...` 表示掃描中或已達上限. 這是依當前方塊狀態推算的局部路徑, 不涵蓋所有隔方塊讀取, QC 或瞬間變化.
- **視覺 > 計劃刻優先級**. 指向中繼器或比較器查看預期優先級 `~P` 與條件. 同一執行刻中較小的優先級數字先處理. 單人遊戲另顯示整合伺服器已排程的對應方塊刻, 例如 `已排程 P-1 +2 GT`. 每次只檢查目標區塊佇列中至多 4096 筆, 短暫排程可能在取樣間隔內完成. 活塞的方塊事件另行標示.
- **訊號路徑追蹤 > 齒輪 > 鄰近更新標記**. 單人遊戲先瞄準再觸發. `#` 是所指來源的直接鄰居回呼 (最多 32 次), `M` 是半徑 8 格內鐵軌與紅石粉狀態寫入的微時序 (最多 128 次, 包含放置與形狀變化). 兩者各自以最近發生事件的 GT 編號, 請先核對刻數. 多人無伺服器實測資料. 齒輪可開啟 `~` 六向參考, 不代表實際電路順序.

#### 檢查布林邏輯

在 **工具 > 邏輯化簡工具** 的真值表或卡諾圖中選 2-4 個變數, 輸入 `A&B | A&!B` 並套用, 最簡式為 `A`. 支援括號, NOT `!`, AND `&`, XOR `^`, OR `|`. 也能直接點格子輪換 0, 1 和 X (任意值). 用自動圈選檢查最簡乘積和式, 或在選格模式逐一點選再加入群組. 允許跨邊界相鄰, 每組須覆蓋至少一個 1 且不可包含 0. 切換變數數量會清空表格.

#### 記錄與重播操作

1. 在 **功能 > 操作錄製與重播** 按開始記錄或追加記錄. 再次開啟同一面板會停止錄製或暫停重播. 可綁一組快捷鍵. 記錄位置, 朝向, 物品與客戶端刻間隔, 右鍵記錄操作意圖.
2. 開啟重播面板檢查順序, 選擇單步, 單次或循環及速度. 相對座標以開始重播時的玩家方塊位置平移. 先在測試世界確認, 重播會實際互動, 消耗物品或破壞方塊. 遵守伺服器規則, 僅匯入可信檔案.
3. 回到錄製起點附近, 確認路線安全. 飛行路段可在伺服器已允許飛行時自動起飛, 權限不足會暫停. 暫停時不會在空中強制關閉飛行. 齒輪預設啟用移動和自動選物. 重播用原版按鍵輸入跟隨路點, 優先選原快捷欄格位, 再按物品 ID 搜尋其他快捷欄格位, 不搬動背包物品或代換副手. 請事先檢查同類物品的附魔與資料. 手動移動可暫停. 舊版序列仍可讀取, 沒有移動資料. 路點也佔用記錄上限, 飛行和跳躍受地形與遊戲物理影響. 若距離, 目標, 面向或手持品不符會暫停. 破壞限創造模式或可瞬間破壞的方塊. 每客戶端刻最多一個動作. 開啟重播面板可暫停, 關閉總開關會停止.
4. 齒輪可設定記錄上限 1-2147483647, 預設 2048. 長序列使用磁碟暫存, 容量與處理時間視裝置而定. 離開前以新檔名匯出到 `config/modular_circuit/sequences/`. 匯入會取代目前序列, 不會自動播放.
5. 送出前目標或物品尚未同步時最多重試 3 次. 送出後等待原版回應與可觀察變化, 不重送. 逾時或無法驗證時停止, 請先核對現場再繼續. 斷線取消, 重連不自動恢復. 等待回應會拉長實際間隔.

#### 紅石示波器

為工具綁定快捷鍵後, 指向元件開啟, 選擇 C1-C4 並固定目標. 逐個設定探針後按開始. 可選自動, 比較器類比值或一般受電, 並切換數值波形與邏輯高低位. 調整探針或來源會清空歷史並停止取樣. 關閉面板後繼續取樣, 切換世界或關閉總開關會清除探針與歷史.

每客戶端刻取樣一次, 保留最近 4096 筆. 選擇通道及觸發閾值, 上升沿或下降沿觸發後再取樣 32 筆自動暫停. 游標可查值, T 為週期, W 為高電位脈寬, 通道差為下一通道減目前通道的最近上升沿時間. 缺值留空. 封包延遲, 估算值與同刻內的變化會影響讀值. CSV 存在 `config/modular_circuit/scope/`.

**事件時間軸**. 開始取樣後按 **事件**. 單人模式顯示探針的方塊寫入, 鄰居更新 (來源 -> 目標), 計劃刻與方塊事件的請求, 處理及結果 (類型/資料). GT:序號只計該遊戲刻內觀察到的事件. 請求可能被合併. <- # 指向執行中的上層事件, 並非完整因果鏈. 本機取樣另列邊沿及脈寬, CT# 對應波形取樣序號, 單人事件與 TIS 文字以接收時的下一筆取樣編號對照, 不代表伺服器時間. 點行切換書籤, 懸停查細節. 暫停後可依來源或通道翻頁. 最近 2048 筆與書籤僅存在記憶體, 清除歷史時一併移除. CSV 仍只匯出波形.

**功能 > 訊號邊沿通知**. 與示波器共用探針及閾值. 可選上升沿, 下降沿, 高電位脈寬和無邊沿逾時 (0 關閉, 每段只提示一次). 提示每 10 客戶端刻合併. 選配 [Carpet TIS](https://carpet.tis.world/docs/loggers#microtiming) 需自行在支援的伺服器訂閱 `/log microTiming`, 開啟訊號邊沿通知及 TIS 文字回報. 僅收錄格式相符的系統文字, 不自動傳送指令. 文字未驗證且不綁定通道, 請選全部探針查看.

#### 如何閱讀元件時序

在 **視覺 > 元件延遲刻數** 的齒輪中選擇 GT 或 RT, 也可以同時顯示兩者. 1 RT 等於 2 GT. 活塞預設顯示完整動作, 開啟 **活塞細部階段** 可分開查看移動和復原. 活塞從第一次移動開始計數, 第一次移動可能與觸發同刻發生. 短脈衝中斷動作時, 實際時序可能不同.

脈寬表示訊號維持時間, 檢查表示重新取樣的間隔, 冷卻表示再次操作前的等待時間. 例如漏斗的冷卻從成功傳輸後開始. 標籤顯示一般運作條件下的標稱值, 無法預報下一次伺服器更新.

#### 試算一組排列

1. 開啟優先級排列產生器, 把輸入欄改成 `A,B,C`, 點選 **產生排列**.
2. 清單會列出 6 組結果. 選取 `B, A, C` 那一列, 右側會依序顯示 B, A, C.
3. 點選 **複製目前** 取得選取的順序. 若要保留完整清單, 可在畫面允許的筆數內使用 **複製全部**.

`ABC` 會拆成三個單字元標籤. 多字元名稱請使用半形逗號分隔, 例如 `Input,Clock,Output`. 每個標籤必須唯一且不可留空. 若排列過多, 請減少元素.

**結果如何解讀**. 計算器依模型列舉可能順序, 供你比較電路假設. 它沒有讀取世界的計劃刻佇列, 因此無法用排列結果判定實際執行順序.

### 疑難排解

| 情況 | 處理方式 |
| --- | --- |
| 啟動器提示缺少依賴 | 對照錯誤訊息與該 JAR 的 `depends`, 確認所有檔案屬於同一個遊戲版本與載入器. |
| 按 P 開啟其他介面 | 用指令開啟清單並改綁快捷鍵. 若從獨立版計算器升級, 可先停用舊模組. |
| 找不到計算器 | 選擇 **工具** 或 **全部**, 清空搜尋並取消 **已修改** 篩選. |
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

- **Feature manager**. Search by name, description or ID. Browse by category or filter for modified features.
- **Visuals**. Overlays start disabled. Customize each with its gear and hide them temporarily with F1. Each overlay has independent text background opacity (0-100%). Set it to 0 to hide the backdrop while keeping the text.
  - Cardinal labels sit on the four sides of the targeted block. Component delay shows nominal GT and RT, with pulse widths and cooldowns labeled separately.
  - Signal strength supports multiple number bases. I indicates input, O output and C comparator readings. For example, `~I 12` means an estimated input of 12. `~` marks estimates and `?` marks missing client data.
  - Red outlines indicate strong power, yellow weak power and green device input. Arrows point toward the receiver.
  - Enable the QC overlay and target a piston, dispenser or dropper to inspect possible quasi-connectivity (QC) sources in purple. Activation may still require a block update.
  - Comparator labels show rear (A), left (L) and right (R) inputs looking toward the output (O). Singleplayer uses integrated server snapshots. Multiplayer estimates may be unavailable for hidden inputs such as inventories.
  - Lectern page-turn pulses and page-based comparator levels differ. Enable comparator readings (C) in signal settings. In multiplayer, open the book to sample its page. Reopen it after a remote page turn. A direct comparator in compare mode with isolated output dust can also provide an estimate.
  - Aim at a piston or head to preview its next move. Green marks axial blocks, blue linked blocks, purple newly occupied spaces, yellow breakage and red obstacles. The static preview excludes timing effects such as short pulses.
- **Command shortcuts & macros**. Name commands, record key combinations and choose their scope and confirmation behavior.
- **Circuit diagnostics**. Trace signals, inspect update order and tick priorities, record actions, plot waveforms and simplify Boolean expressions.
- **Calculator and Clock frequency calculator**. Evaluate expressions, convert integer bases and inspect clock periods and pulse widths.
- **Priority permutations**. Enter labels, compare permutations, inspect a sequence and copy results.
- **Environment and predictions** (Visuals). Mob spawn light, sculk sensor ranges, fluid flow, tunnel and hole scans, projectile trajectories, falling block landings, explosion previews and motion vectors. All are estimates from loaded client data.
- **Frames, colors and legend** (Visuals). Each overlay that draws frames can use a full outline, dashed, corners, translucent fill or inset frame, in its original colors, a custom color or a flashing RGB cycle, with an optional glow. The overlay legend lists what is drawing, and the Solo view key highlights one overlay at a time and fades the rest.
- **Screen and items** (Visuals). Gamma override, hidden screen effects, boss bar stacking, name hiding, stack ratio and container signal in tooltips, and container item highlights.
- **Player aids** (Other). Interaction guard, rotation lock, enderman stare guard, sound filter, offhand swap, elytra / chestplate swap, auto elytra and auto totem. They only change your own input and view.
- **Fixes**. Mine through entities and place on liquids. Creative-style flight, elytra cruise, riptide boost, riptide without water and knockback control. They work on any server, and a server with the component sets the rules.
- **Language support**. The interface follows Minecraft's language setting. Traditional Chinese, Simplified Chinese and English are available, with English fallback for missing translations.
- **Source API**. Register toggle, hold and one-shot tools that share the same settings, hotkeys and menu.

**Entity info**. Labels stay above entities with an independent radius. Your ID appears at the top left in first person and overhead in third person. In Visuals, show loaded entities or filter to drops. `#1001 G1 x3` means runtime ID 1001, group 1 and a stack of three. G = ID mod 4. Enable movement phase P = (entity age + ID) mod 4 to inspect the periodic movement check for nearly stationary drops. Singleplayer uses a server snapshot. Multiplayer ~P estimates from local age. IDs can skip or change on reload. Neither value establishes merge or hopper order.

### Installation and updates

1. **Check your instance.** Find the Minecraft version and mod loader in your launcher. Different instances can target different versions.
2. **Choose a matching build.** Look for a compatible JAR under [Releases](https://github.com/YuYue71/modular-circuit/releases). If none is available, open a successful [GitHub Actions build](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml) from this repository. Check the Minecraft target of that commit, then download and extract the `modular-circuit` artifact. You can also build from source.
3. **Match the dependencies.** Check the release notes or the `depends` section of `fabric.mod.json` inside your chosen JAR. Use compatible versions of Java, [Fabric Loader](https://fabricmc.net/use/installer/), [Fabric API](https://modrinth.com/mod/fabric-api) and [MaLiLib](https://modrinth.com/mod/malilib). For source builds, check the [mod metadata](src/main/resources/fabric.mod.json) and [build properties](gradle.properties) at the same commit.
4. **Install on the client.** Close the game. Place the mod JAR and required library mods in the instance's `mods` folder. In Prism Launcher, you can also add the files through the instance's Mods page. Skip source archives and `-sources.jar` files.
5. **Verify installation.** Enter a world and run `/modularcircuit`. The feature manager should open.

Release tags identify the Minecraft version. Each page may contain several mod builds. Install only one recommended JAR.

**Before updating**, back up `config/modular_circuit/` and disable or move the old JAR. Keep only one copy of Modular Circuit enabled per instance. When changing Minecraft versions, try a copy of the instance first and check all dependencies again. See the [changelog](CHANGELOG.md) for changes.

**Movement fixes and the server component (optional)**. Flight, elytra cruise, riptide and knockback features run client-side on servers without the component. Client-side flight needs `allow-flight=true` in the server's `server.properties`, or vanilla kicks you for flying. Anti-cheat plugins may detect these movements, so use them only where you are allowed to. With `modular-circuit-<version>-server.jar` (Fabric API only) installed, `config/modular_circuit/server.json` sets `all`, `op` (default, permission level 2) or `off` per feature, and refused features turn off. Server-granted flight does not need allow-flight. The host of a singleplayer world always may. Do not install the server JAR on clients.

### Usage

| Default input | Action |
| --- | --- |
| `Y + C` | Hold Y and tap C to open the feature manager |
| `Y + X` | Suspend or resume tools while keeping preferences |
| `P` | Open the redstone priority calculator |
| `/modularcircuit` | Open the menu even if the keyboard shortcut conflicts |

Click **!** next to a gear for an overview, instructions and the current shortcut. Click a binding, press the new combination and release to save. During recording, `Backspace` clears the binding and `Esc` cancels. Click the gear beside a binding to expand settings. Under **Tools**, adjust the calculator preset and card display order. **Reset results** affects every matching feature, including those on other pages.

#### Bind a command

Click the mode beside a binding in the feature list or key settings. Toggle persists a preference. Hold and Suspend temporarily enable or disable a feature. Press and Release fire once. Double requires two presses within 300 ms. Each feature lists its supported modes. A held tool closes on release. A toggled tool closes when you press the shortcut again. Use a modifier to avoid closing tools while typing.

**Overlay controls**

All toggles start off on a fresh install. **Visuals > Overlay controls** and its shortcut turn shared controls on and off. When on, the shared range takes over target-only and radius settings for nearby blocks. Turning it off restores each layer's preferences.

- **Information mode**. Smart focus prioritizes measured ticks and removes redundant readings. Custom lets you select target fields. Only enabled layers supply information.
- **Block information position**. Choose above the hotbar, right panel or on the block. Switching position preserves the selected fields.
- **Block overlay range**. Choose Nearby, Target only or Nearby (compact). Nearby block scans are capped at 32 blocks. Target only keeps pins.
- **Content and hotbar rows**. Move fields with the arrows. Row 1 is above row 2. Auto uses space left by fixed rows. Fixed items stay on their row and overflow is marked with dots. Reset layout restores the original order and automatic rows without changing selections.

Use the gear to set near and simplified ranges (4 and 12 blocks by default) and bind hold-to-expand, hold-to-hide and pin. Aim at a block to toggle a pin or aim at air to clear all 16 pins. Pins clear on world changes or master shutdown. Search accepts setting names. Signal path groups settings by path, update timing and display.

Send container output to the encoder and then to the comparator chain. Once the scope measures a period, use **T >** to send it to the Clock frequency calculator.

**Use the command wheel**

1. Enable **Features > Command shortcuts & macros** and use the gear to assign a key to **Command wheel**. It starts unbound.
2. Click **Open** next to **Commands and wheel slots**. Enter a page name and cycle the slot. Slot 1 is at the top and numbering runs clockwise. Each entry can have a direct shortcut, a wheel slot or both. Direct commands support Press, Release and Double without automatic repeats.
3. Hold the wheel key, move the mouse and release to select. In Toggle mode click or press the key again. Scroll or use the left and right arrows to change pages. Release at the center, right-click or press Esc to cancel. Scope and confirmation settings still apply.
4. Use the gear for 4, 6, 8, 12 or 16 slots, size, background, cancel radius, names, preview, sounds and scrolling. Reducing the slot count hides higher slots without deleting assignments. Move a placed command onto another and confirm to swap them.

**Command macros**

Choose **Macro** when editing a command. Enter up to 65536 characters and 128 active lines, one step per line. Each command allows 255 characters excluding the optional leading slash. Local @message text allows 1024 characters. Empty lines and lines starting with `#` are ignored. Select a mode, click **Apply**, then name the entry, assign a wheel slot or shortcut and **Save**. Commands are stored locally in plain text. Keep passwords out of macros.

- **Send all** runs steps in order. **Interval** adds a delay of 1-72000 client ticks (default 10) between server commands. Trigger the same entry again or use `/modularcircuit cancel` to cancel remaining commands. Disabling the feature, changing worlds or disconnecting also cancels the queue.
- **Cycle** sends one command per trigger and wraps around. **Random** picks one per trigger. **Fill chat** inserts only the first command for manual editing and submission.
- The server may rate-limit or reject individual commands. Same-tick execution is not guaranteed and earlier commands cannot be rolled back. Respect server rules.

**Send all** and **Interval** support local controls. Click **Syntax** for examples. Write each control without a slash on its own line. Controls stay on the client.

- `@wait 20` waits 20 GT. Other examples include `@wait 10gt`, `@wait 5rt`, `@wait 2s` and `@wait 500ms`. Use positive integers. 1 RT = 2 GT and 1 second converts to 20 GT. Milliseconds round up to whole ticks. Each wait must be 1-72000 GT. A 10 GT interval plus `@wait 20` gives 30 GT.
- `@repeat 3` runs the steps up to `@end` three times. Use 1-64 repeats with no empty or nested blocks. The expanded macro must contain a command or message and may have up to 256 steps including controls.
- `@message text` displays text in local chat only. `@stop` ends the entire macro.

This example shows a local reminder once per second, three times.

```text
@repeat 3
@wait 1s
@message Test
@end
```

Enable **Features > Command shortcuts & macros**, use the gear to open the command editor and choose **Add**. Enter a name and command such as `/time query daytime`. Click **Unbound**, press a combination and release it. Save and return to the game. The shortcut in the main feature row toggles the entire group.

New entries default to the current world or server and require confirmation. You can select all singleplayer worlds or any location, and change confirmation per entry. Commands missing from the server command list still prompt. Server permissions apply. Conflict detection covers this mod's bindings. Commands are stored in plain text in `config/modular_circuit/commands.json` and its backup. Avoid passwords. Resetting the switch preserves entries. Delete them individually in the gear editor.

#### Try the calculators

- **Tools > Base & bitwise calculator**. Enter `(0xF + 0b1) * 3 >> 1` and press Enter for 24. HEX shows `0x18`. Bit operations require integers, `^` means XOR and fractions display in decimal. Up and down recall expressions from the current session.
- **Tools > Clock frequency calculator**. An 8 GT period at 25% duty and 20 TPS gives 2.5 Hz, 2 GT high and 6 GT low. Click the unit buttons to switch input modes. TPS is a manual assumption.
- **Tools > Container signal calculator**. Click the container name to cycle presets. Enter total item counts by stack limit. With only 64-stack items in a 27-slot chest, level 2 takes 124-246 items. Switch the variable stack size to hold the other two counts fixed. Apply minimum replaces that count. Each group assumes compatible stacks. Special insertion rules such as furnace slot restrictions are excluded.
- **Container signal calculator > Extended**. Model one item type with its base stack limit (1-64), actual per-slot limit (1-127), total and target. A 27-slot barrel holding 1728 unstackable items at 64 per slot yields 897. Reverse lookup fills slots in order with a possible remainder. This does not create items or verify that the arrangement is obtainable.
- **Tools > Signal encoder & splitter**. Select an input format on the left. Set width to 0 for automatic (minimum 4 bits) or 1-31 for fixed width. Channels use comma-separated levels 0-15, highest first. For example, 897 splits into `3,8,1`. One-Hot starts at bit 0 on the right. Long words display the active index as `@897`. Above 128 channels, Copy also uses this notation. Hover over Copy for the full result.
- **Tools > Comparator chain simulator**. Connect 1-32 stages. Click a mode to compare or subtract. Rear 29 and sides 15 and 0 give 14 in subtract mode. Each output feeds the next rear input. This models steady state without delays or feedback.
- **Visuals**. Configure the signal color above 15 in the signal overlay settings. Comparator readings are distinct from ordinary received power. Multiplayer inventory and comparator data may be unavailable.

#### Trace a circuit

- **Visuals > Block highlights**. Combine circuit, storage, path or custom presets with facing, strength, delay, lock and exposure filters. Optionally include the active signal path. Cyan marks paths, purple locked blocks, amber storage and green repeaters or comparators. Boxes show through blocks by default. Choose a radius of 1-255 blocks. Scans run per section, skip sections without a target block and cover loaded chunks only. Keep 64-8192 of the nearest boxes (2048 by default). The counter also shows the total. Double chests count once without inspecting contents.
- **Visuals > Entity info**. Choose a hitbox silhouette or wireframe, filter by type and camera line of sight, and show distances and available owner IDs. Tracers prioritize nearby matches within configurable range and count limits.
- **Visuals > Location markers**. Enable markers and bind Place / remove marker in settings. Choose a point, box or horizontal circle, name and color. Aim at a block and press the key. Select two corners for a box or aim into air to cancel. Target the original block again to remove. Store up to 64 per dimension until disconnect.
- **Other**. Seven groups filter features registered under Other. Features in another tab are not repeated. Unassigned groups are empty. Rendering belongs in Visuals and changes to vanilla gameplay in Fixes.
- **Visuals > Block render filter**. Choose redstone, analog, mechanical, logistics, all ores, signal path or custom block IDs (e.g. `repeater,comparator`). For path filtering enable Signal path tracer and aim at a target. Show only selected blocks, hide them or fade the rest. The range defaults to **Unlimited**. It can also follow your block position (1-32 blocks per axis, default 32), stay fixed at activation or use two absolute XYZ corners (up to 65 blocks per axis). **All ores** includes regular and deepslate ores, Nether gold, Nether quartz, ancient debris and modded blocks with an `_ore` suffix or common c/forge ore tags. To see buried ores, show only selected blocks and turn off exposed-only. Choose **Unlimited** for all loaded and newly loaded chunks. Switching boundaries rebuilds terrain and may briefly lower frame rates. Exposed matches need at least one non-opaque neighbor. Close settings to apply. Use inverse hold to temporarily restore normal rendering. Hidden blocks still collide and receive clicks. Fading previews up to 8192 model quads within 16 blocks per axis of the camera, excluding fluids and special block entity renderers. Follow server rules.
- **Visuals > Entity info**. Enable the drop merge range to see the item hitbox expanded horizontally by 0.5 blocks. Intersecting drops must still meet type, data, count and ownership requirements.
- **Tools > Container calculator**. Enable live preview in settings. Chest, shulker, hopper, dropper, dispenser, furnace and brewing screens show equivalent power beside the inventory heading. Player slots and cursor stacks are excluded. Virtual menus may have no physical output.
- **Path size**. Defaults to 65535. An old default of 256 switches to the new default on upgrade. Choose 8 to 2147483647 blocks. Scans span ticks in loaded chunks and stop early under memory pressure. Each frame draws up to 4096 nodes and 4096 arrows. Dust can drive a device through a solid block but cannot power another dust through it. Connected rails do not imply unlimited power propagation.
- **Signal path tracer** follows adjacent connections forward or backward from the targeted block. Yellow marks the origin, green a branch and pink a possible loop. Live tracing follows dust attenuation and visible power. Turn it off to inspect topology. A question mark means unavailable and `...` marks an ongoing or limited scan. The local model can miss indirect inputs, quasi-connectivity and transient events.
- **Scheduled tick priority** shows a predicted `~P` and its condition. Lower numbers run first within a due tick. In singleplayer, a separate queued value comes from the integrated server. It samples up to 4096 entries in the targeted chunk and can miss short-lived ticks. Piston block events are labeled separately.
- **Path updates**. Aim before triggering. In singleplayer with order enabled, inactive branches appear dim. In singleplayer N marks neighbor callbacks and W marks state writes. N123:4x2 means two callbacks in GT 123, the first at event 4 on this path. Both share a per-tick counter. Changing the path starts a new trace.
- **Signal path tracer > Settings > Local update markers**. Aim before triggering a circuit in singleplayer. `#` marks up to 32 direct neighbor callbacks from the target. `M` marks up to 128 rail and dust state writes within 8 blocks, including placement and shape changes. Each stream counts separately within its latest active GT. Check the tick labels. Multiplayer lacks server traces. The optional `~` six-way reference only illustrates a generic order.

#### Check Boolean logic

Choose 2-4 inputs in either view of **Logic minimizer**. Apply `A&B | A&!B` to get `A`. Use parentheses, NOT `!`, AND `&`, XOR `^` and OR `|`. Click cells to cycle through 0, 1 and X (don't care). Auto grouping shows a minimum sum of products. For manual grouping, select cells and add a group. Edge wrapping is allowed. Cover at least one 1 and no zeros in each group. Changing the number of inputs clears the table.

#### Record and replay

1. Open **Features > Action recorder**. Choose Record or Append. Reopen the same panel to stop recording or pause playback. Assign a single shortcut if desired. A use or placement records intent and may be rejected by the server.
2. Review the steps and choose step, once or loop, speed and absolute or relative positions. Relative mode translates positions by the change in player block coordinates. Test in a disposable world. Playback can use items and change or destroy blocks. Respect server rules and import only trusted files.
3. Start near the recorded location. Recorded flight segments can enable flight if the server allows it. Missing permission pauses playback. Pausing keeps you airborne. Movement and automatic hotbar selection default to on. Playback follows waypoints using regular movement inputs. It prefers the recorded slot and falls back to a matching item in the hotbar. New recordings match the ID and item data including enchantments and durability by default. Older steps match only IDs. Offhand and inventory items are not swapped. Move manually to pause. The earliest recordings have no movement data. Waypoints count toward the recording limit. Terrain and physics affect jumps and flight. A mismatch pauses playback. Breaking requires creative mode or an instantly breakable block. At most one action runs per client tick. Reopen the panel to pause or disable the master switch to stop.
4. Set the recording limit from 1 to 2147483647 (default 2048). Long recordings use temporary disk space. Capacity and processing time depend on the device. Export to a new name under `config/modular_circuit/sequences/` before quitting. Transfers run in the background and can be cancelled. Wait for completion before quitting. Import replaces the buffer without starting playback.
5. Unsynced targets or items get up to three preflight retries. Playback waits for vanilla responses and observable state changes. This may extend intervals. Sent actions are never automatically repeated. Check the world before resuming after a timeout or uncertain result. Disconnect cancels playback.

#### Scope and logic analyzer

Bind the tool, aim at a component, open it and pin the target to C1-C4. Set each probe to automatic, comparator analog or received power. Changing probes or sources clears history and stops capture. Start sampling and switch between numeric and digital views. Sampling continues with the panel closed. Changing worlds or disabling the master switch clears the probes and history.

The scope holds 4096 client ticks. Set the channel, threshold and edge to freeze 32 samples after a trigger. Hover to inspect readings. T is period, W is high pulse width and the delta is the next channel's latest rising edge minus the selected channel's. Missing samples are blank. Network delay, estimates and changes within a tick limit precision. CSV files go to `config/modular_circuit/scope/`.

**Event timeline**. Start sampling and open **Events**. In singleplayer, watch block writes, neighbor updates (source -> target), scheduled ticks and block event requests, dispatches and results (type/data). GT:order counts observed events within one game tick. Requests may coalesce. <- # identifies an enclosing callback, not a complete causal chain. Client edges and high pulse widths come from samples. CT# maps to the waveform index. For local server events and TIS text it indicates the next sample at receipt. Click to bookmark and hover for details. Pause to browse by source or channel. Only the latest 2048 events and their marks remain in memory until reset. CSV exports waveforms only.

**Features > Signal edge alerts**. Use scope probes and threshold for rising edges, falling edges, high pulse widths and an idle timeout (0 disables, once per idle period). Alerts merge over 10 client ticks. For optional [Carpet TIS](https://carpet.tis.world/docs/loggers#microtiming), subscribe with `/log microTiming` on a supporting server and enable both Signal edge alerts and TIS text. Matching system lines are unverified and appear under All probes. No commands are sent automatically.

#### Reading component timing

Open the gear under **Visuals > Component delay** to choose GT, RT or both. One RT equals two GT. Pistons show total and stage timings by default. Counting starts with the first movement update, which can occur in the trigger tick. Short pulses can interrupt the action.

Pulse indicates signal duration, check indicates a sampling interval and cooldown indicates a wait before the next operation. For example, a hopper starts its cooldown after a successful transfer. Labels describe normal operation and cannot predict the next server update.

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
| The calculator is missing | Select **Tools** or **All**, clear the search and turn off the **Modified** filter. |
| A tool does not run | Check the master switch and close chat. Some tools require an active world. |
| You need to restore preferences | Close the game and save a copy of `config/modular_circuit/config.json`. If a usable `config.json.bak` exists, copy it to `config.json`. |

When [reporting an issue](https://github.com/YuYue71/modular-circuit/issues), include game, loader, mod and library versions, reproduction steps, expected and actual behavior, and relevant log excerpts with personal information removed.

### Building and extending

Choose a JDK compatible with the selected commit's [Gradle build](build.gradle). Run `.\gradlew.bat build` on Windows or `./gradlew build` on macOS or Linux from the repository root. Find the installable JAR under `build/libs/`.

Choose a feature interface, register your tool in [Features.register](src/main/java/tw/yuyue/modularcircuit/Features.java) and add translations. Start with the [worked example](docs/adding-a-feature.md), then see the [API](docs/feature-api.md), [localization guide](docs/localization.md) and [contributing guide](CONTRIBUTING.md).

### License and credits

Modular Circuit uses the [MIT license](LICENSE). The calculator originates from [Redstone Priority Calculator](https://github.com/YuYue71/redstone-priority-calculator).
